/*
 * Video dei siti a schermo intero: Adatta (come lo mette il sito), Riempi (tagliato ai bordi) o Allunga (deformato).
 * Toccando lo schermo compare in alto al centro una scritta con il modo, toccandola si passa al successivo; sparisce
 * dopo qualche secondo. Il modo resta per il sito (localStorage del sito, aabVideoFit) e vale a ogni schermo intero;
 * fuori dallo schermo intero la pagina resta com'è. Le pagine di CarWeb Media hanno la loro barra (video-zoom.js).
 * Regole e scritta in fogli di stile costruiti (niente innerHTML né <style>: Trusted Types e CSP dei siti), la scritta
 * in uno shadow DOM dentro l'elemento a schermo intero: il resto della pagina Chromium lo rende intoccabile. Quando è a
 * schermo intero il solo <video> (comandi standard del browser) la scritta non c'è: i suoi figli non si vedono.
 * I testi li mette l'app (VideoFit).
 */
(function (labels) {
    'use strict';
    if (window.__aabVideoFit || location.hostname === 'player.local' || !labels) return;
    window.__aabVideoFit = true;

    const MODES = ['fit', 'fill', 'stretch'];
    const KEY = 'aabVideoFit';
    const HIDE_MS = 4000;
    // Il tasto sul lettore compare dopo il tocco, che intanto è finito dove doveva: così non lo preme per sbaglio
    const INLINE_DELAY_MS = 400;
    const rules = new CSSStyleSheet();
    let mode = readMode();
    let target = null;          // il video a schermo intero
    let host = null;            // la scritta
    let button = null;
    let exitButton = null;
    let sidebarButton = null;
    let cockpitButton = null;
    let pipButton = null;
    let exoButton = null;
    let inlineVideo = null;     // il video fuori dallo schermo intero su cui è comparso il tasto della finestrella
    let hideTimer = 0;
    let inlineTimer = 0;
    let resizeObserver = null;
    let lastLogged = '';

    function currentFullscreen() {
        return document.fullscreenElement || null;
    }

    // Righe nel registro dell'app (le vede chi condivide il log): solo forme e misure, mai indirizzi. Quella di prima non si
    // ripete: il sito ridimensiona il video di continuo
    function log(text) {
        if (text === lastLogged) return;
        lastLogged = text;
        try {
            console.log('AABrowser VideoFit: ' + text);
        } catch (_) {}
    }

    function describe(element) {
        if (!element) return 'none';
        const rect = element.getBoundingClientRect();
        const id = element.id ? '#' + String(element.id).slice(0, 24) : '';
        const first = typeof element.className === 'string' ? element.className.trim().split(/\s+/)[0] : '';
        return element.tagName.toLowerCase() + id + (first ? '.' + first.slice(0, 24) : '') + ' ' +
            Math.round(rect.width) + 'x' + Math.round(rect.height);
    }

    function readMode() {
        try {
            const value = localStorage.getItem(KEY);
            return MODES.includes(value) ? value : 'fit';
        } catch (_) {
            return 'fit';
        }
    }

    function saveMode() {
        try {
            localStorage.setItem(KEY, mode);
        } catch (_) {}
    }

    // Nel documento, o nello shadow DOM che contiene il video: le regole del documento non entrano negli shadow DOM
    function useRules() {
        const root = target && target.getRootNode ? target.getRootNode() : document;
        const holder = root && root.adoptedStyleSheets ? root : document;
        if (!holder.adoptedStyleSheets.includes(rules)) {
            holder.adoptedStyleSheets = holder.adoptedStyleSheets.concat(rules);
        }
    }

    // Anche dentro gli elementi personalizzati con lo shadow DOM aperto (alcuni lettori tengono lì il video)
    function collectVideos(root, found) {
        root.querySelectorAll('video').forEach((video) => found.push(video));
        root.querySelectorAll('*').forEach((element) => {
            if (element.shadowRoot && element.localName.indexOf('-') > 0) collectVideos(element.shadowRoot, found);
        });
    }

    function largestVideo(root) {
        if (root.tagName === 'VIDEO') return root;
        const videos = [];
        collectVideos(root, videos);
        let best = null;
        let bestArea = 0;
        videos.forEach((video) => {
            const rect = video.getBoundingClientRect();
            if (rect.width * rect.height > bestArea) {
                best = video;
                bestArea = rect.width * rect.height;
            }
        });
        return best;
    }

    function clear(video) {
        rules.replaceSync('');
        if (!video) return;
        video.removeAttribute('data-aab-fit');
        video.removeAttribute('data-aab-fit-box');
    }

    // L'area a schermo intero. YouTube (sito per computer) mette a schermo intero l'intero documento (<html>), alto quanto
    // il suo contenuto, cioè quasi niente, perché il lettore è tutto in posizione fissa: vale lo schermo. Lo schermo vale
    // sempre: l'elemento a schermo intero lo riempie tutto
    function fullscreenBox(fullscreen) {
        const rect = fullscreen.getBoundingClientRect();
        const wide = innerWidth;
        const high = innerHeight;
        if (fullscreen !== document.documentElement && fullscreen !== document.body && rect.width >= wide * 0.5 && rect.height >= high * 0.5) {
            return rect;
        }
        return { left: 0, top: 0, right: wide, bottom: high, width: wide, height: high };
    }

    // Con !important: il sito che riscrive lo stile del video (YouTube a ogni ridimensionamento) non le toglie. Un video
    // grande quanto il filmato e non quanto lo schermo (YouTube) viene allargato a tutto lo schermo intero
    function apply() {
        const fullscreen = currentFullscreen();
        if (!fullscreen || !target) return;
        clear(target);
        // Con il solo video a schermo intero la scritta non c'è: quello che non si può cambiare resta com'è
        if (mode === 'fit' || fullscreen.tagName === 'VIDEO') {
            log(mode === 'fit' ? 'mode fit: the site layout stays' : 'mode ' + mode + ' not applied: only the video is in fullscreen');
            return;
        }
        useRules();
        let css = 'video[data-aab-fit="fill"]{object-fit:cover!important}' +
            'video[data-aab-fit="stretch"]{object-fit:fill!important}';
        const box = fullscreenBox(fullscreen);
        const rect = target.getBoundingClientRect();
        const covers = rect.left <= box.left + 2 && rect.top <= box.top + 2 &&
            rect.right >= box.right - 2 && rect.bottom >= box.bottom - 2;
        const position = getComputedStyle(target).position;
        if (!covers && (position === 'absolute' || position === 'fixed')) {
            const parent = position === 'fixed' ? null : target.offsetParent;
            const base = parent ? parent.getBoundingClientRect() : { left: 0, top: 0 };
            const left = box.left - base.left - (parent ? parent.clientLeft : 0);
            const top = box.top - base.top - (parent ? parent.clientTop : 0);
            css += 'video[data-aab-fit][data-aab-fit-box]{left:' + left + 'px!important;top:' + top + 'px!important;' +
                'width:' + box.width + 'px!important;height:' + box.height + 'px!important;' +
                'max-width:none!important;max-height:none!important;transform:none!important}';
            target.setAttribute('data-aab-fit-box', '');
        }
        rules.replaceSync(css);
        target.setAttribute('data-aab-fit', mode);
        log('applied ' + mode + ' covers=' + covers + ' position=' + position + ' box=' + Math.round(box.width) + 'x' +
            Math.round(box.height) + ' video=' + Math.round(rect.width) + 'x' + Math.round(rect.height));
    }

    function makeLabel() {
        host = document.createElement('div');
        // Fuori dai fogli di stile del sito: posizione e aspetto tutti qui
        host.style.cssText = 'position:fixed;top:12px;left:50%;transform:translateX(-50%);margin:0;padding:0;' +
            'border:none;background:transparent;z-index:2147483647;pointer-events:auto';
        const shadow = host.attachShadow({ mode: 'closed' });
        const look = new CSSStyleSheet();
        look.replaceSync('div{display:flex;gap:6px}' +
            'button{font:600 16px/1 system-ui,sans-serif;color:#fff;background:rgba(0,0,0,.62);border:none;' +
            'border-radius:22px;min-width:44px;height:44px;padding:0 18px;cursor:pointer}' +
            'button:active{background:rgba(70,70,70,.85)}button[hidden]{display:none}');
        shadow.adoptedStyleSheets = [look];
        const row = document.createElement('div');
        button = makeButton(() => {
            mode = MODES[(MODES.indexOf(mode) + 1) % MODES.length];
            saveMode();
            apply();
        });
        exitButton = makeButton(() => {
            window.__aabFullscreenUserExit = true;
            window.__aabFullscreenExitAt = Date.now();
            window.__aabFullscreenExitGesture = true;
            setTimeout(() => { window.__aabFullscreenExitGesture = false; }, 700);
            revealSiteControls();
            const youtubePlayer = document.getElementById('movie_player');
            if (youtubePlayer && typeof youtubePlayer.playVideo === 'function' && target && !target.paused) {
                youtubePlayer.playVideo();
            }
            try {
                if (document.fullscreenElement && document.exitFullscreen) {
                    document.exitFullscreen().catch(() => {});
                } else if (document.webkitFullscreenElement && document.webkitExitFullscreen) {
                    document.webkitExitFullscreen();
                }
            } catch (_) {}
            try {
                if (window.AndroidBridge && typeof window.AndroidBridge.exitFullscreen === 'function') {
                    window.AndroidBridge.exitFullscreen();
                }
            } catch (_) {}
            return true;
        });
        exitButton.setAttribute('aria-label', labels.exit || 'Exit fullscreen');
        exitButton.textContent = '×';
        exitButton.addEventListener('pointerdown', () => {
            window.__aabFullscreenUserExit = true;
            window.__aabFullscreenExitAt = Date.now();
            window.__aabFullscreenExitGesture = true;
            setTimeout(() => { window.__aabFullscreenExitGesture = false; }, 700);
        });
        sidebarButton = makeButton(() => {
            try {
                if (window.AndroidBridge && typeof window.AndroidBridge.toggleFullscreenSidebar === 'function') {
                    window.AndroidBridge.toggleFullscreenSidebar();
                    updateSidebarButton();
                }
            } catch (_) {}
            return true;
        });
        sidebarButton.setAttribute('aria-label', labels.sidebar || 'Sidebar');
        sidebarButton.textContent = '☰';
        cockpitButton = makeButton(sendToCockpit);
        cockpitButton.textContent = labels.cockpit || 'Cockpit';
        let playing = false;
        pipButton = makeButton(() => {
            // La scritta non deve finire nella finestrella
            const video = target || inlineVideo;
            hide();
            if (video) setTimeout(() => window.AndroidBridge.enterPip(video.videoWidth || 0, video.videoHeight || 0, playing), 100);
            return true;
        });
        pipButton.textContent = 'PiP';
        // Come stava il video prima del tocco sul tasto: se andava, deve continuare anche nella finestrella
        pipButton.addEventListener('pointerdown', () => {
            const video = target || inlineVideo;
            playing = !!video && !video.paused;
        });
        exoButton = makeButton(() => {
            if (window.__aabYtNativeOpen && window.__aabYtNativeOpen(target)) {
                hide();
                return true;
            }
            return false;
        });
        exoButton.textContent = 'ExoPlayer';
        row.append(sidebarButton, button, exitButton, exoButton, cockpitButton, pipButton);
        shadow.appendChild(row);
    }

    function sidebarAvailable() {
        try {
            return !!window.AndroidBridge &&
                typeof window.AndroidBridge.fullscreenSidebarAvailable === 'function' &&
                window.AndroidBridge.fullscreenSidebarAvailable() === true;
        } catch (_) {
            return false;
        }
    }

    function updateSidebarButton() {
        if (sidebarButton) sidebarButton.hidden = !sidebarAvailable();
    }

    // Solo nella pagina principale (l'indirizzo di un riquadro non basta a ritrovare il video) e solo se l'app dice che
    // un cockpit c'è
    function cockpitAvailable() {
        try {
            return window === window.top && !!window.AndroidBridge && window.AndroidBridge.cockpitAvailable() === true;
        } catch (_) {
            return false;
        }
    }

    // La finestrella (picture-in-picture) c'è solo nella Main sul telefono: lo dice l'app
    function pipAvailable() {
        try {
            return !!window.AndroidBridge && window.AndroidBridge.pipAvailable() === true;
        } catch (_) {
            return false;
        }
    }

    // Un passaggio, non due video insieme: qui va in pausa (la pagina resta aperta) e di là riparte dallo stesso secondo
    function sendToCockpit() {
        const video = target;
        if (!video) return;
        const sent = window.AndroidBridge.sendToCockpit(location.href, video.currentTime || 0);
        log(sent ? 'sent to the cockpit' : 'cockpit refused');
        if (!sent) return;
        if (window.aabMarkUserPause) window.aabMarkUserPause();
        const player = document.getElementById('movie_player');
        if (player && typeof player.pauseVideo === 'function') player.pauseVideo();
        else video.pause();
        document.exitFullscreen().catch(() => {});
    }

    function makeButton(onTap) {
        const item = document.createElement('button');
        item.type = 'button';
        // Il tocco sulla scritta non arriva al lettore del sito (che altrimenti mostrerebbe o toglierebbe i suoi comandi)
        ['pointerdown', 'pointerup', 'touchstart', 'touchend', 'mousedown', 'mouseup', 'dblclick'].forEach((type) => {
            item.addEventListener(type, (event) => event.stopPropagation());
        });
        item.addEventListener('click', (event) => {
            event.stopPropagation();
            event.preventDefault();
            // true: la scritta non va rimessa
            if (!onTap()) show();
        });
        return item;
    }

    function show() {
        const fullscreen = currentFullscreen();
        if (!fullscreen || !target || fullscreen.tagName === 'VIDEO') return;
        if (!host) makeLabel();
        // Di nuovo dentro, se il lettore del sito ha rifatto i suoi elementi (con <html> a schermo intero, nel <body>)
        const parent = fullscreen === document.documentElement && document.body ? document.body : fullscreen;
        if (host.parentNode !== parent) parent.appendChild(host);
        log('label shown in ' + describe(parent));
        inlineVideo = null;
        button.hidden = false;
        exitButton.hidden = false;
        updateSidebarButton();
        host.style.top = '12px';
        host.style.left = '50%';
        button.textContent = labels[mode] || mode;
        cockpitButton.hidden = !cockpitAvailable();
        pipButton.hidden = !pipAvailable();
        exoButton.hidden = !window.__aabYtNativeAvailable || !window.__aabYtNativeAvailable();
        revealSiteControls();
        clearTimeout(hideTimer);
        hideTimer = setTimeout(hide, HIDE_MS);
    }

    function revealSiteControls() {
        if (!target || !/(^|\.)youtube\.com$/.test(location.hostname)) return;
        const player = target.closest && target.closest('.html5-video-player');
        if (!player) return;
        player.classList.add('ytp-user-active');
        player.classList.remove('ytp-autohide');
        player.dispatchEvent(new MouseEvent('mousemove', {
            bubbles: true,
            clientX: innerWidth / 2,
            clientY: innerHeight / 2
        }));
    }
    window.__aabRevealYouTubeControls = revealSiteControls;

    // YouTube senza schermo intero: toccando il lettore compare, in alto al centro del video, il solo tasto della finestrella.
    // Solo nella pagina di un video già partito: scegliendo un video dall'elenco non deve capitare sotto il dito
    function showInline(x, y) {
        clearTimeout(inlineTimer);
        if (!/(^|\.)youtube\.com$/.test(location.hostname) || window !== window.top || !document.body) return;
        const href = location.href;
        if (!location.pathname.startsWith('/watch')) return;
        inlineTimer = setTimeout(() => placeInline(x, y, href), INLINE_DELAY_MS);
    }

    function placeInline(x, y, href) {
        // Il tocco ha cambiato pagina o aperto lo schermo intero
        if (location.href !== href || currentFullscreen()) return;
        const video = largestVideo(document);
        const rect = video && video.getBoundingClientRect();
        if (!rect || rect.width < 200 || x < rect.left || x > rect.right || y < rect.top || y > rect.bottom) return;
        if (!(video.currentTime > 0) || video.ended || !pipAvailable()) return;
        if (!host) makeLabel();
        if (host.parentNode !== document.body) document.body.appendChild(host);
        inlineVideo = video;
        button.hidden = true;
        exoButton.hidden = true;
        cockpitButton.hidden = true;
        pipButton.hidden = false;
        host.style.top = Math.max(0, rect.top + 8) + 'px';
        host.style.left = (rect.left + rect.width / 2) + 'px';
        clearTimeout(hideTimer);
        hideTimer = setTimeout(hide, HIDE_MS);
    }

    // Il tasto è fermo sullo schermo: se la pagina scorre non sta più sul video
    document.addEventListener('scroll', () => {
        clearTimeout(inlineTimer);
        if (inlineVideo) hide();
    }, { capture: true, passive: true });

    function hide() {
        inlineVideo = null;
        clearTimeout(inlineTimer);
        clearTimeout(hideTimer);
        if (host && currentFullscreen()) {
            button.hidden = true;
            exitButton.hidden = true;
            sidebarButton.hidden = true;
            cockpitButton.hidden = true;
            pipButton.hidden = true;
            exoButton.hidden = true;
        } else if (host) {
            host.remove();
        }
    }

    // Il lettore del sito può mettere il video dentro l'elemento a schermo intero un attimo dopo: si riprova qualche volta
    function findLater(fullscreen, attempt) {
        if (attempt > 4) return;
        setTimeout(() => {
            if (currentFullscreen() !== fullscreen || target) return;
            if (largestVideo(fullscreen)) {
                log('video found ' + attempt + ' retries later');
                enter();
            } else {
                findLater(fullscreen, attempt + 1);
            }
        }, 300 * attempt);
    }

    function enter() {
        if (resizeObserver) resizeObserver.disconnect();
        resizeObserver = null;
        clear(target);
        target = null;
        const fullscreen = document.fullscreenElement;
        // Nella pagina che contiene il riquadro a schermo intero (iframe del video) qui non c'è un video: fa lo script
        // dentro il riquadro
        target = fullscreen ? largestVideo(fullscreen) : null;
        log(fullscreen ? 'fullscreen ' + describe(fullscreen) + ', video ' + describe(target) : 'fullscreen left');
        if (!target) {
            hide();
            if (fullscreen) findLater(fullscreen, 1);
            return;
        }
        apply();
        if (window.ResizeObserver) {
            resizeObserver = new ResizeObserver(() => apply());
            resizeObserver.observe(fullscreen);
        }
        show();
    }

    document.addEventListener('fullscreenchange', enter, true);

    // Lo schermo che cambia misura (rotazione, Wide che sposta i margini): <html> a schermo intero non lo dice all'osservatore
    window.addEventListener('resize', () => {
        if (currentFullscreen() && target) apply();
    });

    // Un tocco a schermo intero mostra la scritta, insieme ai comandi del sito
    document.addEventListener('pointerdown', (event) => {
        // Il tocco sulla scritta stessa non la sposta
        if (host && event.target === host) return;
        if (!currentFullscreen()) {
            showInline(event.clientX, event.clientY);
            return;
        }
        if (target) {
            show();
            // The site's own tap handling can toggle its controls off right after: reveal again once it ran
            [80, 350].forEach((delay) => setTimeout(revealSiteControls, delay));
        } else log('tap in fullscreen without a video');
    }, { capture: true, passive: true });

    // Filmato nuovo o con altre dimensioni nello stesso video
    ['loadedmetadata', 'resize'].forEach((type) => {
        document.addEventListener(type, (event) => {
            if (event.target === target) apply();
        }, true);
    });

    log('ready in ' + (window === window.top ? 'the page' : 'a frame'));
})(/*AAB_LABELS*/null);
