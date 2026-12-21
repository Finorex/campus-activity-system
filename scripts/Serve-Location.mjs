import { readFileSync } from 'node:fs';
import { createServer } from 'node:https';
import { pathToFileURL } from 'node:url';

// Only serve the three public probe files. The app and its login stay on loopback.
export function locationServer(tls) {
    const files = new Map();
    for (const [path, type] of [['/location.html', 'text/html'], ['/assets/location.js', 'text/javascript'],
        ['/assets/site.css', 'text/css']]) {
        files.set(path, { type, data: readFileSync(new URL('../src/main/webapp' + path, import.meta.url)) });
    }
    return createServer(tls, (request, response) => {
        const file = files.get(request.url);
        if (!file || request.method !== 'GET') {
            response.writeHead(404).end();
            return;
        }
        response.writeHead(200, {
            'Content-Type': file.type + '; charset=utf-8',
            'Cache-Control': 'no-store',
            'X-Content-Type-Options': 'nosniff',
            'X-Frame-Options': 'DENY'
        });
        response.end(file.data);
    });
}

if (import.meta.url === pathToFileURL(process.argv[1]).href) {
    const [, , certPath, keyPath, host = '127.0.0.1', port = '8443'] = process.argv;
    if (!certPath || !keyPath) throw new Error('Usage: node scripts/Serve-Location.mjs cert.pem key.pem [host] [port]');
    const server = locationServer({ cert: readFileSync(certPath), key: readFileSync(keyPath) });
    server.listen(Number(port), host, () => console.log('https://' + host + ':' + server.address().port + '/location.html'));
}
