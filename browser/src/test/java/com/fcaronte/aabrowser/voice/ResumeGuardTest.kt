package com.fcaronte.aabrowser.voice

import com.fcaronte.aabrowser.voice.ResumeGuard.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class ResumeGuardTest {
    private fun guard() = ResumeGuard().apply { start(0, 0) }

    private fun ResumeGuard.at(now: Long, playing: Boolean, players: Int, userPaused: Boolean = false, busy: Boolean = false) =
        tick(now, playing, players, userPaused, busy)

    @Test
    fun replaysWhenAnotherPlayerTakesTheAudio() {
        val g = guard()
        g.at(1000, true, 1)
        g.at(4000, false, 2)
        assertEquals(Action.REPLAY, g.at(5600, false, 2))
    }

    @Test
    fun otherPlayerStartingJustAfterTheStopCounts() {
        val g = guard()
        g.at(1000, true, 1)
        g.at(4000, false, 1)
        g.at(4600, false, 2)
        assertEquals(Action.REPLAY, g.at(5600, false, 2))
    }

    @Test
    fun pauseOnThePageIsLeftAlone() {
        val g = guard()
        g.at(1000, true, 1)
        g.at(8000, true, 1)
        g.at(9000, false, 1)
        assertEquals(Action.DONE, g.at(10600, false, 1))
    }

    @Test
    fun pauseFromAndroidAutoEndsTheGuard() {
        assertEquals(Action.DONE, guard().at(1000, false, 2, userPaused = true))
    }

    @Test
    fun nothingHappensBeforeThePagePlaysOrDuringACall() {
        val g = guard()
        assertEquals(Action.WAIT, g.at(1000, false, 1))
        g.at(2000, true, 2)
        assertEquals(Action.WAIT, g.at(3000, false, 3, busy = true))
    }

    @Test
    fun givesUpAfterTwoReplaysAndAfterTheWindow() {
        val g = guard()
        var now = 1000L
        var players = 1
        val answers = (1..3).map {
            g.at(now, true, players)
            g.at(now + 1000, false, ++players)
            g.at(now + 2600, false, players).also { now += 4000 }
        }
        assertEquals(listOf(Action.REPLAY, Action.REPLAY, Action.DONE), answers)
        assertEquals(Action.DONE, guard().at(31_000, true, 1))
    }
}
