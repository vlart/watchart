// Injected into the existing origin-restricted playback observer.
function createPanel(send, text, series) {
    const style = document.createElement('style');
    style.textContent = ['.allplay__controls', '.allplay__control--overlaid', '.select',
        '.allplay__menu', '.time_save', '.allplay__skip'].map(s => s + ', ' + s + ' *').join(', ') +
        ' { visibility:hidden!important; pointer-events:none!important; transition:none!important }';
    let missingSince = 0;
    let menu = [];
    let checkpoint;
    let lastProgress;
    function translationName(el) {
        return text(el).replace(/\s+(?:4K|UHD|FHD|HD)$/i, '');
    }
    function translationField() {
        const fields = [...document.querySelectorAll('.select')];
        const selected = el => text(el?.querySelector('.select__item-text'));
        if (!series) {
            const candidates = fields.filter(el => selected(el));
            const edition = candidates.findIndex(el => /^(?:театральная|режисс[её]рская|расширенная) версия$/i.test(selected(el)));
            if (edition >= 0) return candidates[edition + 1] || null;
            // A movie with one top selector generally has only the translation list.
            return candidates.length === 1 &&
                !/^(?:качество|quality|\d{3,4}p|сезон|серия|season|episode)(?:\s|$)/i.test(selected(candidates[0]))
                ? candidates[0] : null;
        }
        // A source change can leave the top controls collapsed outside the player.
        function from(group) {
            for (let i = 0; i + 2 < group.length; i++) {
                if (/^(Сезон|Season)\s/i.test(selected(group[i])) &&
                    /^(Серия|Episode)\s/i.test(selected(group[i + 1]))) return group[i + 2];
            }
            return null;
        }
        return from(fields.filter(el => el.getClientRects().length)) || from(fields);
    }
    let menuRequest = 0;
    function readMenu(player, action) {
        const request = ++menuRequest;
        const field = action === 'audio' ? translationField() : null;
        if (!field || field.querySelector('.select__drop-item')) {
            showMenu(player, action);
            return;
        }
        (field.querySelector('.select__item') || field.querySelector('.select__item-text'))?.click();
        const end = performance.now() + 1000;
        function waitForVersions() {
            if (!style.isConnected || request !== menuRequest) return;
            if (translationField()?.querySelector('.select__drop-item') || performance.now() >= end) {
                showMenu(root() || player, action);
            } else {
                setTimeout(waitForVersions, 100);
            }
        }
        waitForVersions();
    }
    function showMenu(player, action) {
        const field = action === 'audio' ? translationField() : null;
        const versions = field ? [...field.querySelectorAll('.select__drop-item')] : [];
        const tracks = [...player.querySelectorAll('button[data-allplay="' + action + '"][value]')]
            .filter(el => !el.disabled);
        menu = [...versions.map(el => ({el, version:true})), ...tracks.map(el => ({el, version:false}))].slice(0, 100);
        const selected = versions.length
            ? menu.findIndex(({el, version}) => version && translationName(el) === translationName(field.querySelector('.select__item-text')))
            : menu.findIndex(({el}) => el.getAttribute('aria-checked') === 'true');
        send({panel:true, menu:action, selected, awaitingTracks: !menu.length && (player.querySelector('video')?.readyState || 0) < 2, choices:menu.map(({el, version}) => {
            const label = action === 'quality' && /^\d+$/.test(el.value) ? el.value + 'p' : text(el);
            return (action === 'audio' && versions.length && !version ? 'Дорожка · ' + label : label).slice(0,90);
        })});
    }
    function switchTranslation(el, media) {
        const field = translationField();
        if (!field?.contains(el) || el.classList.contains('active') ||
            translationName(el) === translationName(field.querySelector('.select__item-text')) || !lastProgress) return;
        checkpoint = {season:lastProgress.season, episode:lastProgress.episode,
            time:lastProgress.time, playing:!media.paused, translation:translationName(el),
            deadline:performance.now()+20000, media, source:media.currentSrc, reloading:false, seekAt:0, stableAt:0};
        el.click();
        send({panel:true, switchingTranslation:true});
    }
    function restorePosition(media, data) {
        const saved = checkpoint;
        if (!saved) return;
        data.switchingTranslation = true;
        if (performance.now() > saved.deadline) {
            checkpoint = null;
            send({panel:true, switchingTranslation:false, translationFailed:true});
            return;
        }
        if (data.season !== saved.season || data.episode !== saved.episode) return;
        if (media !== saved.media || media.currentSrc !== saved.source || media.readyState < 1)
            saved.reloading = true;
        if (!saved.reloading || translationName(translationField()?.querySelector('.select__item-text')) !== saved.translation) return;
        if (media.readyState < 1) {
            if (!saved.started && media.paused) {
                saved.started = true;
                focus();
                send({panel:true, translationStart:true});
            }
            return;
        }
        if (media.readyState < 2 || media.seeking || !Number.isFinite(media.duration)) return;

        // Restore the time shown on the timeline. Raw media time may include a
        // source-specific offset, and the web player can apply its own resume seek.
        const now = performance.now();
        const target = Math.max(0, Math.min(saved.time, (data.length || media.duration) - .25));
        const difference = target - data.time;
        if (!saved.seekAt || Math.abs(difference) > 2) {
            saved.stableAt = 0;
            if (now - saved.seekAt < 850) return;
            saved.seekAt = now;
            media.currentTime = Math.max(0, Math.min(media.currentTime + difference, media.duration - .25));
            if (!saved.playing) media.pause();
            return;
        }
        if (!saved.playing && !media.paused) media.pause();
        if (saved.playing && media.paused) {
            if (!saved.resumeRequested) {
                saved.resumeRequested = true;
                focus();
                send({panel:true, translationStart:true});
            }
            return;
        }
        if (!saved.stableAt) saved.stableAt = now;
        if (now - saved.stableAt < 550) return;
        data.switchingTranslation = false;
        checkpoint = null;
        send({panel:true, switchingTranslation:false});
    }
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
        checkpoint = null;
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
        if (checkpoint) return;
        if (action === 'forward' || action === 'rewind') {
            if (Number.isFinite(media.duration))
                media.currentTime = Math.max(0, Math.min(media.duration, media.currentTime + (action === 'forward' ? 10 : -10)));
        } else if (action === 'prev' || action === 'next') {
            button(action)?.click();
        } else if (action.startsWith('skip:')) {
            const [key, el] = skip();
            if (el && action === 'skip:' + key) el.click();
        } else if (['audio','language','quality'].includes(action)) {
            readMenu(player, action);
            return;
        } else if (/^choose:\d+$/.test(action)) {
            const choice = menu[Number(action.slice(7))];
            menu = [];
            if (choice?.version) switchTranslation(choice.el, media);
            else if (choice && player.contains(choice.el)) choice.el.click();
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
                if (!checkpoint && performance.now() - missingSince > 5000) off();
                if (checkpoint && performance.now() > checkpoint.deadline) off();
                if (checkpoint) data.switchingTranslation = true;
                return;
            }
            missingSince = 0;
            restorePosition(media, data);
            if (!data.switchingTranslation) lastProgress = data;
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
