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
    /**
     * Dove parte la colonna di tasti: centrata; se il tasto dell'host sta a sinistra ([offset] > 0) non più in alto di
     * [offset] + [edge] e non più in basso di [bottomOffset] + [edge] dal fondo, così non gli finisce sotto, ma senza abbassarla oltre il bisogno; senza uscire dal fondo (margine [edge]).
     */
    fun firstTop(availableHeight: Int, edge: Int, used: Int, offset: Int, bottomOffset: Int = 0): Int {
        val lowest = if (offset > 0) offset + edge else 0
        // In basso lo stesso: il tasto dell'host può stare in basso a sinistra, i tasti più bassi si alzano quanto basta
        val highest = availableHeight - edge - used - bottomOffset
        val top = maxOf((availableHeight - used) / 2, lowest)
        return maxOf(minOf(top, highest), lowest).coerceAtLeast(0)
    }

    fun inBar(count: Int, capacity: Int): Int = if (count <= capacity) count else (capacity - 1).coerceAtLeast(1)
}
