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
    // Registro del 24/12/2026 (Waze, rotonde): l'anello piccolo con la freccia a destra o a sinistra non è una rotonda da contare
    @Test fun smallRingArrowRight() = assertEquals(T.TURN_NORMAL_RIGHT, NavArrowSampler.classify(bits("0000000000600f419e19e0f4060060000000")))
    @Test fun smallRingArrowLeft() = assertEquals(T.TURN_NORMAL_LEFT, NavArrowSampler.classify(bits("0000000000602f07987982f0060060000000")))
    // Registro del 25/12/2026: anello piccolo con la freccia in su (rotonda che va dritta)
    @Test fun smallRingArrowStraight() = assertEquals(T.STRAIGHT, NavArrowSampler.classify(bits("0000600f00600f01981980f0060060000000")))
    @Test fun plainRingStaysRoundabout() = assertEquals(T.ROUNDABOUT_ENTER_AND_EXIT_CW, NavArrowSampler.classify(bits("0000000601f810830c30c1081f8060000000")))
    @Test fun ringWithDigitStaysRoundabout() {
        assertEquals(T.ROUNDABOUT_ENTER_AND_EXIT_CW, NavArrowSampler.classify(bits("0000000601f810832c32c1081f8060000000")))
        assertEquals(T.ROUNDABOUT_ENTER_AND_EXIT_CW, NavArrowSampler.classify(bits("0000000601f810836c34c1081f8060000000")))
    }

    @Test fun right() = assertEquals(T.TURN_NORMAL_RIGHT, NavArrowSampler.classify(bits("00000000807c088100100100100100000000")))
    @Test fun left() = assertEquals(T.TURN_NORMAL_LEFT, NavArrowSampler.classify(bits("0000001003e0110008008008008008000000")))
    @Test fun arrivalFlagIsDestination() = assertEquals(T.DESTINATION, NavArrowSampler.classify(bits("0001f83fc3fc3fc3fc3fc3fc1f8070060000")))
    @Test fun uTurn() = assertEquals(T.U_TURN_LEFT, NavArrowSampler.classify(bits("0000000f0118108108108108388108000000")))
    @Test fun empty() = assertNull(NavArrowSampler.classify(BooleanArray(144)))
}
