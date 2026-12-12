package com.fcaronte.aabrowser.input

import com.fcaronte.aabrowser.input.PhoneTrackpad.Action
import com.fcaronte.aabrowser.input.PhoneTrackpad.Gesture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneTrackpadTest {

    private val pad = PhoneTrackpad(density = 1f)

    private fun at(x: Float, y: Float) = listOf(x to y)

    private fun two(x: Float, y: Float) = listOf(x to y, x + 50f to y)

    @Test
    fun aShortTouchIsAClick() {
        assertEquals(emptyList<Gesture>(), pad.handle(Action.DOWN, at(100f, 100f), 0))
        assertEquals(emptyList<Gesture>(), pad.handle(Action.MOVE, at(103f, 100f), 50))
        assertEquals(listOf(Gesture.Click), pad.handle(Action.UP, at(103f, 100f), 100))
    }

    @Test
    fun thePointerStartsAtOnceAndTheTouchIsStillAClick() {
        pad.handle(Action.DOWN, at(100f, 100f), 0)
        assertTrue(pad.handle(Action.MOVE, at(105f, 100f), 20).single() is Gesture.Move)
        assertEquals(listOf(Gesture.Click), pad.handle(Action.UP, at(105f, 100f), 100))
    }

    @Test
    fun oneFingerMovesThePointer() {
        pad.handle(Action.DOWN, at(100f, 100f), 0)
        val move = pad.handle(Action.MOVE, at(140f, 100f), 50).single() as Gesture.Move
        assertTrue(move.dx > 0f)
        assertEquals(0f, move.dy, 0.001f)
        assertEquals(emptyList<Gesture>(), pad.handle(Action.UP, at(140f, 100f), 100))
    }

    @Test
    fun aTapAndThenAMoveDrags() {
        pad.handle(Action.DOWN, at(100f, 100f), 0)
        pad.handle(Action.UP, at(100f, 100f), 80)
        pad.handle(Action.DOWN, at(100f, 100f), 200)
        assertEquals(Gesture.DragStart, pad.handle(Action.MOVE, at(100f, 140f), 260).first())
        assertEquals(listOf(Gesture.DragEnd), pad.handle(Action.UP, at(100f, 140f), 400))
    }

    @Test
    fun aMoveLongAfterATapDoesNotDrag() {
        pad.handle(Action.DOWN, at(100f, 100f), 0)
        pad.handle(Action.UP, at(100f, 100f), 80)
        pad.handle(Action.DOWN, at(100f, 100f), 2000)
        assertTrue(pad.handle(Action.MOVE, at(100f, 140f), 2060).single() is Gesture.Move)
    }

    @Test
    fun twoFingersScrollAndNeverMoveThePointer() {
        pad.handle(Action.DOWN, at(100f, 100f), 0)
        pad.handle(Action.FINGER_DOWN, two(100f, 100f), 10)
        val scroll = pad.handle(Action.MOVE, two(100f, 164f), 60).single() as Gesture.Scroll
        assertEquals(2f, scroll.vertical, 0.001f)
        pad.handle(Action.FINGER_UP, at(100f, 164f), 70)
        assertEquals(emptyList<Gesture>(), pad.handle(Action.MOVE, at(100f, 200f), 80))
        assertEquals(emptyList<Gesture>(), pad.handle(Action.UP, at(100f, 200f), 90))
    }

    @Test
    fun twoFingerTapGoesBackAndThreeGoHome() {
        pad.handle(Action.DOWN, at(100f, 100f), 0)
        pad.handle(Action.FINGER_DOWN, two(100f, 100f), 10)
        pad.handle(Action.FINGER_UP, at(100f, 100f), 90)
        assertEquals(listOf(Gesture.Back), pad.handle(Action.UP, at(100f, 100f), 100))

        pad.handle(Action.DOWN, at(100f, 100f), 1000)
        pad.handle(Action.FINGER_DOWN, two(100f, 100f), 1010)
        pad.handle(Action.FINGER_DOWN, two(100f, 100f) + (200f to 100f), 1020)
        assertEquals(listOf(Gesture.Home), pad.handle(Action.UP, at(100f, 100f), 1100))
    }

    @Test
    fun aStillFingerHeldIsNotAClick() {
        pad.handle(Action.DOWN, at(100f, 100f), 0)
        assertEquals(listOf(Gesture.Hold), pad.handle(Action.UP, at(100f, 100f), 900))
    }

    @Test
    fun aCancelledDragIsReleased() {
        pad.handle(Action.DOWN, at(100f, 100f), 0)
        pad.handle(Action.UP, at(100f, 100f), 80)
        pad.handle(Action.DOWN, at(100f, 100f), 200)
        pad.handle(Action.MOVE, at(140f, 100f), 260)
        assertEquals(listOf(Gesture.DragEnd), pad.handle(Action.CANCEL, emptyList(), 300))
    }
}
