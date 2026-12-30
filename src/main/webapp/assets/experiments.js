'use strict';

function drawMap(r, d, a) {
    const scale = Math.min(1.48,146/Math.max(r,a),288/Math.max(1,d),350/(d+a)),cx=259,cy=172,x=cx+scale*d
    document.querySelector('#mapbox').innerHTML=`<svg viewBox="0 0 640 344" width="100%" height="100%" preserveAspectRatio="xMidYMid meet">
<defs><pattern id="park" width="28" height="26" patternUnits="userSpaceOnUse"><circle cx="8" cy="9" r="4.5" fill="#c5dccc"/><circle cx="22" cy="20" r="5" fill="#cedfd3"/></pattern></defs>
<rect width="640" height="344" fill="#e9eee8"/>
<g transform="rotate(-12 320 172)">
<rect x="-36" y="-55" width="720" height="456" fill="url(#park)"/>
<rect x="120" y="65" width="261" height="214" rx="10" fill="#d2e6d7"/>
<rect x="425" y="53" width="208" height="192" rx="11" fill="#d7e5d5"/>
<path d="M-40 45H710M-45 279H712M116-86V432M404-75V479M664-34V480" stroke="#fff" stroke-width="15" fill="none"/>
<path d="M38-40V360M267-65V66M513-65V310M-70 186H125M407 217H670M407 120H719M189 48V370M114 240H406M114 114H412" stroke="#fafdf9" stroke-width="6" fill="none"/>
<g fill="#cbd6d3" stroke="#edf3f0" stroke-width="3">
${[[51,67,47,98],[52,194,46,65],[-30,198,58,60],[-30,69,55,86],[140,-27,107,53],[281,-15,86,44],[415,-5,78,29],[542,-13,76,41],[146,301,129,40],[314,299,58,70],[436,302,118,65],[429,63,55,39],[435,136,40,65],[436,234,56,27],[537,229,86,30],[538,67,84,35],[536,147,90,47],[292,58,90,37],[138,139,37,83]].map(p=>`<rect x="${p[0]}" y="${p[1]}" width="${p[2]}" height="${p[3]}" rx="4"/>`).join('')}
<path d="M207 122H308V146H287V218H263V146H207Z"/></g></g>
<path d="M437 378Q509 258 580 287T674 219" stroke="#f9fdfc" stroke-width="47" fill="none"/><path d="M437 378Q509 258 580 287T674 219" stroke="#b7dfed" stroke-width="36" fill="none"/>
<g fill="#73847d" font-size="12"><text x="103" y="40">教学楼</text><text x="473" y="65">图书馆</text><text x="508" y="319">湖畔步道</text></g>
<circle cx="${cx}" cy="${cy}" r="${r*scale}" fill="#12ae7130" stroke="#0c9564" stroke-width="2.6" stroke-dasharray="7 4"/><circle cx="${x}" cy="${cy}" r="${a*scale}" fill="#ffb33a44" stroke="#df931d" stroke-width="2.2" stroke-dasharray="5 3"/>
<path d="M${cx} ${cy}H${x}" fill="none" stroke="#32463d" stroke-width="1.8" stroke-dasharray="5 4"/>
<g transform="translate(${cx} ${cy})"><circle r="8" fill="#0d8861" stroke="white" stroke-width="3"/><path d="M0-8Q-34-46 0-49Q34-46 0-8" fill="#128357" stroke="white" stroke-width="2"/><circle cy="-33" r="6" fill="white"/></g>
<g transform="translate(${x} ${cy})"><circle r="15" fill="#2165f526"/><circle r="8.5" fill="#2d70f6" stroke="white" stroke-width="3"/></g>
<g font-size="13" font-weight="600" fill="#214937" text-anchor="middle">
<rect x="180" y="191" width="82" height="26" rx="6" fill="white"/><text x="221" y="209">场地中心</text>
<rect x="${x+3}" y="191" width="81" height="26" rx="6" fill="white"/><text x="${x+44}" y="209" fill="#255ea7">学生位置</text>
<text x="${(cx+x)/2}" y="${d*scale<98?108:155}" stroke="#ffffff" stroke-width="4" paint-order="stroke">${d} m</text></g>
<g transform="translate(22 24)"><circle r="16" fill="white"/><path d="M0-10L6 7L0 4L-6 7Z" fill="#3b5b4e"/></g></svg>`;
}

const simulator = document.querySelector('#simulator');
if (simulator) {
    const fields = [...simulator.querySelectorAll('input')];
    const presets = simulator.querySelectorAll('[data-preset]');
    const status = document.querySelector('#simulation');
    const messages = {
        ALLOW: ['green', '允许签到', '精度范围完全落在围栏内。'],
        RETRY: ['amber', '需要重新定位', '精度范围与边界重叠或相切。'],
        OUTSIDE: ['outside', '超出围栏', '精度范围完全落在围栏外。']
    };
    let timer;
    let sequence = 0;

    function update() {
        const values = fields.map(field => Number(field.value));
        const [, distance, accuracy] = values;
        const params = new URLSearchParams();
        fields.forEach(field => {
            field.previousElementSibling.textContent = field.value + ' 米';
            params.set(field.name, field.value);
        });
        presets.forEach(button => button.setAttribute('aria-pressed', String(button.dataset.preset === values.join(','))));
        drawMap(...values);
        clearTimeout(timer);
        const current = ++sequence;
        status.className = 'done';
        status.textContent = '正在计算…';
        timer = setTimeout(async () => {
            try {
                const response = await fetch(simulator.dataset.api + '?' + params, {cache: 'no-store'});
                if (!response.ok) throw new Error();
                const result = await response.json();
                if (current !== sequence) return;
                const [color, label, text] = messages[result.decision];
                status.className = color;
                const title = document.createElement('strong');
                title.textContent = label;
                const range = Math.max(0, distance - accuracy).toFixed(1) + ' – ' + (distance + accuracy).toFixed(1);
                status.replaceChildren(title, '估算距离 ' + range + ' 米。' + text);
            } catch {
                if (current === sequence) status.textContent = '计算失败，请检查登录状态并刷新页面。';
            }
        }, 100);
    }

    fields.forEach(field => field.addEventListener('input', update));
    presets.forEach(button => button.addEventListener('click', () => {
        const values = button.dataset.preset.split(',');
        fields.forEach((field, i) => { field.value = values[i]; });
        update();
    }));
    update();
}
