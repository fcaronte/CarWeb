// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.ui

import androidx.compose.runtime.mutableIntStateOf

/**
 * Tasto rapido «Impostazioni» (pressione prolungata sull'icona dell'app): la Main apre le Impostazioni appena
 * pronta. [tick] si legge in Compose (`by`) così una pressione con l'app già aperta (onNewIntent, nessuna nuova
 * composizione) riapre comunque la schermata.
 */
object MainSettingsShortcut {
    val tick = mutableIntStateOf(0)
    @Volatile
    private var requested = false
    fun request() {
        requested = true
        tick.intValue++
    }
    fun consume(): Boolean {
        val r = requested
        requested = false
        return r
    }
}
