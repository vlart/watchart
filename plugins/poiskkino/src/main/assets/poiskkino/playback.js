// Observe the player and select only explicitly requested episodes.
(() => {
    const channel = window.WatchartPlayback;
    if (!channel) return;
    if (window === top || parent !== top) return;
    const start = performance.now();
    const text = node => (node?.textContent || '').replace(/\s+/g, ' ').trim();
    const send = data => channel.postMessage(JSON.stringify(data));
    const panel = /*panel*/null;
    let previous = '';
    let lastSent = 0;
    let probeFrame = /*diagnostics*/false;
    let observedVideo;

    // Read only the selected values, excluding entries in the dropdown lists.
    function fields() {
        return [...document.querySelectorAll('.select__item-text')]
            .filter(el => !el.closest('[role=option], .select__list, .select__options'))
            .sort((a,b) => Number(!!b.getClientRects().length) - Number(!!a.getClientRects().length));
    }
    let target = /*target*/null;
    let bookmark = /*bookmark*/null;
    let lastChange = 0;
    let seasonReadyAt = 0;
    let matchedAt = 0;
    function choose(season, episode) {
        if (performance.now() - lastChange < 480) return;
        const selected = fields();
        for (const [label, value] of [['Сезон',season], ['Серия',episode]]) {
            if (!value) continue;
            if (label === 'Серия' && performance.now() < seasonReadyAt) return;
            const current = selected.find(el => text(el).startsWith(label + ' '));
            if (!current) return;
            if (Number(text(current).match(/\d+/)?.[0]) === value) continue;
            const root = current.closest('.select') || current.parentElement?.parentElement;
            if (!root) return;
            const wanted = new RegExp('^(' + label + '\\s*)?' + value + '(?:[. :–-].*)?$', 'i');
            const option = [...root.querySelectorAll('li, button, a, div, span, [role=option]')]
                .reverse().find(el => wanted.test(text(el)) && !el.contains(current) && el.getClientRects().length);
            if (option && label === 'Сезон') seasonReadyAt = performance.now() + 2000;
            const control = option || current.closest('.select__item,button,[role=combobox]') || current;
            control.click();
            lastChange = performance.now();
            return;
        }
    }

    // Move keyboard focus only on a single request from the native player.
    // Android sends Enter only after the intended control confirms focus.
    channel.onmessage = ({data}) => {
        if (panel && typeof data === 'string' && data.startsWith('panel:')) {
            panel.command(data.slice(6));
            return;
        }
        if (data === 'focusPlayer' || data === 'checkPaused') {
            const player = document.querySelector('.allplay');
            const video = player?.querySelector('video');
            if (!video || !player.getClientRects().length) return;
            if (data === 'checkPaused' && (!video.paused || video.ended || video.seeking ||
                player.classList.contains('allplay--playing'))) return;
            if (!player.hasAttribute('tabindex')) player.tabIndex = -1;
            player.focus({preventScroll: true});
            if (data === 'checkPaused' && document.activeElement === player && document.hasFocus())
                send({pausedAtStart: true});
            return;
        }
        if (performance.now() - start > 15000) return;
        const button = data === 'resume'
            ? document.querySelector('.time_save:not(.hidden) button.time_save__btn')
            : data === 'next' ? document.querySelector('.allplay button[data-allplay="next"]') : null;
        if (!button || button.disabled || !button.getClientRects().length) return;
        if (data === 'resume' && text(button) !== 'Продолжить просмотр') return;
        button.focus({preventScroll: true});
        if (document.activeElement === button && document.hasFocus()) send({focused: data});
    };

    function observe() {
        const age = performance.now() - start;
        const player = document.querySelector('.allplay');
        const rail = player?.querySelector('input[data-allplay="seek"]');
        const media = player?.querySelector('video');
        if (probeFrame && media?.requestVideoFrameCallback && media !== observedVideo) {
            observedVideo = media;
            media.requestVideoFrameCallback(() => {
                if (probeFrame && media === observedVideo && media.isConnected) {
                    probeFrame = false;
                    send({firstFrame: true});
                }
            });
        }
        const hasClock = media && Number.isFinite(media.duration) && media.duration > 0 && media.currentTime > 0;
        const playing = hasClock ? !media.paused && !media.ended : !!player?.classList.contains('allplay--playing');
        const labels = fields().map(text);
        const number = prefix => Number(labels.find(label => label.startsWith(prefix))?.match(/\d+/)?.[0]) || 0;
        const episode = number('Серия ');
        const season = number('Сезон ');
        // Never redirect a stream after playback has started.
        if (playing) target = null;
        if (target && age < 21000) {
            if ((!target[0] || season === target[0]) && episode === target[1]) {
                if (!matchedAt) matchedAt = performance.now();
                if (performance.now() - matchedAt >= 750 && performance.now() >= seasonReadyAt) {
                    target = null;
                    if (player && !document.fullscreenElement) {
                        if (!player.hasAttribute('tabindex')) player.tabIndex = -1;
                        player.focus({preventScroll: true});
                    }
                    send({confirmedSeason: season, confirmedEpisode: episode});
                }
            } else {
                matchedAt = 0;
                if (season || episode) choose(...target);
            }
        }
        const audio = labels.filter(label => !/^(Сезон|Серия) /.test(label)).pop() || '';
        const next = player?.querySelector('button[data-allplay="next"]');
        const offer = document.querySelector('.time_save:not(.hidden)');
        const button = offer?.querySelector('button.time_save__btn');
        const resume = text(button) === 'Продолжить просмотр' && /Вы остановились/.test(text(offer));
        // Prefer the displayed timeline. Stream timestamps can include a segment offset.
        const position = Number(rail?.getAttribute('aria-valuenow'));
        const duration = Number(rail?.getAttribute('aria-valuemax'));
        const useRail = position > 0 && position <= duration && Number.isFinite(duration);
        const data = {
            time: useRail ? position : hasClock ? media.currentTime : 0,
            length: useRail ? duration : hasClock ? media.duration : 0,
            playing, ended: hasClock ? media.ended : !!player?.classList.contains('allplay--ended'),
            season, episode, audio: audio.slice(0, 80), resume,
            controls: !!rail, next: !!next && !next.disabled
        };
        // A fallback selection can start at zero. Only seek on the same cut.
        if (bookmark && age > 30000) bookmark = null;
        if (bookmark && season === bookmark.season && episode === bookmark.episode) {
            data.seekingBookmark = true;
            if (!target && media && media.readyState >= 2 && !media.seeking && playing &&
                Math.abs(data.length - bookmark.length) < 3) {
                if (data.time < 15 && bookmark.time > data.time + 3)
                    media.currentTime = Math.max(0, media.currentTime + bookmark.time - data.time);
                bookmark = null;
            }
        }
        panel?.update(player, media, data);
        const key = JSON.stringify(data);
        if (key !== previous || (target || age < 12000) || age - lastSent > 3000) {
            send(data);
            lastSent = age;
            previous = key;
        }
    }
    for (const event of ['playing', 'pause', 'seeked', 'ended']) {
        document.addEventListener(event, e => {
            if (e.target.matches?.('.allplay video')) observe();
        }, true);
    }
    function poll() {
        try { observe(); } finally {
            setTimeout(poll, (target || performance.now() - start < 12000) ? 150 : panel?.active ? 350 : 850);
        }
    }
    poll();
})();
