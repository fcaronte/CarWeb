package com.fcaronte.aabrowser.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavCardTest {
    @Test
    fun distancesInMeters() {
        assertEquals(300, NavCard.parseMeters("300 m"))
        assertEquals(4000, NavCard.parseMeters("4 km"))
        assertEquals(300, NavCard.parseMeters("0,3 km"))
        assertEquals(804, NavCard.parseMeters("0.5 mi"))
        assertEquals(152, NavCard.parseMeters("500 ft"))
        assertEquals(30, NavCard.parseMeters("30\u00A0m"))
        assertNull(NavCard.parseMeters("Waze"))
        assertNull(NavCard.parseMeters(""))
    }

    @Test
    fun whenItShows() {
        // Di serie: vicino alla svolta, sulla Wide e in modalità diretta, non sulla Main con Android Auto
        assertTrue(NavCard.shouldShow("near", "default", NavCard.WIDE, 300))
        assertTrue(NavCard.shouldShow("near", "default", NavCard.DIRECT, 300))
        assertFalse(NavCard.shouldShow("near", "default", NavCard.MAIN, 300))
        assertFalse(NavCard.shouldShow("near", "default", NavCard.WIDE, 4000))
        // Ovunque e solo Wide
        assertTrue(NavCard.shouldShow("near", "everywhere", NavCard.MAIN, 300))
        assertTrue(NavCard.shouldShow("near", "wide", NavCard.WIDE, 300))
        assertFalse(NavCard.shouldShow("near", "wide", NavCard.DIRECT, 300))
        // Distanza illeggibile: meglio mostrarla che perdere la svolta
        assertTrue(NavCard.shouldShow("near", "default", NavCard.WIDE, null))
        assertTrue(NavCard.shouldShow("near", "default", NavCard.WIDE, 500))
        assertFalse(NavCard.shouldShow("near", "default", NavCard.WIDE, 501))
        assertTrue(NavCard.shouldShow("always", "default", NavCard.WIDE, 9000))
        assertFalse(NavCard.shouldShow("off", "everywhere", NavCard.WIDE, 10))
        // Il vecchio valore «auto» vale «vicino alla svolta»
        assertTrue(NavCard.shouldShow("auto", "default", NavCard.WIDE, 100))
    }
}
