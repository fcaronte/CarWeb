// SPDX-License-Identifier: GPL-3.0-or-later
// Quello che manca alle WebView vecchie (stereo Android 8). Va caricato prima degli script della pagina.
(function () {
    'use strict';

    // Chrome 86
    [window.Element, window.DocumentFragment].forEach(function (type) {
        if (!type || type.prototype.replaceChildren) return;
        type.prototype.replaceChildren = function () {
            while (this.firstChild) this.removeChild(this.firstChild);
            this.append.apply(this, arguments);
        };
    });
})();
