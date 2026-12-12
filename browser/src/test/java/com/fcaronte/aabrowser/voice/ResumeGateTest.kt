package com.fcaronte.aabrowser.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeGateTest {
    @Test
    fun leavingTheCarArmsTheResumeAgain() {
        ResumeGate.onCarConnection(false)
        ResumeGate.reset()
        // Il «non collegato» di partenza non riapre una ripresa già presa (la Wide arriva prima del collegamento)
        assertTrue(ResumeGate.claim())
        assertFalse(ResumeGate.onCarConnection(false))
        assertFalse(ResumeGate.claim())
        assertFalse(ResumeGate.onCarConnection(true))
        assertFalse(ResumeGate.claim())
        assertTrue(ResumeGate.onCarConnection(false))
        assertTrue(ResumeGate.claim())
    }

    @Test
    fun endOfADirectSessionKeepsThePhoneQuietUntilItIsTouched() {
        ResumeGate.onCarConnection(false)
        ResumeGate.phoneTouched()
        ResumeGate.directSessionEnded()
        assertTrue(ResumeGate.phoneQuiet.value)
        ResumeGate.phoneTouched()
        assertFalse(ResumeGate.phoneQuiet.value)
        // Con Android Auto collegato decide lui
        ResumeGate.onCarConnection(true)
        ResumeGate.directSessionEnded()
        assertFalse(ResumeGate.phoneQuiet.value)
        ResumeGate.onCarConnection(false)
        ResumeGate.phoneTouched()
    }
}
