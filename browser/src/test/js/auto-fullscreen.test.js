'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');

test('resuming after fullscreen exit does not reopen fullscreen', () => {
    let requests = 0;
    class Media { play() { return Promise.resolve(); } }
    class Video extends Media {}
    const video = new Video();
    video.closest = () => null;
    video.parentElement = { requestFullscreen: () => { requests++; return Promise.resolve(); } };
    const document = { addEventListener() {}, documentElement: {}, body: {} };
    const window = {
        location: { hostname: 'example.com' }, document,
        navigator: { userActivation: { isActive: true } },
        AndroidBridge: { autoFullscreenAllowed: () => true },
        HTMLMediaElement: Media, HTMLVideoElement: Video,
        __aabFullscreenExitGesture: true,
        setTimeout() {}, console,
    };
    window.top = window;
    const script = fs.readFileSync(path.join(__dirname, '../../main/assets/scripts/auto-fullscreen.js'), 'utf8');
    vm.runInNewContext(script, { window, Date });
    video.play();
    assert.equal(requests, 0);
    window.__aabFullscreenExitGesture = false;
    video.play();
    assert.equal(requests, 1);
});
