'use strict';

const locate = document.getElementById('locate');
const result = document.getElementById('result');
const accuracy = document.getElementById('accuracy');
const sampleTime = document.getElementById('sample-time');
const secure = window.isSecureContext;
const protocol = window.location.protocol === 'https:' ? 'HTTPS' : '非 HTTPS';
document.getElementById('environment').textContent = protocol + (secure ? ' · 安全上下文' : ' · 非安全上下文');

if (!secure) {
    result.textContent = '请使用手机信任的 HTTPS 地址访问，普通局域网 HTTP 地址无法定位。';
} else if (!navigator.geolocation) {
    result.textContent = '浏览器不支持定位，请更换浏览器或检查设备设置。';
} else {
    locate.disabled = false;
    result.textContent = '准备就绪，等待你开始定位。';
    locate.addEventListener('click', () => {
        locate.disabled = true;
        accuracy.textContent = sampleTime.textContent = '—';
        result.textContent = '正在定位，请允许浏览器访问位置…';
        navigator.geolocation.getCurrentPosition(position => {
            accuracy.textContent = position.coords.accuracy.toFixed(1) + ' 米';
            sampleTime.textContent = new Date(position.timestamp).toLocaleString('zh-CN');
            result.textContent = '定位成功。可再次点击按钮，比较两次结果。';
            locate.disabled = false;
        }, error => {
            const messages = {
                1: '定位权限被拒绝。请在浏览器和系统设置中允许位置访问后重试。',
                2: '暂时无法获取位置。请检查定位服务或移步室外重试。',
                3: '定位超时，请稍后重试。'
            };
            result.textContent = messages[error.code] || '定位失败，请稍后重试。';
            locate.disabled = false;
        }, { enableHighAccuracy: true, timeout: 15000, maximumAge: 0 });
    });
}
