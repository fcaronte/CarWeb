// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.web

import android.util.Log
import android.webkit.WebView

/**
 * Fa ripartire Spotify alla riconnessione (ripresa automatica). Prima prova: il click da script sul tasto play della barra, che
 * funziona anche con la schermata dietro (ripresa in sottofondo, si vede solo il player di Android Auto). Seconda prova, se la pagina
 * è ancora in pausa: un tocco vero ([SpotifyTap]). Mai due azioni sulla pagina che già suona: lo script guarda l'icona prima.
 */
object SpotifyResumer {
    fun start(view: WebView, label: String, onSynthetic: (Boolean) -> Unit) {
        view.settings.mediaPlaybackRequiresUserGesture = false
        SpotifyTap.watch(view, onSynthetic)
        view.postDelayed({
            view.evaluateJavascript(SpotifyScripts.RESUME_CLICK_SCRIPT) { result ->
                Log.i("SpotifyResume", "$label, click after 4 s: $result")
            }
        }, 4000)
        view.postDelayed({
            view.evaluateJavascript(SpotifyScripts.RESUME_TAP_SCRIPT) { result ->
                Log.i("SpotifyResume", "$label, check after 9 s: $result")
                // La barra può comparire tardi: ultima prova a 15 s solo se non c'era niente da toccare
                if (result?.contains("no bar") == true || result?.contains("nothing to tap") == true) {
                    view.postDelayed({
                        view.evaluateJavascript(SpotifyScripts.RESUME_CLICK_SCRIPT) { late ->
                            Log.i("SpotifyResume", "$label, late click after 15 s: $late")
                        }
                    }, 6000)
                }
            }
        }, 9000)
    }
}
