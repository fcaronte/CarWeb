package com.fcaronte.aabrowser

import com.fcaronte.aabrowser.input.KeyGlide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyGlideTest {
    @Test
    fun speedGrowsAndThenStops() {
        val start = KeyGlide.speed(KeyGlide.DELAY_MS)
        val middle = KeyGlide.speed(1000)
        val top = KeyGlide.speed(2000)
        assertTrue(start < middle && middle < top)
        assertEquals(top, KeyGlide.speed(5000), 0.0001f)
    }

    @Test
    fun aStepIsSmallAlsoAtFullSpeed() {
        // Mai più di un cinquantesimo di schermo per volta: il puntatore non salta
        assertTrue(KeyGlide.step(KeyGlide.MAX_MS) < 0.02f)
    }
}
