package com.fcaronte.aabrowser.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IptvStatusLogLimiterTest {
    @Test
    fun limitsRepeatedStatusButAllowsDifferentStatusAndLaterRetry() {
        val limiter = IptvStatusLogLimiter(intervalMs = 60_000L)

        assertTrue(limiter.shouldLog(403, 1_000L))
        assertFalse(limiter.shouldLog(403, 2_000L))
        assertTrue(limiter.shouldLog(404, 2_000L))
        assertTrue(limiter.shouldLog(403, 61_000L))
    }
}
