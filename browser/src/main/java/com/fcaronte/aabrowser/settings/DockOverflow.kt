// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.settings

/**
 * Quando i tasti della sidebar non ci stanno in altezza: restano della loro misura, l'ultimo posto va al tasto ⋯ e gli
 * altri escono in una seconda colonna (utente, 08/12/2026). Uguale per Main e Wide, senza Android, con test.
 */
object DockOverflow {
    /** Quanti tasti alti [item] stanno in [height] con almeno [gap] tra uno e l'altro; mai meno di due (un tasto e ⋯). */
    fun capacity(height: Float, item: Float, gap: Float): Int =
        if (item <= 0f) 2 else ((height + gap) / (item + gap)).toInt().coerceAtLeast(2)

    /** Quanti dei [count] tasti restano nella sidebar: tutti, oppure tutti i posti meno quello del ⋯. */
    fun inBar(count: Int, capacity: Int): Int = if (count <= capacity) count else (capacity - 1).coerceAtLeast(1)
}
