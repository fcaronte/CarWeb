// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DockOverflowTest {
    @Test
    fun howManyButtonsFit() {
        assertEquals(5, DockOverflow.capacity(height = 220f, item = 40f, gap = 5f))
        assertEquals(4, DockOverflow.capacity(height = 219f, item = 40f, gap = 5f))
        // Schermo minuscolo: almeno un tasto e il ⋯
        assertEquals(2, DockOverflow.capacity(height = 10f, item = 40f, gap = 5f))
        assertEquals(2, DockOverflow.capacity(height = 100f, item = 0f, gap = 5f))
    }

    @Test
    fun theLastPlaceGoesToTheMoreButton() {
        assertEquals(5, DockOverflow.inBar(count = 5, capacity = 5))
        assertEquals(4, DockOverflow.inBar(count = 6, capacity = 5))
        assertEquals(1, DockOverflow.inBar(count = 6, capacity = 2))
    }

    @Test
    fun theColumnNeverStartsUnderTheHostButton() {
        val offset = 66
        // Schermo basso, colonna che lo riempie (la causa del tasto fisso sopra Home): parte sotto il tasto e resta dentro
        val used = 400 - 2 * 8 - offset
        val top = DockOverflow.firstTop(400, 8, used, offset)
        assertTrue(top >= offset + 8)
        assertTrue(top + used <= 400 - 8)
        // Con pochi tasti resta centrata, senza abbassarla oltre il bisogno (utente, 09/12/2026: stava troppo lontana)
        assertEquals((400 - 100) / 2, DockOverflow.firstTop(400, 8, 100, offset))
        assertEquals((400 - 100) / 2, DockOverflow.firstTop(400, 8, 100, 0))
        // Centrata ma troppo in alto per il tasto: si abbassa fin sotto di lui
        assertEquals(offset + 8, DockOverflow.firstTop(400, 8, 300, offset))
    }

    @Test
    fun theColumnRisesToStayClearOfAButtonAtTheBottom() {
        // 400 alti, margine 8, colonna di 300, tasto in basso da 60: la colonna finisce 60 + 8 sopra il fondo
        assertEquals(400 - 8 - 300 - 60, DockOverflow.firstTop(400, 8, 300, 0, 60))
        // Una colonna corta resta centrata
        assertEquals((400 - 100) / 2, DockOverflow.firstTop(400, 8, 100, 0, 60))
    }
}
