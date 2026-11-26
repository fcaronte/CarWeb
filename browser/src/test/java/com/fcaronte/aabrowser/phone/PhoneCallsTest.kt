package com.fcaronte.aabrowser.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** La ricerca «intelligente» alla T9: le cifre digitate trovano anche i nomi le cui lettere stanno su quei tasti. */
class PhoneCallsTest {
    @Test fun lettersToKeys() {
        assertEquals("62746", PhoneCalls.t9("Mario"))
        assertEquals("62746 76774", PhoneCalls.t9("Mario Rossi"))
        // Maiuscole, accenti e segni non contano
        assertEquals("7333", PhoneCalls.t9("Pède"))
        assertEquals("2662", PhoneCalls.t9("An-na"))
    }

    @Test fun aNameMatchesItsKeys() {
        assertTrue(PhoneCalls.smartScore("Mario Rossi", "3331234567", "627") > 0)
        assertTrue(PhoneCalls.smartScore("Mario Rossi", "3331234567", "767") > 0)
        assertEquals(0, PhoneCalls.smartScore("Mario Rossi", "3331234567", "9"))
    }

    @Test fun aWordOfTheNameWeighsMoreThanTheNumber() {
        val byName = PhoneCalls.smartScore("Anna Bianchi", "3401234567", "266")
        val byNumber = PhoneCalls.smartScore("Giulia Verdi", "2661234567", "266")
        assertTrue(byName > byNumber)
    }

    @Test fun theNumberAlsoMatches() {
        assertTrue(PhoneCalls.smartScore("Giulia Verdi", "+39 340 123 4567", "340") > 0)
        assertTrue(PhoneCalls.smartScore("Giulia Verdi", "3401234567", "401") > 0)
    }
}
