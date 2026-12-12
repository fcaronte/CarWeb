// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.pages

import android.webkit.WebView

/**
 * La scala dell'interfaccia (Impostazioni) per le pagine dell'app, che sono WebView: la densità di Compose non le tocca. Si
 * cambia la larghezza del «viewport» della pagina: più stretta = tutto più grande (e viceversa), a qualunque percentuale.
 * setInitialScale sopra il 100% non andava: la pagina, più larga dello schermo, veniva rimpicciolita per starci.
 * La larghezza di partenza è quella del WebView adesso (si riapplica quando ruota lo schermo).
 */
object UiScale {
    private const val TAG_KEY = 0x7f0a_ccee // chiave del tag della WebView: l'ultima scala applicata

    /** [w0] = larghezza del WebView in px CSS di ora: cambia con la rotazione, quindi non si misura una volta sola. */
    fun script(scale: Float, w0: Int): String =
        """
        (function(s,w){
          var m=document.querySelector('meta[name=viewport]');
          if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}
          m.content=(Math.abs(s-1)<0.01)?'width=device-width,initial-scale=1':'width='+Math.round(w/s);
        })($scale,$w0);
        """.trimIndent()

    /** Applica [scale] alla pagina aperta di [view] (di nuovo, o con [force], anche se non è cambiata). */
    fun apply(view: WebView, scale: Float, force: Boolean = false) {
        val w0 = (view.width / view.resources.displayMetrics.density).toInt()
        if (w0 <= 0) return
        val key = "${view.url}|$scale|$w0"
        if (!force && view.getTag(TAG_KEY) == key) return
        view.setTag(TAG_KEY, key)
        view.evaluateJavascript(script(scale, w0), null)
    }
}
