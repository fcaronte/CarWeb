/*
 * Collega uno stream della TV (l'indirizzo e il tipo dati da /api/tv/play) a un <video>: hls.js, mpegts.js o il video da
 * solo. Lo usano la TV (tv.js) e il video mandato sul cockpit (cockpit.html): le differenze (errori, ripresa) le decidono
 * loro. [on]: hls(hls, data) per gli errori gravi di hls.js, ts() per quelli di mpegts.js.
 */
(function (root) {
    'use strict';

    function open(media, info, on) {
        const Hls = root.Hls;
        const mpegts = root.mpegts;
        let hls = null;
        let ts = null;
        if (info.kind === 'hls' && Hls && Hls.isSupported()) {
            hls = new Hls({ backBufferLength: 30, maxBufferLength: 30 });
            hls.on(Hls.Events.ERROR, (event, data) => {
                if (data.fatal && on.hls) on.hls(hls, data);
            });
            hls.loadSource(info.url);
            hls.attachMedia(media);
        } else if ((info.kind === 'ts' || info.kind === 'flv') && mpegts && mpegts.getFeatureList().mseLivePlayback) {
            ts = mpegts.createPlayer(
                { type: info.kind === 'flv' ? 'flv' : 'mpegts', isLive: true, url: info.url },
                { enableWorker: false, lazyLoad: false, autoCleanupSourceBuffer: true }
            );
            if (on.ts) ts.on(mpegts.Events.ERROR, on.ts);
            ts.attachMediaElement(media);
            ts.load();
        } else {
            media.src = info.url;
        }
        const attempt = media.play();
        if (attempt && attempt.catch) attempt.catch(() => {});
        return { hls, ts };
    }

    root.AABStream = { open };
})(window);
