package com.fcaronte.aabrowser.car

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageLayoutScriptTest {
    @Test
    fun thePageGetsWhatTheButtonCovers() {
        val script = pageLayoutScript(buttonOnLeft = true, sidebarVisible = false, coverPx = 59)
        assertTrue(script.contains("toggle('button-on-left',true)"))
        assertTrue(script.contains("toggle('sidebar-visible',false)"))
        assertTrue(script.contains("toggle('host-start',true)"))
        assertTrue(script.contains("window.__aabCover=59;"))
        assertFalse(script.contains("$"))
    }

    @Test
    fun theOldAndroidAutoLayoutIsToldFromItsFrame() {
        // Cornice a destra e in basso, in dp: vecchio (anche con un pannello a destra) e nuovo, a vari DPI
        for ((right, bottom) in listOf(19.6f to 16f, 691f to 16f, 844f to 20f, 16.5f to 11.6f)) assertTrue(isOldLayoutFrame(right, bottom))
        for ((right, bottom) in listOf(8.7f to 8.7f, 8f to 8f, 867f to 8.7f, 7.9f to 7.9f, 462f to 470f)) assertFalse(isOldLayoutFrame(right, bottom))
    }

    @Test
    fun theButtonColumnOfTheOldLayout() {
        for ((width, top) in listOf(101f to 16f, 108f to 16f, 120f to 20f)) assertTrue(isLoneButtonColumn(width, top))
        // Il tasto in alto, nella sua fascia
        assertFalse(isLoneButtonColumn(16f, 88f))
    }

    @Test
    fun nothingCoveredNothingShifted() {
        assertTrue(pageLayoutScript(false, true, 0).contains("toggle('host-start',false)"))
    }
}
