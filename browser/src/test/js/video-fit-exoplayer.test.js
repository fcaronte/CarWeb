'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');

test('fullscreen toolbar offers ExoPlayer only when available', () => {
    class Element {
        constructor(tag) {
            this.tagName = tag.toUpperCase();
            this.style = {};
            this.children = [];
            this.handlers = {};
            this.className = '';
        }
        append(...children) { children.forEach((child) => this.appendChild(child)); }
        appendChild(child) { this.children.push(child); child.parentNode = this; }
        addEventListener(type, fn) { this.handlers[type] = fn; }
        setAttribute() {}
        removeAttribute() {}
        getBoundingClientRect() { return { left: 0, top: 0, right: 800, bottom: 450, width: 800, height: 450 }; }
        attachShadow() { this.shadow = new Element('shadow'); return this.shadow; }
        querySelectorAll(selector) { return selector === 'video' ? [video] : []; }
    }
    const video = new Element('video');
    const fullscreen = new Element('div');
    const handlers = {};
    let toolbar;
    const document = {
        fullscreenElement: fullscreen,
        documentElement: new Element('html'),
        body: new Element('body'),
        addEventListener(type, fn) { handlers[type] = fn; },
        createElement(tag) {
            const element = new Element(tag);
            if (tag === 'div' && !toolbar) toolbar = element;
            return element;
        },
    };
    let enabled = false;
    let opened = null;
    const window = {
        document, location: { hostname: 'm.youtube.com' },
        addEventListener() {},
        __aabYtNativeAvailable: () => enabled,
        __aabYtNativeOpen: (target) => { opened = target; return true; },
    };
    window.top = window;
    const source = fs.readFileSync(path.join(__dirname, '../../main/assets/scripts/video-fit.js'), 'utf8')
        .replace('/*AAB_LABELS*/null', '{}');
    vm.runInNewContext(source, {
        window, document, location: window.location, console,
        CSSStyleSheet: class { replaceSync() {} },
        localStorage: { getItem: () => null },
        innerWidth: 800, innerHeight: 450,
        setTimeout() {}, clearTimeout() {},
    });
    handlers.fullscreenchange();
    const row = toolbar.shadow.children[0];
    const exo = row.children.find((child) => child.textContent === 'ExoPlayer');
    assert.equal(exo.hidden, true);
    enabled = true;
    handlers.fullscreenchange();
    assert.equal(exo.hidden, false);
    exo.handlers.click({ stopPropagation() {}, preventDefault() {} });
    assert.equal(opened, video);
    assert.equal(exo.hidden, true);
});
