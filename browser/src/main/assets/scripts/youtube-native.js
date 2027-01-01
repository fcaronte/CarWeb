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

    function intercept(element, fallback, args) {
        const video = document.querySelector('video');
        const id = videoId();
        if (!bridge() || !video || !id || !(element === video || element.contains(video))) return fallback.apply(element, args);
        let taken = false;
        try {
            taken = !!root.AndroidBridge.playYoutubeNative(id, video.currentTime || 0, video.playbackRate || 1, audioTrack());
        } catch (_) {}
        if (!taken) return fallback.apply(element, args);
        pending = { element: element, fallback: fallback, args: args };
        video.pause();
        return Promise.resolve();
    }

    Element.prototype.requestFullscreen = function () {
        return intercept(this, original, arguments);
    };
    if (originalWebkit) {
        Element.prototype.webkitRequestFullscreen = function () {
            return intercept(this, originalWebkit, arguments);
        };
    }

    // The native player closed: [reason] is closed, ended or error, [seconds] where it stopped
    root.__aabYtNativeEnded = function (reason, seconds) {
        const video = document.querySelector('video');
        const request = pending;
        pending = null;
        if (!video) return;
        if (reason === 'error') {
            // Not possible here: the site's own fullscreen, as if nothing happened
            video.play().catch(function () {});
            if (request) {
                try { request.fallback.apply(request.element, request.args); } catch (_) {}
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
