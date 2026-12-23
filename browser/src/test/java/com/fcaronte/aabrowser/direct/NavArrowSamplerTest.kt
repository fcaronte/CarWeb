package com.fcaronte.aabrowser.direct

import aap_protobuf.service.navigationstatus.message.NavigationManeuverOuterClass.NavigationManeuver.NavigationType as T
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Firme 12x12 reali di Waze (registro dell'utente, 23/12/2026), con quello che l'utente ricorda di aver fatto. */
class NavArrowSamplerTest {
    private fun bits(hex: String): BooleanArray {
        val b = hex.map { Integer.toBinaryString(it.digitToInt(16)).padStart(4, '0') }.joinToString("")
        return BooleanArray(144) { b[it] == '1' }
    }

    @Test fun roundabout() {
        assertEquals(T.ROUNDABOUT_ENTER_AND_EXIT_CW, NavArrowSampler.classify(bits("0000000601f810826c20c1681f8060000000")))
        assertEquals(T.ROUNDABOUT_ENTER_AND_EXIT_CW, NavArrowSampler.classify(bits("0000000601f810824c20c1081f8060000000")))
    }
    @Test fun right() = assertEquals(T.TURN_NORMAL_RIGHT, NavArrowSampler.classify(bits("00000000807c088100100100100100000000")))
    @Test fun left() = assertEquals(T.TURN_NORMAL_LEFT, NavArrowSampler.classify(bits("0000001003e0110008008008008008000000")))
    @Test fun uTurn() = assertEquals(T.U_TURN_LEFT, NavArrowSampler.classify(bits("0000000f0118108108108108388108000000")))
    @Test fun empty() = assertNull(NavArrowSampler.classify(BooleanArray(144)))
}
