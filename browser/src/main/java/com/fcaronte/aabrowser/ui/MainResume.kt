// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.ui

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf

/**
 * Chiede alla Main già aperta di fare la ripresa automatica (la prima apertura la fa `runMainStartup`): alla riconnessione con
 * Android Auto il servizio multimediale riporta avanti la Main del telefono, che altrimenti avrebbe solo mostrato la sua schermata
 * senza rifare la ripresa.
 */
object MainResume {
    val tick = mutableIntStateOf(0)

    /**
     * La Main del telefono è stata aperta solo per la ripresa (poi va dietro): carica la sola scheda da riprendere. Torna
     * falso quando l'utente la porta davanti, e allora si caricano anche le altre (MainActivity).
     */
    val phoneForResumeOnly = mutableStateOf(false)

    fun request() {
        tick.intValue++
    }

    @Volatile
    private var behindRequestedAt = 0L

    /** Il servizio fa aprire la Main alla shell (senza extra nell'intent): la Main sa che è per la ripresa da questo segno. */
    fun markBehindRequested() {
        behindRequestedAt = android.os.SystemClock.elapsedRealtime()
    }

    /** Vero (una volta) se la Main si apre entro 20 s da [markBehindRequested]. */
    fun consumeBehind(): Boolean {
        val at = behindRequestedAt
        behindRequestedAt = 0L
        return at != 0L && android.os.SystemClock.elapsedRealtime() - at < 20_000L
    }
}
