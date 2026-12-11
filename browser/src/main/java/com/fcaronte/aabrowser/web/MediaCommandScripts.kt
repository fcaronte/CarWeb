package com.fcaronte.aabrowser.web


/** Play / pause / stop / next / previous / seek commands sent to the page by the Android Auto player and the voice commands. */
object MediaCommandScripts {

    const val PLAY_SCRIPT = """
        (function() {
            window.isMediaPlaying = true;
            if (typeof window.aabMarkUserPlay === 'function') window.aabMarkUserPlay();
            
            if (window.aabMediaSessionHandlers && typeof window.aabMediaSessionHandlers['play'] === 'function') {
                try { window.aabMediaSessionHandlers['play'](); return; } catch(e) {}
            }

            // YouTube: play si chiede al suo lettore. Far partire il solo <video> lo lasciava in "pausa" col video che andava, e il
            // suo tasto play non faceva più niente fino al ricaricamento (registro dell'11/12/2026, ripresa nella Main)
            try {
                var yt = /(^|\.)youtube(kids)?\.com/.test(location.hostname) && document.querySelector('#movie_player');
                if (yt && typeof yt.playVideo === 'function' && typeof yt.getPlayerState === 'function') {
                    yt.playVideo();
                    // Per qualche secondo: se il lettore dice "in pausa" ma il video avanza, pausa e play li rimettono d'accordo
                    clearInterval(window.__aabYtSync);
                    var checks = 0, lastTime = -1, apart = 0;
                    window.__aabYtSync = setInterval(function() {
                        var v = yt.querySelector('video');
                        if (++checks > 20 || !v || window.isMediaPlaying === false) { clearInterval(window.__aabYtSync); return; }
                        var moving = lastTime >= 0 && v.currentTime > lastTime + 0.2;
                        lastTime = v.currentTime;
                        apart = (yt.getPlayerState() === 2 && !v.paused && moving) ? apart + 1 : 0;
                        if (apart >= 2) {
                            apart = 0;
                            console.log('AABrowser: YouTube says paused while the video plays: syncing the player');
                            yt.pauseVideo();
                            yt.playVideo();
                        }
                    }, 500);
                    return;
                }
            } catch (e) {}

            function smartClick(el) {
                if (!el) return false;
                try { 
                    el.focus();
                    el.click(); 
                    return true; 
                } catch(e) {
                    try {
                        el.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
                        el.dispatchEvent(new MouseEvent('mouseup', { bubbles: true }));
                        el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, view: window }));
                        return true;
                    } catch(err) { return false; }
                }
            }

            function tryPlayAll(win) {
                try {
                    win.document.querySelectorAll('video, audio').forEach(v => {
                        if (v.paused) {
                            if (v.readyState === 0 && v.load) v.load();
                            v.play().catch(err => {
                                if (v.load) { try { v.load(); v.play(); } catch(e) {} }
                            });
                        }
                    });
                    for (let i = 0; i < win.frames.length; i++) {
                        tryPlayAll(win.frames[i]);
                    }
                } catch(e) {}
            }

            // Spotify (web per telefono): il tasto play/pausa del player compatto (la barra in basso) non ha gli stessi nomi di quello del
            // player a schermo intero, e i selettori generici qui sotto cadevano su altri tasti (play delle schede). Prima il tasto
            // giusto, scelto dall'etichetta (play o pausa, nelle lingue dell'app) nella barra e poi nel resto della pagina
            try {
                if (location.host.indexOf('spotify.com') >= 0) {
                    var wantPause = false;
                    var playRe = /(^|\W)(play|riprod|reprod|lire|abspiel|wiedergabe|воспроизв|播放|تشغيل|चलाएं|lejátsz)/i;
                    var pauseRe = /(paus|пауз|暂停|إيقاف|रोकें|szünet)/i;
                    var badRe = /(add|save|like|aggiung|salva|preferit|favorit|queue|coda|next|prossim|previous|precedent|shuffle|casual|repeat|ripet|volume|mute|share|condivi|more|altro|altre)/i;
                    var bar = document.querySelector('[data-testid="floating-now-playing-bar"], [data-testid="now-playing-bar"], [data-testid="now-playing-widget"], [data-testid="footer-player"]');
                    var scopes = bar ? [bar, document] : [document];
                    var picked = null, pickedLabel = '', seen = [];
                    for (var si = 0; si < scopes.length && !picked; si++) {
                        var list = scopes[si].querySelectorAll('button, [role="button"]');
                        for (var bi = 0; bi < list.length; bi++) {
                            var b = list[bi];
                            var label = (b.getAttribute('aria-label') || b.getAttribute('title') || '');
                            var tid = b.getAttribute('data-testid') || '';
                            if (si === 0 && seen.length < 8) seen.push(tid + '|' + label.slice(0, 16));
                            if (badRe.test(label) && !/play|paus/i.test(tid)) continue;
                            var isPause = tid === 'control-button-pause' || pauseRe.test(label);
                            var isPlay = tid === 'control-button-play' || (!isPause && playRe.test(label));
                            if (wantPause ? isPause : isPlay) { picked = b; pickedLabel = label || tid; break; }
                        }
                    }
                    // Barra compatta: il tasto play/pausa non ha etichetta né testid (nel registro: «add-button|…; |»). Se non si è trovato
                    // niente per etichetta, è l'ultimo tasto senza nome della barra; si guarda lo stato dell'audio per non invertirlo
                    if (!picked && bar) {
                        var media = document.querySelector('audio, video');
                        if (media && media.paused === wantPause) {
                            window.__aabCmd = (wantPause ? 'pause' : 'play') + ': already ' + (wantPause ? 'paused' : 'playing') + ' (compact bar)';
                            return;
                        }
                        var bare = Array.prototype.filter.call(bar.querySelectorAll('button, [role="button"]'), function(b) {
                            return !(b.getAttribute('aria-label') || b.getAttribute('title') || b.getAttribute('data-testid'));
                        });
                        if (bare.length) { picked = bare[bare.length - 1]; pickedLabel = 'unlabeled button of the compact bar'; }
                    }
                    if (picked) {
                        smartClick(picked);
                        window.__aabCmd = (wantPause ? 'pause' : 'play') + ': clicked [' + pickedLabel.slice(0, 20) + '] ' + (bar ? 'in the bar' : 'in the page');
                        return;
                    }
                    window.__aabCmd = (wantPause ? 'pause' : 'play') + ': no matching button; bar=' + (bar ? 'yes' : 'no') + ' buttons=' + seen.join(';');
                }
            } catch (e) { window.__aabCmd = 'error: ' + e; }

            tryPlayAll(window);

            const playSelectors = [
                '[data-testid="control-button-play"]',
                '[data-testid="control-button-playpause"]',
                '[data-testid="play-button"]',
                '.ytp-play-button',
                'ytmusic-player-bar .play-pause-button',
                '#play-pause-button',
                '.vjs-play-control',
                '.vjs-big-play-button',
                '.play-btn',
                '.play-button',
                '.play-icon',
                '.jw-display-icon-container',
                '.vjs-paused .vjs-play-control',
                'button[aria-label*="Play" i]',
                'button[aria-label*="Riproduci" i]',
                'button[aria-label*="Suona" i]',
                'button[aria-label*="Ascolta" i]',
                'button[aria-label*="Reproducir" i]',
                'button[aria-label*="Reproduzir" i]',
                'button[aria-label*="Lire" i]',
                'button[aria-label*="Abspielen" i]',
                'button[aria-label*="Wiedergabe" i]',
                'button[title*="Play" i]',
                'button[title*="Riproduci" i]',
                'button[title*="Reproducir" i]',
                'button[title*="Reproduzir" i]',
                'button[title*="Lire" i]',
                'button[title*="Abspielen" i]',
                '[aria-label="Play"]',
                '[aria-label="Riproduci"]',
                '[aria-label="Reproducir"]',
                '[aria-label="Reproduzir"]',
                '[aria-label="Lire"]'
            ];

            for (const sel of playSelectors) {
                const btn = document.querySelector(sel);
                if (btn) {
                    const aria = (btn.getAttribute('aria-label') || btn.getAttribute('title') || '').toLowerCase();
                    if (aria.includes('pause') || aria.includes('pausa')) return;
                    if (smartClick(btn)) break;
                }
            }
        })();
    """

    const val PAUSE_SCRIPT = """
        (function() {
            window.isMediaPlaying = false;
            if (typeof window.aabMarkUserPause === 'function') window.aabMarkUserPause();

            if (window.aabMediaSessionHandlers && typeof window.aabMediaSessionHandlers['pause'] === 'function') {
                try { window.aabMediaSessionHandlers['pause'](); return; } catch(e) {}
            }

            function smartClick(el) {
                if (!el) return false;
                try { el.click(); return true; } catch(e) {
                    try {
                        el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, view: window }));
                        return true;
                    } catch(err) { return false; }
                }
            }

            function tryPauseAll(win) {
                try {
                    win.document.querySelectorAll('video, audio').forEach(v => {
                        try { v.pause(); } catch(e) {}
                    });
                    for (let i = 0; i < win.frames.length; i++) {
                        tryPauseAll(win.frames[i]);
                    }
                } catch(e) {}
            }

            // Spotify (web per telefono): il tasto play/pausa del player compatto (la barra in basso) non ha gli stessi nomi di quello del
            // player a schermo intero, e i selettori generici qui sotto cadevano su altri tasti (play delle schede). Prima il tasto
            // giusto, scelto dall'etichetta (play o pausa, nelle lingue dell'app) nella barra e poi nel resto della pagina
            try {
                if (location.host.indexOf('spotify.com') >= 0) {
                    var wantPause = true;
                    var playRe = /(^|\W)(play|riprod|reprod|lire|abspiel|wiedergabe|воспроизв|播放|تشغيل|चलाएं|lejátsz)/i;
                    var pauseRe = /(paus|пауз|暂停|إيقاف|रोकें|szünet)/i;
                    var badRe = /(add|save|like|aggiung|salva|preferit|favorit|queue|coda|next|prossim|previous|precedent|shuffle|casual|repeat|ripet|volume|mute|share|condivi|more|altro|altre)/i;
                    var bar = document.querySelector('[data-testid="floating-now-playing-bar"], [data-testid="now-playing-bar"], [data-testid="now-playing-widget"], [data-testid="footer-player"]');
                    var scopes = bar ? [bar, document] : [document];
                    var picked = null, pickedLabel = '', seen = [];
                    for (var si = 0; si < scopes.length && !picked; si++) {
                        var list = scopes[si].querySelectorAll('button, [role="button"]');
                        for (var bi = 0; bi < list.length; bi++) {
                            var b = list[bi];
                            var label = (b.getAttribute('aria-label') || b.getAttribute('title') || '');
                            var tid = b.getAttribute('data-testid') || '';
                            if (si === 0 && seen.length < 8) seen.push(tid + '|' + label.slice(0, 16));
                            if (badRe.test(label) && !/play|paus/i.test(tid)) continue;
                            var isPause = tid === 'control-button-pause' || pauseRe.test(label);
                            var isPlay = tid === 'control-button-play' || (!isPause && playRe.test(label));
                            if (wantPause ? isPause : isPlay) { picked = b; pickedLabel = label || tid; break; }
                        }
                    }
                    // Barra compatta: il tasto play/pausa non ha etichetta né testid (nel registro: «add-button|…; |»). Se non si è trovato
                    // niente per etichetta, è l'ultimo tasto senza nome della barra; si guarda lo stato dell'audio per non invertirlo
                    if (!picked && bar) {
                        var media = document.querySelector('audio, video');
                        if (media && media.paused === wantPause) {
                            window.__aabCmd = (wantPause ? 'pause' : 'play') + ': already ' + (wantPause ? 'paused' : 'playing') + ' (compact bar)';
                            return;
                        }
                        var bare = Array.prototype.filter.call(bar.querySelectorAll('button, [role="button"]'), function(b) {
                            return !(b.getAttribute('aria-label') || b.getAttribute('title') || b.getAttribute('data-testid'));
                        });
                        if (bare.length) { picked = bare[bare.length - 1]; pickedLabel = 'unlabeled button of the compact bar'; }
                    }
                    if (picked) {
                        smartClick(picked);
                        window.__aabCmd = (wantPause ? 'pause' : 'play') + ': clicked [' + pickedLabel.slice(0, 20) + '] ' + (bar ? 'in the bar' : 'in the page');
                        return;
                    }
                    window.__aabCmd = (wantPause ? 'pause' : 'play') + ': no matching button; bar=' + (bar ? 'yes' : 'no') + ' buttons=' + seen.join(';');
                }
            } catch (e) { window.__aabCmd = 'error: ' + e; }

            tryPauseAll(window);

            const pauseSelectors = [
                '[data-testid="control-button-pause"]',
                '[data-testid="control-button-playpause"]',
                '.ytp-play-button',
                'ytmusic-player-bar .play-pause-button',
                '#play-pause-button',
                '.vjs-play-control',
                '.pause-btn',
                '.pause-button',
                '.pause-icon',
                'button[aria-label*="Pause" i]',
                'button[aria-label*="Pausa" i]',
                'button[aria-label*="Pausar" i]',
                'button[aria-label*="In pausa" i]',
                'button[title*="Pause" i]',
                'button[title*="Pausa" i]',
                'button[title*="Pausar" i]',
                '[aria-label="Pause"]',
                '[aria-label="Pausa"]',
                '[aria-label="Pausar"]'
            ];

            for (const sel of pauseSelectors) {
                const btn = document.querySelector(sel);
                if (btn) {
                    const aria = (btn.getAttribute('aria-label') || btn.getAttribute('title') || '').toLowerCase();
                    if (aria.includes('play') || aria.includes('riproduci')) return;
                    if (smartClick(btn)) break;
                }
            }
        })();
    """

    const val STOP_SCRIPT = """
        (function() {
            window.isMediaPlaying = false;
            if (typeof window.aabMarkUserPause === 'function') window.aabMarkUserPause();

            function smartClick(el) {
                if (!el) return false;
                try { el.click(); return true; } catch(e) {
                    try {
                        el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, view: window }));
                        return true;
                    } catch(err) { return false; }
                }
            }

            document.querySelectorAll('video, audio').forEach(v => {
                try { v.pause(); } catch(e) {}
            });

            const pauseSelectors = [
                '[data-testid="control-button-pause"]',
                '[data-testid="control-button-playpause"]',
                '.ytp-play-button',
                'ytmusic-player-bar .play-pause-button',
                'button[aria-label*="Pause" i]',
                'button[aria-label*="Pausa" i]'
            ];

            for (const sel of pauseSelectors) {
                const btn = document.querySelector(sel);
                if (btn) {
                    if (smartClick(btn)) break;
                }
            }
        })();
    """

    const val NEXT_SCRIPT = """
(function() {
    const host = window.location.hostname.toLowerCase();

    if (window.aabMediaSessionHandlers &&
        typeof window.aabMediaSessionHandlers['nexttrack'] === 'function') {
        try {
            window.aabMediaSessionHandlers['nexttrack']({ action: 'nexttrack' });
            return;
        } catch(e) {}
    }

    // Una pagina che vuole il suo comando senza cambiare i tasti di Android Auto (Podcast: -10/+10 s anche al volante)
    if (typeof window.aabNextItem === 'function') {
        try {
            window.aabNextItem();
            return;
        } catch(e) {}
    }

    function smartClick(el) {
        if (!el) return false;

        try {
            el.focus();
            el.click();
            return true;
        } catch(e) {
            try {
                el.dispatchEvent(new MouseEvent('mousedown', {
                    bubbles: true
                }));
                el.dispatchEvent(new MouseEvent('mouseup', {
                    bubbles: true
                }));
                el.dispatchEvent(new MouseEvent('click', {
                    bubbles: true,
                    cancelable: true,
                    view: window
                }));
                return true;
            } catch(err) {
                return false;
            }
        }
    }

    /*
     * YOUTUBE
     */
    if (host.includes('youtube.com') ||
        host.includes('youtubekids.com')) {

        const video = document.querySelector('video');
        if (!video) return;

        let attempts = 0;
        // Video singolo: il pulsante non c'è, inutile aspettarlo. Qui si arriva solo con una richiesta esplicita (a voce,
        // o dai tasti con la scelta "video precedente / successivo"): con -10/+10 s i tasti saltano da soli (CarMediaService)
        const singleVideo = location.pathname === '/watch' && !location.search.includes('list=');
        const maxAttempts = singleVideo ? 1 : 15;

        function findNextButton() {
            const primary = document.querySelector(
                '.ytp-next-button:not(.ytp-button-disabled), ' +
                'a.ytp-next-button:not(.ytp-button-disabled), ' +
                'button.ytp-next-button:not(.ytp-button-disabled), ' +
                '.ytm-next-button:not([disabled]), ' +
                '#next-button:not([disabled]), ' +
                'ytmusic-player-bar .next-button:not([disabled]), ' +
                '.player-control-next:not([disabled]), ' +
                '[data-testid="control-button-skip-forward"]:not([disabled])'
            );
            if (primary) return primary;

            const nextKeywords = ['next', 'successiv', 'suivant', 'siguient', 'siguiente', 'nächste', 'naechste', 'seguint', 'seguente', 'próximo', 'proximo', 'следующ', 'التالي', 'अगला', 'következő', '下一个'];

            const candidates = document.querySelectorAll('button, a, [role="button"]');
            for (let i = 0; i < candidates.length; i++) {
                const el = candidates[i];
                if (el.disabled || el.classList.contains('ytp-button-disabled') || el.getAttribute('aria-disabled') === 'true') continue;
                const label = (el.getAttribute('aria-label') || '').toLowerCase();
                const cls = (el.className || '').toString().toLowerCase();
                const id = (el.id || '').toLowerCase();
                if (cls.includes('ytp-next') || cls.includes('ytm-next') || id.includes('next-button')) return el;
                if (nextKeywords.some(k => label.includes(k))) return el;
            }
            return null;
        }

        function findSuggestedVideo() {
            const current = new URLSearchParams(location.search).get('v');
            const links = document.querySelectorAll('ytm-video-with-context-renderer a[href*="/watch?v="]');
            for (const link of links) {
                const box = link.getBoundingClientRect();
                if (box.width > 0 && box.height > 0 && new URL(link.href).searchParams.get('v') !== current) return link;
            }
            return null;
        }

        function tryNext() {
            attempts++;

            if (attempts === 1 && video) {
                video.dispatchEvent(new MouseEvent('mousemove', { bubbles: true }));
            }

            const nextBtn = findNextButton();

            if (nextBtn &&
                !nextBtn.disabled &&
                !nextBtn.classList.contains('ytp-button-disabled')) {

                console.log(
                    "AABrowser: YouTube NEXT found"
                );

                smartClick(nextBtn);
                return;
            }

            /*
             * YouTube può impiegare tempo per creare
             * o aggiornare il pulsante della playlist.
             *
             * Aspettiamo fino a 1.5 secondi.
             */
            if (attempts < maxAttempts) {
                setTimeout(tryNext, 100);
                return;
            }

            const suggested = singleVideo ? findSuggestedVideo() : null;
            if (suggested) {
                console.log("AABrowser: YouTube NEXT opens a suggested video");
                smartClick(suggested);
                return;
            }

            /*
             * Fallback solamente se il pulsante
             * non è realmente disponibile.
             */
            console.log(
                "AABrowser: YouTube NEXT unavailable, fallback +10s"
            );

            if (video && isFinite(video.duration)) {
                video.currentTime = Math.min(
                    video.duration,
                    video.currentTime + 10
                );
            }
        }

        tryNext();
        return;
    }

    /*
     * Spotify (se non ha registrato i comandi nella Media Session): pulsante del brano successivo
     */
    if (host.includes('spotify.com')) {
        const spotifyNext = document.querySelector('[data-testid="control-button-skip-forward"]');
        if (spotifyNext) {
            smartClick(spotifyNext);
            return;
        }
    }

    /*
     * Altri player
     */
    const video =
        document.querySelector('video:not([paused])') ||
        document.querySelector('video');

    if (video && isFinite(video.duration)) {
        video.currentTime = Math.min(
            video.duration,
            video.currentTime + 10
        );
    }
})();
"""

    const val PREVIOUS_SCRIPT = """
(function() {
    const host = window.location.hostname.toLowerCase();

    if (window.aabMediaSessionHandlers &&
        typeof window.aabMediaSessionHandlers['previoustrack'] === 'function') {
        try {
            window.aabMediaSessionHandlers['previoustrack']({ action: 'previoustrack' });
            return;
        } catch(e) {}
    }

    // Una pagina che vuole il suo comando senza cambiare i tasti di Android Auto (Podcast: -10/+10 s anche al volante)
    if (typeof window.aabPreviousItem === 'function') {
        try {
            window.aabPreviousItem();
            return;
        } catch(e) {}
    }

    function smartClick(el) {
        if (!el) return false;

        try {
            el.focus();
            el.click();
            return true;
        } catch(e) {
            try {
                el.dispatchEvent(new MouseEvent('mousedown', {
                    bubbles: true
                }));
                el.dispatchEvent(new MouseEvent('mouseup', {
                    bubbles: true
                }));
                el.dispatchEvent(new MouseEvent('click', {
                    bubbles: true,
                    cancelable: true,
                    view: window
                }));
                return true;
            } catch(err) {
                return false;
            }
        }
    }

    /*
     * YOUTUBE
     */
    if (host.includes('youtube.com') ||
        host.includes('youtubekids.com')) {

        const video = document.querySelector('video');
        if (!video) return;

        let attempts = 0;
        // Video singolo: il pulsante non c'è, inutile aspettarlo. Qui si arriva solo con una richiesta esplicita (a voce,
        // o dai tasti con la scelta "video precedente / successivo"): con -10/+10 s i tasti saltano da soli (CarMediaService)
        const singleVideo = location.pathname === '/watch' && !location.search.includes('list=');
        const maxAttempts = singleVideo ? 1 : 15;

        function findPreviousButton() {
            const primary = document.querySelector(
                '.ytp-prev-button:not(.ytp-button-disabled), ' +
                'a.ytp-prev-button:not(.ytp-button-disabled), ' +
                'button.ytp-prev-button:not(.ytp-button-disabled), ' +
                '.ytm-prev-button:not([disabled]), ' +
                '#previous-button:not([disabled]), ' +
                'ytmusic-player-bar .prev-button:not([disabled]), ' +
                '.player-control-prev:not([disabled]), ' +
                '[data-testid="control-button-skip-back"]:not([disabled])'
            );
            if (primary) return primary;

            const prevKeywords = ['previous', 'precedent', 'précédent', 'anterior', 'vorherig', 'vorherige', 'precedente', 'previa', 'предыдущ', 'السابق', 'पिछला', 'előző', '上一个'];

            const candidates = document.querySelectorAll('button, a, [role="button"]');
            for (let i = 0; i < candidates.length; i++) {
                const el = candidates[i];
                if (el.disabled || el.classList.contains('ytp-button-disabled') || el.getAttribute('aria-disabled') === 'true') continue;
                const label = (el.getAttribute('aria-label') || '').toLowerCase();
                const cls = (el.className || '').toString().toLowerCase();
                const id = (el.id || '').toLowerCase();
                if (cls.includes('ytp-prev') || cls.includes('ytm-prev') || id.includes('prev-button') || id.includes('previous-button')) return el;
                if (prevKeywords.some(k => label.includes(k))) return el;
            }
            return null;
        }

        function tryPrevious() {
            attempts++;

            if (attempts === 1 && video) {
                video.dispatchEvent(new MouseEvent('mousemove', { bubbles: true }));
            }

            const prevBtn = findPreviousButton();

            if (prevBtn &&
                !prevBtn.disabled &&
                !prevBtn.classList.contains('ytp-button-disabled')) {

                console.log(
                    "AABrowser: YouTube PREVIOUS found"
                );

                smartClick(prevBtn);
                return;
            }

            /*
             * Aspetta che YouTube aggiorni
             * il player/playlist.
             */
            if (attempts < maxAttempts) {
                setTimeout(tryPrevious, 100);
                return;
            }

            // Da capo; se è già all'inizio, la pagina di prima
            if (singleVideo) {
                console.log("AABrowser: YouTube PREVIOUS on a single video");
                if (video.currentTime > 5) video.currentTime = 0;
                else history.back();
                return;
            }

            /*
             * Fallback solamente se il pulsante
             * non è realmente disponibile.
             */
            console.log(
                "AABrowser: YouTube PREVIOUS unavailable, fallback -10s"
            );

            if (video && isFinite(video.duration)) {
                video.currentTime = Math.max(
                    0,
                    video.currentTime - 10
                );
            }
        }

        tryPrevious();
        return;
    }

    /*
     * Spotify (se non ha registrato i comandi nella Media Session): pulsante del brano precedente
     */
    if (host.includes('spotify.com')) {
        const spotifyPrevious = document.querySelector('[data-testid="control-button-skip-back"]');
        if (spotifyPrevious) {
            smartClick(spotifyPrevious);
            return;
        }
    }

    /*
     * Altri player
     */
    const video =
        document.querySelector('video:not([paused])') ||
        document.querySelector('video');

    if (video && isFinite(video.duration)) {
        video.currentTime = Math.max(
            0,
            video.currentTime - 10
        );
    }
})();
"""

    fun getSeekScript(pos: Long): String {
        return """
        (function() {
            const media = document.querySelector('video, audio');
            if (media) media.currentTime = ${pos / 1000.0};
        })();
        """.trimIndent()
    }
}
