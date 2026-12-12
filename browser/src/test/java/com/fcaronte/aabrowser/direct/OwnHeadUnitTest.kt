package com.fcaronte.aabrowser.direct

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnHeadUnitTest {
    @Test
    fun countsWhileConnectedAndForAWhileAfter() {
        var now = 1_000L
        OwnHeadUnit.clock = { now }
        assertFalse(OwnHeadUnit.active())
        OwnHeadUnit.started()
        now += 60_000
        assertTrue(OwnHeadUnit.active())
        OwnHeadUnit.ended()
        now += 5_000
        assertTrue(OwnHeadUnit.active())
        now += 6_000
        assertFalse(OwnHeadUnit.active())
    }
}
