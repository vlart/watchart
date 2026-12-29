// Passive probe only. Unknown frames never get a native message bridge.
(() => {
    if (location.protocol !== 'https:') return;
    const marker = 'watchart:player-present';
    if (window === top) {
        const channel = window.WatchartDiscovery;
        if (!channel) return;
        let reported;
        addEventListener('message', event => {
            if (event.data !== marker || !event.isTrusted || reported === event.origin) return;
            const visible = [...document.querySelectorAll('iframe')].filter(frame => {
                const r = frame.getBoundingClientRect();
                const style = getComputedStyle(frame);
                return style.visibility === 'visible' && Number(style.opacity) > 0 &&
                    Math.min(innerWidth, r.right) - Math.max(0, r.left) >= innerWidth * .5 &&
                    Math.min(innerHeight, r.bottom) - Math.max(0, r.top) >= innerHeight * .3;
            });
            if (visible.length !== 1 || visible[0].contentWindow !== event.source) return;
            const frame = visible[0];
            if (frame.src && new URL(frame.src).origin === event.origin) {
                reported = event.origin;
                channel.postMessage(event.origin);
            }
        });
    } else if (parent === top) {
        let checks = 0;
        let signals = 0;
        const timer = setInterval(() => {
            if (++checks >= 40) clearInterval(timer);
            const player = document.querySelector('.allplay');
            if (player?.querySelector('video') && player.querySelector('input[data-allplay="seek"]')) {
                parent.postMessage(marker, '*');
                if (++signals === 3) clearInterval(timer);
            }
        }, 500);
    }
})();
