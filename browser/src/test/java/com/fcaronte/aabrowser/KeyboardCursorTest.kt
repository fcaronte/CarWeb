package com.fcaronte.aabrowser

import com.fcaronte.aabrowser.car.WidePassengerKeyboard
import com.fcaronte.aabrowser.input.KeyboardCursor
import com.fcaronte.aabrowser.input.KeyboardCursor.Direction
import com.fcaronte.aabrowser.input.KeyboardCursor.Position
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardCursorTest {
    private val rows = listOf(
        listOf(0.05f, 0.875f),
        KeyboardCursor.centres(List(10) { 1f }, 10f),
        KeyboardCursor.centres(List(9) { 1f }, 10f),
    )

    @Test
    fun leftAndRightWrapInTheRow() {
        assertEquals(Position(1, 9), KeyboardCursor.move(rows, Position(1, 0), Direction.LEFT))
        assertEquals(Position(1, 0), KeyboardCursor.move(rows, Position(1, 9), Direction.RIGHT))
    }

    @Test
    fun upAndDownGoToTheNearestKey() {
        assertEquals(Position(0, 1), KeyboardCursor.move(rows, Position(1, 8), Direction.UP))
        assertEquals(Position(0, 0), KeyboardCursor.move(rows, Position(2, 0), Direction.DOWN))
        assertEquals(Position(2, 8), KeyboardCursor.move(rows, Position(1, 9), Direction.DOWN))
    }

    @Test
    fun aPositionThatNoLongerExistsIsBroughtInside() {
        assertEquals(Position(2, 0), KeyboardCursor.move(rows, Position(7, 20), Direction.RIGHT))
    }

    @Test
    fun theKeyboardFollowsTheHeightWithinTheKeyLimits() {
        // Area media: i tasti prendono il 60%
        assertEquals((6 * 48 + 37), WidePassengerKeyboard.panelHeight(400, 1f))
        // Area bassa e area alta: tasti mai sotto 36 dp né oltre 56
        assertEquals(6 * 36 + 37, WidePassengerKeyboard.panelHeight(200, 1f))
        assertEquals(6 * 56 + 37, WidePassengerKeyboard.panelHeight(1000, 1f))
        assertTrue(WidePassengerKeyboard.panelHeight(1000, 2f) > WidePassengerKeyboard.panelHeight(1000, 1f))
    }
}
