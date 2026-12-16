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
    fun nothingCoveredNothingShifted() {
        assertTrue(pageLayoutScript(false, true, 0).contains("toggle('host-start',false)"))
    }
}
