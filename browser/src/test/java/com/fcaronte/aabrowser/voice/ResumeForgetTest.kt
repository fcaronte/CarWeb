// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeForgetTest {
    @Test
    fun aPauseOfTheUserForgets() {
        assertTrue(ResumeForget.userStopped(inFrontNow = true, carAtPause = true, carNow = true, directEndedRecently = false))
        // Sul telefono, fuori dall'auto
        assertTrue(ResumeForget.userStopped(inFrontNow = true, carAtPause = false, carNow = false, directEndedRecently = false))
    }

    @Test
    fun aPauseOfTheCarGoingAwayKeeps() {
        assertFalse(ResumeForget.userStopped(inFrontNow = false, carAtPause = true, carNow = true, directEndedRecently = false))
        assertFalse(ResumeForget.userStopped(inFrontNow = true, carAtPause = true, carNow = false, directEndedRecently = false))
        assertFalse(ResumeForget.userStopped(inFrontNow = true, carAtPause = false, carNow = false, directEndedRecently = true))
    }
}
