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
    let hovered = false;
    function report(event) {
        const root = document.querySelector('.allplay');
        const video = root?.querySelector('video');
        const rail = root?.querySelector('[data-allplay="seek"]');
        if (rail && video?.currentTime > .3 && !hovered) {
            hovered = true;
            const box = rail.getBoundingClientRect();
            for (const type of ['mouseenter', 'mousemove'])
                rail.dispatchEvent(new MouseEvent(type, {bubbles:true, clientX:box.left+box.width*.5, clientY:box.top+box.height*.5}));
        }
        const buttons = [...document.querySelectorAll('.select__item-text, [data-allplay="play"], [data-allplay="seek"]')];
        const nodes = [...document.querySelectorAll(controls)];
        channel.postMessage(JSON.stringify({
            event,
            preview: { hovered,
                tracks: [...(video?.textTracks || [])].map(t => ({kind:t.kind,cues:t.cues?.length || 0})),
                nodes: [...document.querySelectorAll('[class]')].map(e=>String(e.className)).filter(c=>/thumb|preview|storyboard|sprite/i.test(c)).slice(0,10),
                resources: performance.getEntriesByType('resource').reduce((a,r)=>{
                    const path = new URL(r.name, location.href).pathname;
                    const ext = path.match(/\.(vtt|jpg|jpeg|webp|png|m3u8)$/i)?.[1];
                    if (ext) a[ext]=(a[ext]||0)+1;
                    return a;
                },{})
            },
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
    async function measurePreview(main) {
        const result = {playlists: []};
        const publish = () => channel.postMessage(JSON.stringify({event:'preview-result', result}));
        const entries = [...new Set(performance.getEntriesByType('resource')
            .map(r => r.name).filter(name => new URL(name).pathname.endsWith('.m3u8')))].slice(0, 6);
        let source, masterAddress;
        for (const address of entries) {
            try {
                const response = await fetch(address, {signal: AbortSignal.timeout(4000)});
                if (!response.ok) {
                    result.playlists.push({status:response.status});
                    continue;
                }
                const body = await response.text();
                const master = /^#EXT-X-STREAM-INF:/m.test(body);
                const images = /^#EXT-X-(IMAGE-STREAM-INF|IMAGES-ONLY)(:|\s|$)/m.test(body);
                const iframe = /^#EXT-X-I-FRAME-STREAM-INF:/m.test(body);
                const media = /^#EXTINF:/m.test(body);
                const heights = [...body.matchAll(/^#EXT-X-STREAM-INF:.*?RESOLUTION=\d+x(\d+)/gm)]
                    .map(match => Number(match[1]));
                result.playlists.push({master, images, iframe, media, heights});
                if (media && !images) source = address;
                if (master) masterAddress = address;
            } catch (error) {
                result.playlists.push({error:error.name});
            }
        }
        if (result.playlists.some(p => p.images) || !source || !main) return publish();
        const secondary = document.createElement('video');
        secondary.muted = true;
        secondary.playsInline = true;
        secondary.preload = 'auto';
        secondary.style.cssText = 'position:absolute;top:0;left:0;width:160px;height:90px;opacity:.01;pointer-events:none';
        const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
        function counters() {
            const q = main.getVideoPlaybackQuality();
            return [performance.now(), main.currentTime, q.totalVideoFrames, q.droppedVideoFrames];
        }
        function delta(start) {
            return counters().map((value, i) => Math.round((value-start[i])*100)/100);
        }
        let waits = 0;
        let engine;
        const Hls = window.Hls;
        result.hlsEngine = typeof Hls?.isSupported === 'function' && Hls.isSupported();
        result.nativeHls = secondary.canPlayType('application/vnd.apple.mpegurl');
        const onWaiting = () => waits++;
        main.addEventListener('waiting', onWaiting);
        try {
            const baseline = counters();
            await wait(6000);
            result.baseline = {sample:delta(baseline), waits, height:main.videoHeight};
            waits = 0;
            const concurrent = counters();
            (document.fullscreenElement || document.body).append(secondary);
            if (result.hlsEngine) {
                engine = new Hls({autoStartLoad:false, maxBufferLength:4, maxMaxBufferLength:8});
                engine.on(Hls.Events.MANIFEST_PARSED, () => {
                    const lowest = engine.levels.reduce((best, level, i, levels) =>
                        level.bitrate < levels[best].bitrate ? i : best, 0);
                    engine.startLevel = lowest;
                    engine.loadLevel = lowest;
                    engine.startLoad(0);
                });
                engine.attachMedia(secondary);
                engine.loadSource(masterAddress || source);
            } else {
                secondary.src = source;
            }
            const until = performance.now() + 6000;
            while (secondary.readyState < 2 && !secondary.error && performance.now() < until) await wait(100);
            result.secondary = {ready: secondary.readyState, error: secondary.error?.code || 0,
                width: secondary.videoWidth, height: secondary.videoHeight, seekMs: []};
            if (secondary.readyState >= 2) {
                for (const position of [.15, .5, .75]) {
                    const start = performance.now();
                    secondary.currentTime = secondary.duration * position;
                    while ((secondary.seeking || secondary.readyState < 2) && performance.now()-start < 3000) await wait(50);
                    result.secondary.seekMs.push(secondary.seeking || secondary.readyState < 2 ? null : Math.round(performance.now()-start));
                }
            }
            await wait(Math.max(0, 6000 - (performance.now()-concurrent[0])));
            result.concurrent = {sample:delta(concurrent), waits, paused:main.paused, connected:main.isConnected, height:main.videoHeight};
        } catch (error) {
            result.error = error.name;
        } finally {
            main.removeEventListener('waiting', onWaiting);
            engine?.destroy();
            secondary.removeAttribute('src');
            secondary.load();
            secondary.remove();
        }
        publish();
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
        if (data === 'inspect-tracks') {
            const player = document.querySelector('.allplay');
            const options = name => [...(player?.querySelectorAll('[data-allplay="' + name + '"]') || [])]
                .slice(0, 15).map(el => ({tag:el.tagName, value:el.hasAttribute('value'),
                    name:el.textContent.trim().slice(0, 45)}));
            const selects = [...document.querySelectorAll('.select')].slice(0, 6).map(el => ({
                current:el.querySelector('.select__item-text')?.textContent.trim().slice(0, 50),
                entries:[...el.querySelectorAll('.select__drop-item')].slice(0, 15)
                    .map(item => item.textContent.trim().slice(0, 50))
            }));
            channel.postMessage(JSON.stringify({event:'tracks-result', selects,
                ready:video?.readyState, audio:options('audio'), language:options('language'),
                textTracks:[...(video?.textTracks || [])].map(track => track.language).slice(0, 15)}));
            return;
        }
        if (data === 'probe-translation') {
            const selected = () => [...document.querySelectorAll('.select__item-text')]
                .filter(el => el.getClientRects().length).map(el => el.textContent.trim());
            const controls = [...document.querySelectorAll('.select')].filter(el => el.getClientRects().length);
            const group = controls.find(el => {
                const caption = el.querySelector('.select__item-text')?.textContent.trim();
                return caption && !/^(Сезон|Серия|Season|Episode)\s/i.test(caption);
            });
            if (group && !group.querySelector('.select__drop-item'))
                (group.querySelector('.select__item') || group.querySelector('.select__item-text'))?.click();
            await new Promise(resolve => setTimeout(resolve, 200));
            const items = [...(group?.querySelectorAll('.select__drop-item') || [])];
            const labels = items.map(el => el.textContent.trim().slice(0, 55)).slice(0, 12);
            const snapshot = () => {
                const media = document.querySelector('.allplay video');
                return {selected:selected(), time:Math.round(media?.currentTime || 0),
                    ready:media?.readyState, paused:media?.paused, full:!!document.fullscreenElement};
            };
            const before = snapshot();
            const choice = items.find(el => !el.classList.contains('active') &&
                el.textContent.trim() !== group.querySelector('.select__item-text')?.textContent.trim());
            if (choice) choice.click();
            await new Promise(resolve => setTimeout(resolve, 4500));
            const after = snapshot();
            channel.postMessage(JSON.stringify({event:'translation-result', labels, before, after, clicked:!!choice}));
            return;
        }
        if (data === 'measure-preview') return measurePreview(video);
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
