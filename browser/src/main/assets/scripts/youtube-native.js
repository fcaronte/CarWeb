/*
 * YouTube (beta): the site's fullscreen is played by the app's ExoPlayer instead (AndroidBridge.playYoutubeNative), which allows
 * audio/video sync and keeps the audio going in the background. If the app cannot do it the normal fullscreen is used.
 */
(function (root) {
    'use strict';

    if (root.__aabYtNative) return;
    root.__aabYtNative = true;

    const original = Element.prototype.requestFullscreen;
    const originalWebkit = Element.prototype.webkitRequestFullscreen;
    let pending = null;
    let switching = false;

    function videoId() {
        const url = new URL(root.location.href);
        const fromPath = url.pathname.match(/^\/(?:shorts|live|embed)\/([\w-]{11})/);
        return url.searchParams.get('v') || (fromPath && fromPath[1]) || '';
    }

    function bridge() {
        return root.AndroidBridge && typeof root.AndroidBridge.playYoutubeNative === 'function' ? root.AndroidBridge : null;
    }

    // The audio track the site is playing (dubbed language), so the app can pick the same one
    function audioTrack() {
        try {
            const player = document.getElementById('movie_player');
            const track = player && typeof player.getAudioTrack === 'function' ? player.getAudioTrack() : null;
            if (!track) return '';
            const text = function (value) { return typeof value === 'string' ? value : ''; };
            const id = text(track.id) || text(track.audioTrackId);
            const name = text(track.displayName) || text(track.name) || text(track.label);
            const out = JSON.stringify({ id: id, name: name, keys: Object.keys(track).join(',') });
            console.log('AABrowser YoutubeNative: track ' + out);
            return out;
        } catch (_) {
            return '';
        }
    }

    function isMusic(player) {
        if (root.location.host === 'music.youtube.com') return true;
        const response = player && typeof player.getPlayerResponse === 'function' ? player.getPlayerResponse() : null;
        const micro = response && response.microformat && response.microformat.playerMicroformatRenderer;
        return !!micro && micro.category === 'Music';
    }

    // The speed script (AdBlockJavascript) sets the user's speed only once the video has played for a moment, and marks the video
    // when it did. Before that, and during ads (16x), the video's rate is not the user's: the saved one is. Without a saved
    // speed: the player's own value, then the one the site stores
    function playbackRate(video) {
        try {
            const url = new URL(root.location.href);
            const key = url.pathname + '|' + (url.searchParams.get('v') || '') + '|' + (video.currentSrc || '');
            if (!root.aabIsAdPlaying && video.dataset.aabSpeedKey === key) return video.playbackRate || 1;
            const player = document.getElementById('movie_player');
            if (isMusic(player)) return 1;
            const chosen = parseFloat(root.localStorage.getItem('yt-custom-speed'));
            if (chosen > 0 && isFinite(chosen)) return chosen;
            const current = player && typeof player.getPlaybackRate === 'function' ? Number(player.getPlaybackRate()) : 0;
            if (current && current !== 1) return current;
            const stored = JSON.parse(root.localStorage.getItem('yt-player-playback-rate') || 'null');
            const saved = Number(stored && stored.data);
            if (saved && isFinite(saved) && saved !== 1) return saved;
        } catch (_) {}
        return video.playbackRate || 1;
    }

    function intercept(element, fallback, args) {
        const video = document.querySelector('video');
        const id = videoId();
        if (!bridge() || !video || !id || !(element === video || element.contains(video))) return fallback.apply(element, args);
        let taken = false;
        try {
            taken = !!root.AndroidBridge.playYoutubeNative(id, video.currentTime || 0, playbackRate(video), audioTrack());
        } catch (_) {}
        if (!taken) return fallback.apply(element, args);
        pending = { element: element, fallback: fallback, args: args };
        video.pause();
        return Promise.resolve();
    }

    root.__aabYtNativeAvailable = function () {
        try {
            const api = bridge();
            return !!api && typeof api.youtubeNativeEnabled === 'function' && api.youtubeNativeEnabled() && !!videoId();
        } catch (_) {
            return false;
        }
    };

    // Switch from the web fullscreen only after it has left the Android custom view.
    root.__aabYtNativeOpen = function (video) {
        const element = document.fullscreenElement || document.webkitFullscreenElement;
        const exit = document.exitFullscreen || document.webkitExitFullscreen;
        const fallback = original || originalWebkit;
        const id = videoId();
        if (switching || !root.__aabYtNativeAvailable() || !element || !exit || !fallback ||
            !video || !(element === video || element.contains(video))) return false;
        switching = true;
        let exiting;
        try {
            exiting = exit.call(document);
        } catch (_) {
            switching = false;
            return false;
        }
        Promise.resolve(exiting).then(function () {
            switching = false;
            if (document.fullscreenElement || document.webkitFullscreenElement || videoId() !== id) return;
            let taken = false;
            try {
                taken = !!root.AndroidBridge.playYoutubeNative(id, video.currentTime || 0, playbackRate(video), audioTrack());
            } catch (_) {}
            if (!taken) {
                try {
                    const result = fallback.call(element);
                    if (result && result.catch) result.catch(function () {});
                } catch (_) {}
                return;
            }
            pending = { element: element, fallback: fallback, args: [] };
            video.pause();
        }, function () { switching = false; });
        return true;
    };

    Element.prototype.requestFullscreen = function () {
        return intercept(this, original, arguments);
    };
    if (originalWebkit) {
        Element.prototype.webkitRequestFullscreen = function () {
            return intercept(this, originalWebkit, arguments);
        };
    }

    // Previous / next from the native player: the site changes video and the app plays the new one the same way
    root.__aabYtNativeStep = function (by) {
        const player = document.getElementById('movie_player');
        const from = videoId();
        try {
            if (by > 0) {
                if (player && typeof player.nextVideo === 'function') player.nextVideo();
                else {
                    const button = document.querySelector('.ytp-next-button');
                    if (button) button.click();
                }
            } else if (player && typeof player.previousVideo === 'function') {
                player.previousVideo();
            }
        } catch (_) {}
        let tries = 0;
        const timer = root.setInterval(function () {
            const id = videoId();
            const video = document.querySelector('video');
            if (id && id !== from && video && pending) {
                root.clearInterval(timer);
                video.pause();
                root.setTimeout(function () { video.pause(); }, 600);
                let taken = false;
                try { taken = !!root.AndroidBridge.playYoutubeNative(id, 0, playbackRate(video), audioTrack()); } catch (_) {}
                if (!taken) video.play().catch(function () {});
            } else if (++tries > 40) {
                root.clearInterval(timer);
            }
        }, 250);
    };

    // The native player closed: [reason] is closed, ended or error, [seconds] where it stopped
    root.__aabYtNativeEnded = function (reason, seconds) {
        const video = document.querySelector('video');
        const request = pending;
        pending = null;
        if (!video) return;
        if (reason === 'error') {
            // Not possible here: the site's own fullscreen, as if nothing happened
            root.__aabFullscreenExitGesture = true;
            root.__aabFullscreenExitAt = Date.now();
            root.setTimeout(function () { root.__aabFullscreenExitGesture = false; }, 700);
            video.play().catch(function () {});
            if (request) {
                try {
                    const result = request.fallback.apply(request.element, request.args);
                    if (result && result.catch) result.catch(function () {});
                } catch (_) {}
            }
            return;
        }
        if (reason === 'ended' && isFinite(video.duration)) {
            video.currentTime = video.duration;
            return;
        }
        if (seconds > 0) video.currentTime = seconds;
        video.play().catch(function () {});
    };
})(window);
