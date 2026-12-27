'use strict';

function locateOnce(form, apply) {
    const status = form.querySelector('.geo-status');
    if (!window.isSecureContext || !navigator.geolocation) {
        status.textContent = '无法使用定位。请通过可信 HTTPS 地址访问，并检查浏览器和系统定位设置。';
        return;
    }
    if (form.hasAttribute('aria-busy')) return;
    const buttons = form.querySelectorAll('button');
    function finish(message) {
        form.removeAttribute('aria-busy');
        buttons.forEach(button => { button.disabled = false; });
        status.textContent = message;
    }
    form.setAttribute('aria-busy', 'true');
    buttons.forEach(button => { button.disabled = true; });
    status.textContent = '正在获取当前位置，请允许浏览器访问位置…';
    const messages = {
        1: '定位权限被拒绝。请允许当前网站获取位置后重试。',
        2: '暂时无法获取位置，请检查系统定位服务后重试。',
        3: '定位超时，请在信号较好的位置重试。'
    };
    try {
        navigator.geolocation.getCurrentPosition(({ coords }) => {
            finish('本次定位精度约 ' + coords.accuracy.toFixed(1) + ' 米。');
            apply(coords);
        }, error => finish(messages[error.code] || '定位失败，请重试。'),
        { enableHighAccuracy: true, maximumAge: 0, timeout: 15000 });
    } catch {
        finish('浏览器无法请求位置，请检查授权设置。');
    }
}

const center = document.querySelector('[data-center]');
if (center) {
    const form = center.form;
    const fields = form.elements;
    center.addEventListener('click', () => locateOnce(form, coords => {
        fields.centerLat.value = coords.latitude.toFixed(7);
        fields.centerLon.value = coords.longitude.toFixed(7);
        if (!fields.radius.value) fields.radius.value = '100';
    }));
    form.querySelector('[data-clear]').addEventListener('click', () => {
        fields.centerLat.value = fields.centerLon.value = fields.radius.value = '';
        form.querySelector('.geo-status').textContent = '已清除围栏，将仅使用签到码。';
    });
    form.addEventListener('submit', event => {
        if (form.hasAttribute('aria-busy')) event.preventDefault();
    });
}

for (const form of document.querySelectorAll('.geo-checkin')) {
    form.addEventListener('submit', event => {
        event.preventDefault();
        locateOnce(form, coords => {
            if (!form.reportValidity()) return;
            // Build the POST body at submission time. Do not keep the fix in the page or storage.
            form.addEventListener('formdata', ({ formData }) => {
                for (const key of ['latitude', 'longitude', 'accuracy']) formData.set(key, String(coords[key]));
            }, { once: true });
            form.submit();
        });
    });
}
