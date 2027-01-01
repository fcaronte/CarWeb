package com.fcaronte.aabrowser.web


/** Remembering and restoring a fullscreen video after the app went to the background. */
object FullscreenScripts {

    /**
     * Ultimo elemento a schermo intero della pagina (il player di YouTube, un video, ...). Andando in background la
     * Main esce dallo schermo intero, perché lì la riproduzione si fermava; al ritorno ci rientra con
     * [getRestoreFullscreenScript].
     */
    fun getFullscreenMemoryScript(): String = """
    (function() {
        if (window.__aabFullscreenMemory) return;
        window.__aabFullscreenMemory = true;
        const remember = function() {
            const el = document.fullscreenElement || document.webkitFullscreenElement;
            if (el) window.__aabFullscreenTarget = el;
        };
        document.addEventListener('fullscreenchange', remember, true);
        document.addEventListener('webkitfullscreenchange', remember, true);
    })();
    """.trimIndent()

    /**
     * Di nuovo a schermo intero al ritorno dal background. Il browser lo concede solo dentro un tocco dell'utente
     * (chiamato da qui fallisce in silenzio): lo script mette sopra la pagina uno strato trasparente che, al tocco
     * successivo (lo manda la Main, FullscreenRestore), rientra a schermo intero sull'elemento di prima e sparisce,
     * senza che il tocco arrivi alla pagina. Risponde "armed" (strato pronto), "already" o "no-target". Se lo schermo
     * intero non arriva lo strato lo toglie la Main ([getCancelFullscreenRestoreScript]); dopo 10 s sparisce comunque.
     */
    fun getRestoreFullscreenScript(): String = """
    (function() {
        const old = document.getElementById('__aab_fullscreen_restore');
        if (old) old.remove();
        if (window.__aabFullscreenUserExit) return 'user-exit';
        if (document.fullscreenElement || document.webkitFullscreenElement) return 'already';
        let target = window.__aabFullscreenTarget;
        if (!target || !target.isConnected) target = document.querySelector('video');
        if (!target) return 'no-target';
        const layer = document.createElement('div');
        layer.id = '__aab_fullscreen_restore';
        layer.style.cssText = 'position:fixed;left:0;top:0;width:100vw;height:100vh;z-index:2147483647;' +
            'background:transparent;touch-action:manipulation';
        // Ascoltatori passivi: lo strato non blocca lo scorrimento in attesa della pagina
        const swallow = function(e) { e.stopPropagation(); };
        ['touchstart', 'touchend', 'pointerdown', 'pointerup', 'mousedown', 'mouseup'].forEach(function(type) {
            layer.addEventListener(type, swallow, { capture: true, passive: true });
        });
        // Il click nasce dal tocco completo (gesto "tap"): lì il browser concede lo schermo intero. Il tocco non è
        // annullato, altrimenti il click non nascerebbe; il click si ferma sullo strato e non arriva alla pagina
        layer.addEventListener('click', function(e) {
            e.preventDefault();
            e.stopPropagation();
            layer.remove();
            const youtubeButton = document.querySelector(
                '.ytp-fullscreen-button, [data-title-no-tooltip="Fullscreen"], ' +
                '[aria-label="Fullscreen"], [aria-label="Schermo intero"]'
            );
            if (youtubeButton && /(^|\.)youtube\.com$/.test(location.hostname)) {
                try {
                    youtubeButton.click();
                    return;
                } catch (_) {}
            }
            const request = target.requestFullscreen || target.webkitRequestFullscreen;
            if (!request) return;
            try {
                const result = request.call(target);
                if (result && result.catch) result.catch(function() {});
            } catch (_) {}
        }, { capture: true, passive: false });
        (document.body || document.documentElement).appendChild(layer);
        setTimeout(function() { layer.remove(); }, 10000);
        return 'armed';
    })();
    """.trimIndent()

    /** true se lo strato di [getRestoreFullscreenScript] è ancora sulla pagina (il tocco dell'app deve finire lì). */
    fun getFullscreenRestoreArmedScript(): String = "!!document.getElementById('__aab_fullscreen_restore')"

    /** Toglie lo strato di [getRestoreFullscreenScript]: lo schermo intero non è arrivato. */
    fun getCancelFullscreenRestoreScript(): String =
        "(function() { const layer = document.getElementById('__aab_fullscreen_restore'); if (layer) layer.remove(); })();"
}
