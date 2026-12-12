package com.fcaronte.aabrowser

import com.fcaronte.aabrowser.direct.HeadUnitScreen
import org.junit.Assert.assertEquals
import org.junit.Test

class HeadUnitScreenTest {
    @Test
    fun `a wide car screen loses height from the video`() {
        val screen = HeadUnitScreen.forView(1920, 720, "720", 160)
        assertEquals(1280 to 720, screen.videoWidth to screen.videoHeight)
        assertEquals(0, screen.marginWidth)
        assertEquals(240, screen.marginHeight)
        assertEquals(480, screen.visibleHeight)
    }

    @Test
    fun `a phone held upright gets a portrait video`() {
        val screen = HeadUnitScreen.forView(1080, 2204, "720", 160)
        assertEquals(720 to 1280, screen.videoWidth to screen.videoHeight)
        assertEquals(0, screen.marginHeight)
        assertEquals(92, screen.marginWidth)
    }

    @Test
    fun `the same shape needs no margins, and the dpi stays in range`() {
        val screen = HeadUnitScreen.forView(1920, 1080, "1080", 999)
        assertEquals(0 to 0, screen.marginWidth to screen.marginHeight)
        assertEquals(HeadUnitScreen.MAX_DPI, screen.dpi)
    }
}
