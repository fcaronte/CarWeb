/*
 * Automatic video fullscreen. The browser only allows requestFullscreen while a user activation is active,
 * so this deliberately does not force fullscreen for autoplay or media commands sent from Android Auto.
 */
(function (root) {
    'use strict';

    const mode = /*AAB_MODE*/null;
    const host = String(root.location && root.location.hostname || '').toLowerCase();
    const isCarWebMedia = host === 'player.local';

    function log(text) {
        try { console.log('AABrowser AutoFullscreen: ' + text); } catch (_) {}
    }

    // The app decides at every video (the setting can change while the page is open); mode is the fallback
    function enabled() {
        try {
            if (root.AndroidBridge && typeof root.AndroidBridge.autoFullscreenAllowed === 'function') {
                return !!root.AndroidBridge.autoFullscreenAllowed();
            }
        } catch (_) {}
        return mode === 'both';
    }

    function targetFor(video) {
        if (isCarWebMedia) {
            return video.closest && (video.closest('.stage') || video.closest('.zoom-box')) || video;
        }
        // Fullscreening the bare <video> gives Android only the native video view. The
        // page controls (VideoFit, including mode and exit) stay outside that view.
        // Use the site's player container so its controls and the saved fit mode travel
        // with the fullscreen content. YouTube and the common web players have stable
        // container classes; the parent fallback covers simpler players.
        const selectors = [
            '.html5-video-player',
            '.video-js',
            '.jwplayer',
            '.plyr',
            '[data-vjs-player]',
            '[class*="video-player"]',
            '[class*="player-container"]'
        ];
        for (const selector of selectors) {
            const player = video.closest && video.closest(selector);
            if (player && player !== root.document.documentElement && player !== root.document.body) return player;
        }
        return video.parentElement || video;
    }

    function hasUserActivation() {
        return !!(root.navigator && root.navigator.userActivation && root.navigator.userActivation.isActive) ||
            !!root.__aabAutoFullscreenGesture;
    }

    function isYouTube() {
        return /(^|\.)youtube\.com$/.test(host);
    }

    function enterYouTubeFullscreen() {
        if (!isYouTube()) return false;
        const button = root.document.querySelector(
            '.ytp-fullscreen-button, button.fullscreen-icon, [data-title-no-tooltip="Fullscreen"], ' +
            '[aria-label="Fullscreen"], [aria-label="Schermo intero"]'
        );
        if (!button || button.disabled || button.getAttribute('aria-hidden') === 'true') return false;
        try {
            root.__aabFsRequestAt = Date.now();
            button.click();
            const player = button.closest && button.closest('.html5-video-player');
            if (player) {
                // The real YouTube button changes its fullscreen state; keep its controls
                // user-active for the first frame just as a manual tap does.
                const reveal = function () {
                    player.classList.add('ytp-user-active');
                    player.classList.remove('ytp-autohide');
                    player.dispatchEvent(new root.MouseEvent('mousemove', {
                        bubbles: true,
                        clientX: root.innerWidth / 2,
                        clientY: root.innerHeight / 2
                    }));
                };
                reveal();
                [0, 100, 500, 1000, 2000, 3000].forEach(function (delay) {
                    root.setTimeout(reveal, delay);
                });
            }
            return true;
        } catch (_) {
            return false;
        }
    }

    function requestOn(target) {
        const request = target && (target.requestFullscreen || target.webkitRequestFullscreen);
        if (!request) return;
        root.__aabFsRequestAt = Date.now();
        try {
            const result = request.call(target);
            if (result && result.catch) result.catch(function () {});
        } catch (_) {}
    }

    function enter(video) {
        if (!video || root.document.fullscreenElement) return;
        const allowed = enabled();
        const activated = hasUserActivation();
        log('video started: allowed=' + allowed + ' activation=' + activated + ' userExit=' + !!root.__aabFullscreenUserExit +
            ' frame=' + (root === root.top ? 'top' : 'sub'));
        if (!allowed || !activated || root.__aabFullscreenUserExit) return;
        // play() and the playing event both land here for one start; YouTube's button toggles, so it is pressed once
        if (Date.now() - (root.__aabFsRequestAt || 0) < 2500) return;
        if (isYouTube()) {
            // YouTube's own button keeps its fullscreen state (and controls) right; retried while it is not ready yet
            const found = enterYouTubeFullscreen();
            log('youtube button ' + (found ? 'clicked' : 'not found'));
            if (found) return;
            [250, 700, 1500].forEach(function (delay) {
                root.setTimeout(function () {
                    if (root.document.fullscreenElement || root.__aabFullscreenUserExit ||
                        Date.now() - (root.__aabFsRequestAt || 0) < 2500) return;
                    if (enterYouTubeFullscreen()) log('youtube button clicked later');
                }, delay);
            });
            // No usable button: the player container, as for any other site
            root.setTimeout(function () {
                if (root.document.fullscreenElement || Date.now() - (root.__aabFsRequestAt || 0) < 2500) return;
                log('youtube fallback to player fullscreen');
                requestOn(targetFor(video));
            }, 1800);
            return;
        }
        root.__aabFsRequestAt = Date.now();
        const target = targetFor(video);
        const request = target && (target.requestFullscreen || target.webkitRequestFullscreen);
        if (!request) return;
        try {
            const result = request.call(target);
            if (result && result.catch) result.catch(function () {});
        } catch (_) {}
    }

    function installGestureMarker() {
        if (root.__aabAutoFullscreenInstalled) return;
        root.__aabAutoFullscreenInstalled = true;
        const mark = function () {
            root.__aabAutoFullscreenGesture = true;
            root.setTimeout(function () { root.__aabAutoFullscreenGesture = false; }, 350);
        };
        root.document.addEventListener('pointerdown', mark, true);
        root.document.addEventListener('touchstart', mark, true);
        root.document.addEventListener('mousedown', mark, true);
    }

    function installPlayHook() {
        if (!root.HTMLMediaElement || !root.HTMLMediaElement.prototype) return;
        const prototype = root.HTMLMediaElement.prototype;
        const original = prototype.play;
        if (typeof original !== 'function' || original.__aabAutoFullscreen) return;
        const wrapped = function () {
            const video = this instanceof root.HTMLVideoElement ? this : null;
            const activated = !!video && hasUserActivation();
            if (activated && !root.__aabFullscreenExitGesture) {
                root.__aabFullscreenUserExit = false;
            }
            const result = original.apply(this, arguments);
            if (activated && !root.__aabFullscreenExitGesture) enter(video);
            return result;
        };
        wrapped.__aabAutoFullscreen = true;
        try {
            prototype.play = wrapped;
        } catch (_) {}
    }

    // Sites such as YouTube start playback from their own code after a tap, sometimes without going through the
    // hooked play() while the tap is still recent; the playing event covers that path
    function installPlayingListener() {
        root.document.addEventListener('playing', function (event) {
            const video = event.target;
            if (!(video instanceof root.HTMLVideoElement) || !hasUserActivation()) return;
            // Playback resuming after the exit tap is not a new request for fullscreen
            if (Date.now() - (root.__aabFullscreenExitAt || 0) < 6000) return;
            if (!root.__aabFullscreenExitGesture) root.__aabFullscreenUserExit = false;
            enter(video);
        }, true);
    }

    installGestureMarker();
    installPlayHook();
    installPlayingListener();
})(window);
