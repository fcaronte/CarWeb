package com.fcaronte.aabrowser.direct

import aap_protobuf.service.navigationstatus.message.NavigationManeuverOuterClass.NavigationManeuver.NavigationType as T
import org.junit.Assert.assertEquals
import org.junit.Test

class NavManeuverTest {
    @Test fun roundaboutWithExit() {
        val r = NavManeuver.of("Alla rotonda prendi la 2ª uscita e prendi Via Nazionale")
        assertEquals(T.ROUNDABOUT_ENTER_AND_EXIT_CW, r.type)
        assertEquals(2, r.exitNumber)
        assertEquals(3, NavManeuver.of("At the roundabout, take the 3rd exit onto Main Street").exitNumber)
    }

    @Test fun turns() {
        assertEquals(T.TURN_NORMAL_LEFT, NavManeuver.of("Svolta a sinistra in Via Roma").type)
        assertEquals(T.TURN_NORMAL_RIGHT, NavManeuver.of("Turn right onto Rue de la Paix").type)
        assertEquals(T.TURN_SLIGHT_RIGHT, NavManeuver.of("Svolta leggermente a destra").type)
        assertEquals(T.TURN_SHARP_LEFT, NavManeuver.of("Turn sharp left").type)
        assertEquals(T.KEEP_LEFT, NavManeuver.of("Mantieni la sinistra").type)
    }

    @Test fun firstSideWins() {
        assertEquals(T.TURN_NORMAL_LEFT, NavManeuver.of("Svolta a sinistra, poi a destra").type)
    }

    @Test fun uTurnArriveStraightUnknown() {
        assertEquals(T.U_TURN_LEFT, NavManeuver.of("Fai inversione a sinistra").type)
        assertEquals(T.DESTINATION, NavManeuver.of("Sei arrivato a destinazione").type)
        assertEquals(T.STRAIGHT, NavManeuver.of("Continua dritto").type)
        assertEquals(T.UNKNOWN, NavManeuver.of("").type)
        assertEquals(T.UNKNOWN, NavManeuver.of("Via Garibaldi").type)
    }
}
