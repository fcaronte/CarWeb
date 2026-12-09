// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.utils

import android.os.SystemClock

/**
 * I tempi dell'avvio in auto, nel registro che CarWeb conserva (`DiagnosticLog`): ogni riga `Startup` dice quanti millisecondi
 * dopo il collegamento dell'auto è successo qualcosa (la Main si apre, la ripresa parte, una pagina finisce di caricarsi). Serve a
 * capire dove va il tempo su un telefono lento (schermo nero, ripresa che non parte) senza il logcat, che arriva già ruotato.
 * Mai indirizzi né nomi: solo cosa è successo e quando.
 */
object StartupClock {
    private const val WINDOW_MS = 3 * 60_000L
    private const val PAGES_LOGGED = 4

    @Volatile
    private var connectedAt = 0L
    private var pages = 0

    fun carConnected() {
        connectedAt = SystemClock.elapsedRealtime()
        pages = 0
        DiagnosticLog.i(TAG, "car connected")
    }

    /** Una riga, se il collegamento è recente (poi sarebbe solo rumore). */
    fun note(text: String) {
        val since = SystemClock.elapsedRealtime() - connectedAt
        if (connectedAt == 0L || since > WINDOW_MS) return
        DiagnosticLog.i(TAG, "+${since} ms: $text")
    }

    /** Le prime pagine finite di caricare dopo il collegamento. */
    @Synchronized
    fun pageFinished() {
        if (pages >= PAGES_LOGGED) return
        val since = SystemClock.elapsedRealtime() - connectedAt
        if (connectedAt == 0L || since > WINDOW_MS) return
        pages++
        DiagnosticLog.i(TAG, "+${since} ms: page ${pages} finished loading")
    }

    private const val TAG = "Startup"
}
