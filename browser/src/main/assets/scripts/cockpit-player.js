/*
 * Il video sul cockpit: lì nessuno può toccare lo schermo, quindi il video si prende da sé tutta la pagina, con l'audio. È solo
 * questo: play, pausa, salti, AdBlock e SponsorBlock sono gli stessi script delle altre schermate (CockpitWebHost).
 * Niente innerHTML né <style> (Trusted Types e CSP dei siti). Gli argomenti li mette l'app.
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
            'video[data-aab-cockpit]{position:fixed!important;left:0!important;top:0!important;width:100vw!important;' +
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

    function tick() {
        const found = largestVideo();
        if (!found) {
            if (++tries === 40) log('no video in the page');
            return;
        }
        video = found;
        cover();
        if (!unmuted && !video.paused && video.currentTime > 0) unmute();
    }

    window.__aabCockpit = {
        fit(value) {
            shape = value;
            if (video) cover();
        },
    };

    setInterval(tick, 500);
    tick();
})(/*AAB_ARGS*/null);
