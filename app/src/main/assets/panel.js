// Injected into the existing origin-restricted playback observer.
function createPanel(send, text) {
    const style = document.createElement('style');
    style.textContent = ['.allplay__controls', '.allplay__control--overlaid', '.select',
        '.allplay__menu', '.time_save', '.allplay__skip'].map(s => s + ', ' + s + ' *').join(', ') +
        ' { visibility:hidden!important; pointer-events:none!important; transition:none!important }';
    let missingSince = 0;
    let menu = [];
    const root = () => document.querySelector('.allplay');
    const valid = player => player?.querySelector('video')?.controls === false &&
        player.querySelector('input[data-allplay=seek]');
    function focus() {
        const player = root();
        if (!player) return;
        if (!player.hasAttribute('tabindex')) player.tabIndex = -1;
        player.focus({preventScroll:true});
    }
    function off() {
        style.remove();
        menu = [];
        send({panel:false});
    }
    function button(name) {
        const el = root()?.querySelector('button[data-allplay="' + name + '"]');
        return el && !el.disabled && !el.hidden && el.getClientRects().length ? el : null;
    }
    function skip() {
        for (const el of document.querySelectorAll('.allplay__skip')) {
            if (!el.getClientRects().length || el.disabled || getComputedStyle(el).opacity === '0') continue;
            const label = text(el);
            if (/^Пропустить заставку/i.test(label)) return ['Intro', el];
            if (/^Пропустить (титры|концовку)/i.test(label)) return ['Credits', el];
            if (/^(Следующая серия|Далее \d+ серия)/i.test(label)) return ['Next', el];
        }
        return [];
    }
    function command(action) {
        if (action === 'off') return off();
        const player = root();
        if (!valid(player)) return;
        if (action === 'arm') {
            document.head.append(style);
            focus();
            if (getComputedStyle(valid(player)).visibility !== 'hidden') return off();
            send({panel:true});
            return;
        }
        if (!style.isConnected) return;
        const media = player.querySelector('video');
        if (action === 'forward' || action === 'rewind') {
            if (Number.isFinite(media.duration))
                media.currentTime = Math.max(0, Math.min(media.duration, media.currentTime + (action === 'forward' ? 10 : -10)));
        } else if (action === 'prev' || action === 'next') {
            button(action)?.click();
        } else if (action.startsWith('skip:')) {
            const [key, el] = skip();
            if (el && action === 'skip:' + key) el.click();
        } else if (['audio','language','quality'].includes(action)) {
            menu = [...player.querySelectorAll('button[data-allplay="' + action + '"][value]')]
                .filter(el => !el.disabled).slice(0, 100);
            send({panel:true, menu:action, selected:menu.findIndex(el => el.getAttribute('aria-checked') === 'true'),
                choices:menu.map(el => (action === 'quality' && /^\d+$/.test(el.value) ? el.value + 'p' : text(el)).slice(0,90))});
            return;
        } else if (/^choose:\d+$/.test(action)) {
            const el = menu[Number(action.slice(7))];
            if (el && player.contains(el)) el.click();
            menu = [];
        }
        focus();
    }
    return {
        command, get active() { return style.isConnected; },
        update(player, media, data) {
            if (!style.isConnected) return;
            if (!valid(player)) {
                // Fullscreen and track switches may briefly replace the video node.
                if (!missingSince) missingSince = performance.now();
                if (performance.now() - missingSince > 5000) off();
                return;
            }
            missingSince = 0;
            data.prev = !!button('prev');
            data.next = !!button('next');
            data.skip = skip()[0] || '';
            if (Number.isFinite(media.duration)) {
                data.playing = !media.paused && !media.ended;
                if (!data.length) data.length = media.duration;
            }
        }
    };
}
