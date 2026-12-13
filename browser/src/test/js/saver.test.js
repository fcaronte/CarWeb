'use strict';
const test = require('node:test');
const assert = require('node:assert');
const { objectFit, order } = require('../../main/assets/player/saver.js');

test('automatic fit shows a portrait photo whole on a wide screen and fills it with a wide one', () => {
    assert.strictEqual(objectFit('auto', 1080, 1920, 1280, 720), 'contain');
    assert.strictEqual(objectFit('auto', 4000, 3000, 1280, 720), 'cover');
});

test('a chosen fit is used whatever the shape', () => {
    for (const mode of ['contain', 'cover', 'fill']) assert.strictEqual(objectFit(mode, 1080, 1920, 1280, 720), mode);
});

test('the order keeps every file once and never repeats the last one first', () => {
    assert.deepStrictEqual(order(4, false, 2, Math.random), [0, 1, 2, 3]);
    for (let i = 0; i < 200; i++) {
        const list = order(5, true, 3, Math.random);
        assert.deepStrictEqual([...list].sort(), [0, 1, 2, 3, 4]);
        assert.notStrictEqual(list[0], 3);
    }
});
