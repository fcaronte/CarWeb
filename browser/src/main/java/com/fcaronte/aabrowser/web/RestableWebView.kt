// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.web

import android.content.Context
import android.util.Log
import android.webkit.WebView
import com.fcaronte.aabrowser.ui.PageResumeCheck
import com.fcaronte.aabrowser.utils.BackgroundRest

/**
 * La WebView di una scheda: per il sistema resta sempre visibile e mai in pausa (l'audio continua in background), finché
 * [BackgroundRest] non la mette a riposo perché non serve a nessuno.
 */
class RestableWebView(context: Context) : WebView(context) {
    private var resting = false

    init {
        BackgroundRest.add(this)
    }

    override fun onPause() {
        // Impedito il blocco forzato: va in pausa solo con rest()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        Log.d(PageResumeCheck.TAG, "Window visibility $visibility")
        super.onWindowVisibilityChanged(if (resting) GONE else VISIBLE)
        if (visibility == VISIBLE) {
            // Forza l'aggiornamento grafico al ritorno in primo piano
            invalidate()
        }
    }

    fun rest() {
        resting = true
        super.onWindowVisibilityChanged(GONE)
        super.onPause()
    }

    fun wake() {
        resting = false
        super.onResume()
        super.onWindowVisibilityChanged(VISIBLE)
        invalidate()
    }

    override fun destroy() {
        BackgroundRest.remove(this)
        super.destroy()
    }
}
