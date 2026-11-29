// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.voice

import com.fcaronte.aabrowser.direct.DirectState

/**
 * La ripresa automatica (opzione «Riproduzione automatica media») parte una volta sola per ogni collegamento all'auto, e da una
 * sola schermata: la Main del telefono rimandata dietro, la Main sull'auto o la Wide. Senza, la stessa scheda era riaperta due volte
 * (telefono e auto) e le due pagine di Spotify, con lo stesso account, si mettevano in pausa a vicenda (visto nel log del 28/11/2026).
 * Si riarma a ogni nuovo collegamento (servizio multimediale, sessione diretta).
 */
object ResumeGate {
    @Volatile
    private var claimed = false

    /** Un nuovo collegamento all'auto: la ripresa può ripartire. */
    fun reset() {
        claimed = false
    }

    /** Vero per la prima schermata che la chiede dopo un [reset]; falso per le altre. */
    @Synchronized
    fun claim(): Boolean {
        if (claimed) return false
        claimed = true
        return true
    }

    /**
     * Questa schermata può riprendere? Sul telefono no mentre c'è una sessione diretta (a riprendere è lo schermo dell'auto);
     * [inCar] = la schermata è quella dell'auto.
     */
    fun mayResume(inCar: Boolean): Boolean = inCar || !DirectState.active.value
}
