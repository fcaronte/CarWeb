// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser

import com.fcaronte.aabrowser.phone.MessageApps
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageAppsTest {
    private val defaults = MessageApps.DEFAULTS

    @Test
    fun `the main messaging apps are on, the others off`() {
        assertTrue(MessageApps.enabled("com.whatsapp", defaults, emptySet(), emptySet()))
        assertFalse(MessageApps.enabled("com.example.shop", defaults, emptySet(), emptySet()))
    }

    @Test
    fun `the user turns a default off or adds another app`() {
        assertFalse(MessageApps.enabled("com.whatsapp", defaults, emptySet(), setOf("com.whatsapp")))
        assertTrue(MessageApps.enabled("com.example.shop", defaults, setOf("com.example.shop"), emptySet()))
    }
}
