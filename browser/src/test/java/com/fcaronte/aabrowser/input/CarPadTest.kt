package com.fcaronte.aabrowser.input

import com.fcaronte.aabrowser.input.CarPad.Action
import com.fcaronte.aabrowser.input.CarPad.Gesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarPadTest {

    @Test
    fun aShortTouchIsATap() {
        val pad = CarPad(1000, tapSelects = false)
        assertNull(pad.handle(Action.DOWN, listOf(500 to 200), 0))
        assertEquals(Gesture.Tap, pad.handle(Action.UP, listOf(505 to 200), 120))
    }

    @Test
    fun noTapWhenTheCarSendsTheKeyItselfOrTheFingerStays() {
        val own = CarPad(1000, tapSelects = true)
        own.handle(Action.DOWN, listOf(1 to 1), 0)
        assertNull(own.handle(Action.UP, listOf(1 to 1), 100))
        val slow = CarPad(1000, tapSelects = false)
        slow.handle(Action.DOWN, listOf(1 to 1), 0)
        assertNull(slow.handle(Action.UP, listOf(1 to 1), 900))
    }

    @Test
    fun oneFingerMovesThePointerAndThenItIsNoTap() {
        val pad = CarPad(1000, tapSelects = false)
        pad.handle(Action.DOWN, listOf(100 to 100), 0)
        val move = pad.handle(Action.MOVE, listOf(300 to 150), 50) as Gesture.Move
        assertEquals(0.2f, move.dx, 0.001f)
        assertEquals(0.05f, move.dy, 0.001f)
        assertNull(pad.handle(Action.UP, listOf(300 to 150), 100))
    }

    @Test
    fun twoFingersScrollWithoutJumps() {
        val pad = CarPad(1000, tapSelects = false)
        pad.handle(Action.DOWN, listOf(100 to 100), 0)
        assertNull(pad.handle(Action.FINGERS, listOf(100 to 100, 500 to 100), 10))
        val scroll = pad.handle(Action.MOVE, listOf(100 to 200, 500 to 200), 50) as Gesture.Scroll
        assertTrue(scroll.vertical > 0f)
        assertNull(pad.handle(Action.FINGERS, listOf(100 to 200, 500 to 200), 60))
        assertNull(pad.handle(Action.UP, listOf(100 to 200), 80))
    }
}
