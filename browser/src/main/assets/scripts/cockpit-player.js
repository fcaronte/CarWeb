/*
 * Il video si prende da sé tutta la pagina. Sul cockpit (lì nessuno può toccare lo schermo) anche con l'audio; per la
 * finestrella (PiP) del telefono solo la forma: i siti posizionano il video in pixel sulle misure di prima e nella
 * finestrella se ne vedeva un pezzo. Play, pausa, salti, AdBlock e SponsorBlock sono gli script delle altre schermate.
 * Niente innerHTML né <style> (Trusted Types e CSP dei siti). Gli argomenti li mette l'app: {fit, sound, keep}; keep (il video andava quando si è
 * chiesta la finestrella): se nei primi secondi il sito lo ferma, riparte.
 */
(function (args) {
    'use strict';
    if (window.__aabCockpit || !args) return;

    const FITS = { fit: 'contain', fill: 'cover', stretch: 'fill' };
    const sheet = new CSSStyleSheet();
    let shape = args.fit;
    let video = null;
    let unmuted = false;
    let tries = 0;
    const keepUntil = Date.now() + 4000;

    function log(text) {
        try {
            console.log('AABrowser Cockpit: ' + text);
        } catch (_) {}
    }

    function largestVideo() {
        let best = null;
        let bestArea = -1;
        document.querySelectorAll('video').forEach((item) => {
            const rect = item.getBoundingClientRect();
            const area = rect.width * rect.height;
            if (area > bestArea) {
                best = item;
                bestArea = area;
            }
        });
        return best;
    }

    // Il video sopra a tutto. Un contenitore con transform o contain terrebbe dentro di sé anche un elemento "fixed": a quelli
    // sopra il video si tolgono
    function cover() {
        sheet.replaceSync(
            'video[data-aab-cockpit][data-aab-cockpit][data-aab-cockpit]{position:fixed!important;left:0!important;top:0!important;width:100vw!important;' +
            'height:100vh!important;max-width:none!important;max-height:none!important;margin:0!important;transform:none!important;' +
            'visibility:visible!important;opacity:1!important;z-index:2147483647!important;background:#000!important;' +
            'object-fit:' + (FITS[shape] || 'contain') + '!important}' +
            '[data-aab-cockpit-up]{transform:none!important;filter:none!important;perspective:none!important;contain:none!important;' +
            'will-change:auto!important;overflow:visible!important;opacity:1!important;visibility:visible!important;' +
            'z-index:2147483647!important}'
        );
        if (!document.adoptedStyleSheets.includes(sheet)) {
            document.adoptedStyleSheets = document.adoptedStyleSheets.concat(sheet);
        }
        video.setAttribute('data-aab-cockpit', '');
        for (let up = video.parentElement; up && up !== document.documentElement; up = up.parentElement) {
            up.setAttribute('data-aab-cockpit-up', '');
        }
    }

    // Il sito può partire muto perché nessuno ha toccato (YouTube): una volta sola, appena il video va
    function unmute() {
        const player = document.getElementById('movie_player');
        if (player && typeof player.unMute === 'function') player.unMute();
        video.muted = false;
        video.volume = 1;
        unmuted = true;
        log('video on the cockpit, with sound');
    }

    function keepPlaying() {
        if (!args.keep || Date.now() > keepUntil || !video || !video.paused || video.ended) return;
        log('paused while entering the small window: playing again');
        if (window.aabMarkUserPlay) window.aabMarkUserPlay();
        const player = document.getElementById('movie_player');
        if (player && typeof player.playVideo === 'function') player.playVideo();
        else video.play().catch(() => {});
    }

    function onPause(event) {
        if (event.target === video) setTimeout(keepPlaying, 0);
    }

    function tick() {
        const found = largestVideo();
        if (!found) {
            if (++tries === 40) log('no video in the page');
            return;
        }
        if (video && video !== found) video.removeAttribute('data-aab-cockpit');
        video = found;
        cover();
        keepPlaying();
        if (args.sound !== false && !unmuted && !video.paused && video.currentTime > 0) unmute();
    }

    window.__aabCockpit = {
        fit(value) {
            shape = value;
            if (video) cover();
        },
        off() {
            clearInterval(timer);
            document.removeEventListener('pause', onPause, true);
            args.keep = false;
            sheet.replaceSync('');
            document.querySelectorAll('[data-aab-cockpit], [data-aab-cockpit-up]').forEach((element) => {
                element.removeAttribute('data-aab-cockpit');
                element.removeAttribute('data-aab-cockpit-up');
            });
            delete window.__aabCockpit;
        },
    };

    document.addEventListener('pause', onPause, true);
    const timer = setInterval(tick, 500);
    tick();
})(/*AAB_ARGS*/null);
