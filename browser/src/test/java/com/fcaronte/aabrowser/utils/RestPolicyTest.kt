// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestPolicyTest {
    @Test
    fun neededInTheCarOnScreenOrPlaying() {
        assertTrue(RestPolicy.needed(carConnected = true, direct = false, visibleScreens = 0, playing = false))
        assertTrue(RestPolicy.needed(carConnected = null, direct = false, visibleScreens = 0, playing = false))
        assertTrue(RestPolicy.needed(carConnected = false, direct = true, visibleScreens = 0, playing = false))
        assertTrue(RestPolicy.needed(carConnected = false, direct = false, visibleScreens = 1, playing = false))
        assertTrue(RestPolicy.needed(carConnected = false, direct = false, visibleScreens = 0, playing = true))
        assertFalse(RestPolicy.needed(carConnected = false, direct = false, visibleScreens = 0, playing = false))
    }

    @Test
    fun noRestWhileThePhoneUsesAudio() {
        assertTrue(RestPolicy.mayRest(needed = false, audioBusy = false))
        assertFalse(RestPolicy.mayRest(needed = false, audioBusy = true))
        assertFalse(RestPolicy.mayRest(needed = true, audioBusy = false))
    }
}
