// YouTube con ExoPlayer: la velocità passata al player quando il sito va a schermo intero.
// node --test browser/src/test/js/youtube-native.test.js
'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');

const storage = {};
let passed = null;
globalThis.window = globalThis;
globalThis.location = { href: 'https://m.youtube.com/watch?v=abcdefghijk', pathname: '/watch', host: 'm.youtube.com' };
globalThis.localStorage = { getItem: (key) => (key in storage ? storage[key] : null) };
globalThis.AndroidBridge = {
    youtubeNativeEnabled: () => true,
    playYoutubeNative: (id, position, rate) => { passed = rate; return true; },
};
globalThis.Element = class {
    requestFullscreen() { this.fallbackCount = (this.fallbackCount || 0) + 1; }
    contains() { return false; }
};
const video = Object.assign(new Element(), { currentTime: 0, playbackRate: 1, currentSrc: 'blob:1', dataset: {}, pause() {} });
globalThis.document = { querySelector: () => video, getElementById: () => null };
require('../../main/assets/scripts/youtube-native.js');

const fullscreenRate = () => {
    video.requestFullscreen();
    return passed;
};

test('the saved speed before the page applies it, then the video\'s own', () => {
    storage['yt-custom-speed'] = '1.5';
    assert.equal(fullscreenRate(), 1.5);

    // Applicata (o cambiata dall'utente): vale quella del video, anche 1x
    video.dataset.aabSpeedKey = '/watch|abcdefghijk|blob:1';
    assert.equal(fullscreenRate(), 1);

    // Durante la pubblicità il video va a 16x
    globalThis.aabIsAdPlaying = true;
    video.playbackRate = 16;
    assert.equal(fullscreenRate(), 1.5);
});

test('switches from web fullscreen only after it has closed', async () => {
    globalThis.aabIsAdPlaying = false;
    video.playbackRate = 1.5;
    video.currentTime = 42;
    const fullscreen = new Element();
    fullscreen.contains = (element) => element === video;
    let finishExit;
    let calls = 0;
    let paused = false;
    video.pause = () => { paused = true; };
    document.fullscreenElement = fullscreen;
    document.exitFullscreen = () => new Promise((resolve) => { finishExit = resolve; });
    AndroidBridge.playYoutubeNative = (id, position, rate) => {
        calls++;
        assert.equal(document.fullscreenElement, null);
        assert.equal(id, 'abcdefghijk');
        assert.equal(position, 42);
        assert.equal(rate, 1.5);
        return true;
    };

    assert.equal(__aabYtNativeOpen(video), true);
    assert.equal(__aabYtNativeOpen(video), false);
    assert.equal(calls, 0);
    assert.equal(paused, false);
    document.fullscreenElement = null;
    finishExit();
    await Promise.resolve();
    assert.equal(calls, 1);
    assert.equal(paused, true);

    const timer = globalThis.setTimeout;
    let clearExitGesture;
    let exitGestureDuringPlay;
    try {
        globalThis.setTimeout = (fn) => { clearExitGesture = fn; };
        video.play = () => { exitGestureDuringPlay = globalThis.__aabFullscreenExitGesture; return Promise.resolve(); };
        __aabYtNativeEnded('error', 42);
        assert.equal(exitGestureDuringPlay, true);
        assert.equal(fullscreen.fallbackCount, 1);
        clearExitGesture();
        assert.equal(globalThis.__aabFullscreenExitGesture, false);
    } finally {
        globalThis.setTimeout = timer;
    }
});

test('keeps the web player if disabled or the fullscreen exit fails', async () => {
    const fullscreen = new Element();
    fullscreen.contains = (element) => element === video;
    document.fullscreenElement = fullscreen;
    let exits = 0;
    let calls = 0;
    document.exitFullscreen = () => { exits++; return Promise.reject(new Error('exit failed')); };
    AndroidBridge.playYoutubeNative = () => { calls++; return true; };
    AndroidBridge.youtubeNativeEnabled = () => false;
    assert.equal(__aabYtNativeAvailable(), false);
    assert.equal(__aabYtNativeOpen(video), false);
    assert.equal(exits, 0);
    AndroidBridge.youtubeNativeEnabled = () => true;
    assert.equal(__aabYtNativeOpen(video), true);
    await Promise.resolve();
    assert.equal(calls, 0);
    assert.equal(document.fullscreenElement, fullscreen);
});
