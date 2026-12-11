package com.fcaronte.aabrowser

import com.fcaronte.aabrowser.phone.CarAlertRules
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarAlertRulesTest {
    @Test
    fun nothingWhenTheAlertsAreOff() {
        assertFalse(CarAlertRules.message(enabled = false, skipNative = false, native = false))
        assertFalse(CarAlertRules.call(enabled = false, calls = true, skipNative = false))
    }

    @Test
    fun skippingWhatAndroidAutoShowsKeepsTheOtherMessages() {
        assertFalse(CarAlertRules.message(enabled = true, skipNative = true, native = true))
        assertTrue(CarAlertRules.message(enabled = true, skipNative = true, native = false))
        assertTrue(CarAlertRules.message(enabled = true, skipNative = false, native = true))
    }

    @Test
    fun callsOnlyWhenChosenAndNotSkipped() {
        assertTrue(CarAlertRules.call(enabled = true, calls = true, skipNative = false))
        assertFalse(CarAlertRules.call(enabled = true, calls = false, skipNative = false))
        assertFalse(CarAlertRules.call(enabled = true, calls = true, skipNative = true))
    }
}
