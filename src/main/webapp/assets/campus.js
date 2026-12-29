'use strict';

const hero = document.querySelector('.hero');
if (hero) {
    const slides = [
        ['中心草坪', '发现校园，遇见同好', '从一场活动开始，找到志同道合的伙伴。'],
        ['樱花大道', '穿过花影，定格春天', '用镜头留住校园里最喜欢的角落。'],
        ['红砖小楼', '灯火亮起，音乐响起', '和朋友一起，在草坪上听一场校园音乐会。']
    ];
    const photos = hero.querySelectorAll('img');
    const dots = hero.querySelectorAll('.dots button');
    const toggle = hero.querySelector('.pauseSlide');
    const icon = toggle.querySelector('use');
    let index = 0;
    let timer;
    let paused = matchMedia('(prefers-reduced-motion: reduce)').matches;

    function schedule() {
        clearTimeout(timer);
        if (!paused && !document.hidden) {
            timer = setTimeout(() => select((index + 1) % slides.length), 5000);
        }
        toggle.setAttribute('aria-label', paused ? '继续轮播' : '暂停轮播');
        icon.setAttribute('href', icon.getAttribute('href').split('#')[0] + (paused ? '#Play' : '#Pause'));
    }

    function select(next) {
        index = next;
        photos.forEach((photo, i) => {
            photo.classList.toggle('shown', i === index);
            dots[i].classList.toggle('on', i === index);
            dots[i].setAttribute('aria-pressed', String(i === index));
        });
        const [location, title, description] = slides[index];
        hero.querySelector('.caption span').textContent = location;
        hero.querySelector('h1 span').textContent = title;
        hero.querySelector('p').textContent = description;
        schedule();
    }

    dots.forEach((dot, i) => dot.addEventListener('click', () => select(i)));
    toggle.addEventListener('click', () => {
        paused = !paused;
        schedule();
    });
    document.addEventListener('visibilitychange', schedule);
    schedule();
}
