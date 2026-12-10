// Suoni dei messaggi muti, vocali e video no.
// node --test browser/src/test/js/chat-sounds.test.js
'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
require('../../main/assets/scripts/chat-sounds.js');

function page() {
    let time = 100000;
    const listeners = {};
    function Media() { this.muted = false; this.duration = NaN; this.srcObject = null; this.ended = []; }
    Media.prototype.play = function() { return 'played'; };
    Media.prototype.addEventListener = function(name, fn) { this.ended.push(fn); };
    function Source(duration) { this.buffer = { duration: duration }; this.connected = true; }
    Source.prototype.start = function() {};
    Source.prototype.disconnect = function() { this.connected = false; };
    Source.prototype.addEventListener = function() {};
    const win = {
        Date: { now: () => time },
        HTMLMediaElement: Media,
        AudioBufferSourceNode: Source,
        addEventListener: (name, fn) => { listeners[name] = fn; },
    };
    globalThis.AABChatSounds.install(win);
    return {
        Media, Source,
        wait: (ms) => { time += ms; },
        tap: () => listeners.pointerdown({ isTrusted: true }),
        scriptTap: () => listeners.pointerdown({ isTrusted: false }),
    };
}

test('a sound that starts by itself is muted', () => {
    const p = page();
    const sound = new p.Media();
    assert.equal(sound.play(), 'played');
    assert.equal(sound.muted, true);
    p.scriptTap();
    const other = new p.Media();
    other.play();
    assert.equal(other.muted, true);
});

test('a tap lets it play, also on an element muted before', () => {
    const p = page();
    const audio = new p.Media();
    audio.play();
    p.tap();
    audio.play();
    assert.equal(audio.muted, false);
});

test('long audio, calls and the next voice message play without a tap', () => {
    const p = page();
    const long = new p.Media();
    long.duration = 30;
    long.play();
    assert.equal(long.muted, false);
    const call = new p.Media();
    call.srcObject = {};
    call.play();
    assert.equal(call.muted, false);
    p.wait(60000);
    long.ended.forEach((fn) => fn());
    p.wait(500);
    const next = new p.Media();
    next.play();
    assert.equal(next.muted, false);
});

test('web audio: short buffers without a tap are disconnected', () => {
    const p = page();
    const ding = new p.Source(1);
    ding.start();
    assert.equal(ding.connected, false);
    p.tap();
    const asked = new p.Source(1);
    asked.start();
    assert.equal(asked.connected, true);
});
