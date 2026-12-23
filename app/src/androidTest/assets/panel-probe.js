// Instrumentation only. Never inspect cookies, stream URLs or user-entered text.
(() => {
    if (parent !== top || window === top || !window.WatchartPanelProbe) return;
    const channel = window.WatchartPanelProbe;
    const style = document.createElement('style');
    const controls = '.allplay__controls, .allplay__control--overlaid, .select, .allplay__menu, .time_save';
    style.textContent = controls.split(', ').map(s => s + ', ' + s + ' *').join(', ') +
        ' { visibility:hidden!important; pointer-events:none!important; transition:none!important }';
    let timer, original, checkpoint, armed = false, reasonLast = "";
    function visible(node) {
        if (!node || !node.getClientRects().length) return false;
        for (let e = node; e; e = e.parentElement) {
            const css = getComputedStyle(e);
            if (css.visibility !== 'visible' || css.opacity === '0') return false;
        }
        return true;
    }
    let frames = 0, fullFrames = 0, flashes = 0, other = [];
    function sample() {
        if (!style.isConnected) return;
        const current = document.querySelector('.allplay video');
        if (current && current !== original) {
            original = current;
            current.muted = true;
        }
        frames++;
        if (document.fullscreenElement) fullFrames++;
        const exposed = [...document.querySelectorAll(controls + ', .select__item-text, [data-allplay], button, input, [role="button"]')]
            .filter(visible);
        if (exposed.length || current?.controls && visible(current)) {
            flashes++;
            other = exposed.slice(0, 5).map(e => e.tagName + '.' + String(e.className).slice(0, 50));
        }
        requestAnimationFrame(sample);
    }
    function report(event) {
        const root = document.querySelector('.allplay');
        const video = root?.querySelector('video');
        const rail = root?.querySelector('[data-allplay="seek"]');
        const buttons = [...document.querySelectorAll('.select__item-text, [data-allplay="play"], [data-allplay="seek"]')];
        const nodes = [...document.querySelectorAll(controls)];
        channel.postMessage(JSON.stringify({
            event,
            nativeControls: video?.controls, reasonLast, frames, fullFrames, flashes, other, full: !!document.fullscreenElement, custom: style.isConnected,
            media: visible(video), paused: video?.paused, time: video?.currentTime, length: video?.duration,
            ranges: video?.seekable.length, rail: !!rail, buttons: buttons.length,
            active: buttons.filter(visible).length, hidden: buttons.filter(b => getComputedStyle(b).visibility === 'hidden').length,
            covered: buttons.filter(b => b.closest(controls)).length, nodes: nodes.length,
            selects: document.querySelectorAll('.select__item-text').length,
            audio: video?.audioTracks?.length, subs: video?.textTracks?.length,
            next: !!root?.querySelector('[data-allplay="next"]'),
            seekVisible: visible(rail), seeking: video?.seeking,
            playVisible: [...document.querySelectorAll('[data-allplay="play"]')].some(visible)
        }));
    }
    function restore(reason) {
        reasonLast = reason;
        armed = false;
        clearTimeout(timer);
        style.remove();
        original = null;
        if (reason === 'finish' && checkpoint) {
            const {video, time, paused, muted} = checkpoint;
            video.pause();
            if (video.seekable.length) video.currentTime = time;
            video.muted = muted;
            if (!paused) video.play().catch(() => {});
            checkpoint = null;
        }
        report(reason);
    }
    channel.onmessage = async ({data}) => {
        const video = document.querySelector('.allplay video');
        if (data === 'mute' && video) {
            checkpoint = {video, time: video.currentTime, paused: video.paused, muted: video.muted};
            video.muted = true;
            return report('mute');
        }
        if (data === 'finish') return restore('finish');
        if (data === 'restore') return restore('restored');
        if (data === 'panel' || data === 'timeout' || data === 'arm') {
            if ((data !== 'arm' && !document.fullscreenElement) || !visible(video) || video.controls || original ||
                !document.querySelector('[data-allplay="seek"]')) return report('unsupported');
            armed = data === 'arm';
            original = video;
            if (!checkpoint) checkpoint = {video, time: video.currentTime, paused: video.paused, muted: video.muted};
            video.muted = true;
            document.head.append(style);
            if (armed) {
                const root = video.closest('.allplay');
                if (!root.hasAttribute('tabindex')) root.tabIndex = -1;
                root.focus({preventScroll:true});
                requestAnimationFrame(sample);
            }
            timer = setTimeout(() => restore('expired'), data === 'timeout' ? 1400 : 25000);
            if (!visible(video)) return restore('unsupported');
            return report('panel');
        }
        if (!original || original !== video) return restore('unavailable');
        try {
            if (data === 'seek') {
                if (!video.seekable.length || video.seekable.end(0) < video.currentTime + 10)
                    return report('not-seekable');
                video.currentTime += 10;
            }
            report(data);
        } catch (error) { report(error.name); }
    };
    document.addEventListener('fullscreenchange', () => {
        if (original && !armed && !document.fullscreenElement) restore('exit');
        else report('fullscreen');
    });
    setInterval(() => {
        if (original && !armed && !original.isConnected) restore('unavailable');
        else report('tick');
    }, 350);
})();
