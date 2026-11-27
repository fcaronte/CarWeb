// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.pages

import android.webkit.WebView

/**
 * La scala dell'interfaccia (Impostazioni) per le pagine dell'app, che sono WebView: la densità di Compose non le tocca. Si
 * cambia la larghezza del «viewport» della pagina: più stretta = tutto più grande (e viceversa), a qualunque percentuale.
 * setInitialScale sopra il 100% non andava: la pagina, più larga dello schermo, veniva rimpicciolita per starci.
 * La larghezza di partenza si misura una volta (viewport = larghezza del dispositivo) e si tiene in __aabW0.
 */
object UiScale {
    private const val TAG_KEY = 0x7f0a_ccee // chiave del tag della WebView: l'ultima scala applicata

    fun script(scale: Float): String =
        """
        (function(s){
          var m=document.querySelector('meta[name=viewport]');
          if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}
          if(!window.__aabW0){m.content='width=device-width,initial-scale=1';window.__aabW0=document.documentElement.clientWidth||window.innerWidth;}
          m.content=(Math.abs(s-1)<0.01)?'width=device-width,initial-scale=1':'width='+Math.round(window.__aabW0/s);
        })($scale);
        """.trimIndent()

    /** Applica [scale] alla pagina aperta di [view] (di nuovo, o con [force], anche se non è cambiata). */
    fun apply(view: WebView, scale: Float, force: Boolean = false) {
        val key = "${view.url}|$scale"
        if (!force && view.getTag(TAG_KEY) == key) return
        view.setTag(TAG_KEY, key)
        view.evaluateJavascript(script(scale), null)
    }
}
