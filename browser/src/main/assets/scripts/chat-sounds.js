// SPDX-License-Identifier: GPL-3.0-or-later
// WhatsApp Web e Telegram Web suonano da soli a ogni messaggio, come un video: si sente anche col telefono in vibrazione
// e dalle casse dell'auto, e sembra un difetto di CarWeb. Qui quei suoni restano muti: sono quelli corti che partono
// senza che nessuno abbia toccato la pagina. I vocali e i video (partiti con un tocco, o lunghi, o il vocale dopo quello
// appena finito) e le chiamate si sentono.
(function() {
    'use strict';

    const TAP_MS = 5000;
    const NEXT_MS = 3000;
    const MAX_SOUND_S = 6;

    // isStream: audio dal vivo (chiamata); duration: secondi, NaN se non si sa ancora
    function shouldMute(play, now, lastTap, lastEnd) {
        if (play.isStream) return false;
        if (now - lastTap <= TAP_MS) return false;
        if (now - lastEnd <= NEXT_MS) return false;
        if (isFinite(play.duration) && play.duration > MAX_SOUND_S) return false;
        return true;
    }

    function install(win) {
        if (win.__aabChatSounds) return;
        win.__aabChatSounds = true;
        let lastTap = -Infinity;
        let lastEnd = -Infinity;
        const now = () => win.Date.now();

        ['pointerdown', 'pointerup', 'keydown'].forEach(function(name) {
            win.addEventListener(name, function(event) {
                if (event.isTrusted) lastTap = now();
            }, true);
        });

        const media = win.HTMLMediaElement && win.HTMLMediaElement.prototype;
        if (media) {
            const play = media.play;
            media.play = function() {
                const element = this;
                if (shouldMute({ isStream: !!element.srcObject, duration: element.duration }, now(), lastTap, lastEnd)) {
                    if (!element.muted) {
                        element.__aabMuted = true;
                        element.muted = true;
                    }
                } else {
                    if (element.__aabMuted) {
                        element.__aabMuted = false;
                        element.muted = false;
                    }
                    if (!element.__aabWatched) {
                        element.__aabWatched = true;
                        element.addEventListener('ended', function() {
                            if (!element.muted) lastEnd = now();
                        });
                    }
                }
                return play.apply(element, arguments);
            };
        }

        const source = win.AudioBufferSourceNode && win.AudioBufferSourceNode.prototype;
        if (source) {
            const start = source.start;
            source.start = function() {
                const duration = this.buffer ? this.buffer.duration : NaN;
                if (shouldMute({ isStream: false, duration: duration }, now(), lastTap, lastEnd)) {
                    // Parte lo stesso (la pagina aspetta la fine), ma non è collegato a niente
                    try { this.disconnect(); } catch (e) {}
                } else {
                    this.addEventListener('ended', function() { lastEnd = now(); });
                }
                return start.apply(this, arguments);
            };
        }
    }

    (typeof window !== 'undefined' ? window : globalThis).AABChatSounds = { shouldMute: shouldMute, install: install };
    if (typeof window !== 'undefined') install(window);
})();
