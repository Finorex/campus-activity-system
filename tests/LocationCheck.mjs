import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { once } from 'node:events';
import { get } from 'node:https';
import { runInNewContext } from 'node:vm';
import { locationServer } from '../scripts/Serve-Location.mjs';

// Ephemeral test key and certificate never leave this process group.
const generation = spawnSync(process.argv[2] || 'openssl', [
    'req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-days', '1', '-subj', '/CN=localhost',
    '-addext', 'subjectAltName=IP:127.0.0.1', '-keyout', '-', '-out', '-'
], { encoding: 'utf8' });
if (generation.status !== 0) throw new Error('Could not create test certificate. Supply an OpenSSL 3 executable.');
const cert = generation.stdout.match(/-----BEGIN CERTIFICATE-----[\s\S]+?-----END CERTIFICATE-----/)[0];
const key = generation.stdout.match(/-----BEGIN PRIVATE KEY-----[\s\S]+?-----END PRIVATE KEY-----/)[0];
const server = locationServer({ cert, key });
server.listen(0, '127.0.0.1');
await once(server, 'listening');

function read(path, expected = 200) {
    return new Promise((resolve, reject) => {
        get({ hostname: '127.0.0.1', port: server.address().port, path, ca: cert }, async response => {
            if (response.statusCode !== expected) return reject(new Error('Unexpected status for ' + path));
            let body = '';
            response.setEncoding('utf8');
            for await (const chunk of response) body += chunk;
            resolve(body);
        }).on('error', reject);
    });
}

try {
    const html = await read('/location.html');
    const script = await read('/assets/location.js');
    await read('/assets/site.css');
    await read('/app/login', 404);
    await read('/WEB-INF/web.xml', 404);
    console.log('PASS: verified loopback HTTPS, static assets, no access to app or configuration.');

    function simulate(secure, geolocation) {
        const elements = Object.fromEntries([...html.matchAll(/id="([^"]+)"/g)].map(m => [m[1], {}]));
        elements.locate.disabled = true;
        elements.locate.addEventListener = (type, listener) => { elements.locate[type] = listener; };
        runInNewContext(script, {
            document: { getElementById: id => elements[id] },
            window: { isSecureContext: secure, location: { protocol: secure ? 'https:' : 'http:' } },
            navigator: { geolocation }
        });
        return elements;
    }
    assert.match(simulate(false, {}).result.textContent, /HTTPS/);
    assert.match(simulate(true).result.textContent, /不支持/);
    let pending;
    const ui = simulate(true, { getCurrentPosition(ok, fail) { pending = { ok, fail }; } });
    assert.equal(pending, undefined);
    ui.locate.click();
    assert.ok(ui.locate.disabled);
    pending.ok({ coords: { accuracy: 8.25 }, timestamp: Date.now() });
    assert.equal(ui.accuracy.textContent, '8.3 米');
    assert.match(ui.result.textContent, /成功/);
    for (const [code, reason] of [[1, /拒绝/], [2, /无法获取/], [3, /超时/]]) {
        ui.locate.click();
        pending.fail({ code });
        assert.match(ui.result.textContent, reason);
        assert.equal(ui.accuracy.textContent, '—');
        assert.equal(ui.locate.disabled, false);
    }
    console.log('PASS: simulated insecure origin, unsupported browser, success, denial, unavailable, timeout and retry.');
} finally {
    server.close();
}
