// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.settings

import org.junit.Assert.assertEquals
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
}
