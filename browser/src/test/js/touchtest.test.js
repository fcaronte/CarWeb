// Prova touch (assets/player/touchtest.js): scala della pagina, conversione px superficie <-> px CSS e scarto dai bersagli.
// node --test browser/src/test/js/touchtest.test.js
'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
require('../../main/assets/player/touchtest.js');

const T = globalThis.AABTouchTest;

test('la scala è la larghezza della WebView per px CSS, 1 se manca un dato', () => {
    assert.equal(T.cssScale(800, 1081), 800 / 1081);
    assert.equal(T.cssScale(0, 1081), 1);
    assert.equal(T.cssScale(800, 0), 1);
});

test('superficie -> CSS -> superficie torna al punto di partenza', () => {
    const scale = 0.74;
    const css = T.surfaceToCss(500, 120, scale, 0);
    assert.ok(Math.abs(T.cssToSurface(css, 120, scale) - 500) < 1e-9);
    // l'offset dello stage si toglie dopo la conversione
    assert.equal(T.surfaceToCss(120, 120, 0.74, 10), -10);
});

test('il bersaglio più vicino, entro la distanza massima', () => {
    const targets = [{ id: 'tl', x: 100, y: 100 }, { id: 'c', x: 500, y: 250 }];
    const hit = T.nearestTarget(targets, 506, 245, 220);
    assert.equal(hit.id, 'c');
    assert.equal(hit.dx, 6);
    assert.equal(hit.dy, -5);
    assert.equal(T.nearestTarget(targets, 900, 900, 220), null);
});

test('lo scarto si scrive con il segno', () => {
    assert.equal(T.fmtError({ dx: 3.2, dy: -4.6, dist: 5.6 }), '+3,-5 (5.6 px)');
    assert.equal(T.fmtError(undefined), '-');
});

test('tema chiaro o scuro dal colore di sfondo', () => {
    assert.equal(T.isLight(15, 17, 21), false);
    assert.equal(T.isLight(250, 250, 250), true);
});

test('i testi dei gesti', () => {
    assert.equal(T.gestureText({ kind: 'SWIPE', dir: 'LEFT', dist: 300.4, v: 3000.2, fingers: 1 }), 'swipe sinistra 300 px a 3000 px/s');
    assert.equal(T.gestureText({ kind: 'PINCH', scale: 2, fingers: 2 }), 'pizzico x2.00, 2 dita');
    assert.equal(T.gestureText({ kind: 'LONG_PRESS', ms: 700 }), 'pressione prolungata (700 ms)');
    assert.equal(T.hostText({ k: 'click', x: 10.4, y: 20.6 }), 'click a 10,21');
});
