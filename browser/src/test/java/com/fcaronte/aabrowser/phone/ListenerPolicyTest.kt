package com.fcaronte.aabrowser.phone

import com.fcaronte.aabrowser.phone.ListenerPolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListenerPolicyTest {
    @Test
    fun `wanted in the car or in direct mode`() {
        assertEquals(true, ListenerPolicy.wanted(available = true, carConnected = true, directActive = false))
        assertEquals(true, ListenerPolicy.wanted(available = true, carConnected = false, directActive = true))
        // La modalità diretta basta anche prima che Android Auto risponda
        assertEquals(true, ListenerPolicy.wanted(available = true, carConnected = null, directActive = true))
        assertEquals(false, ListenerPolicy.wanted(available = true, carConnected = false, directActive = false))
    }

    @Test
    fun `never wanted with phone and messages off`() {
        assertEquals(false, ListenerPolicy.wanted(available = false, carConnected = true, directActive = true))
        assertEquals(false, ListenerPolicy.wanted(available = false, carConnected = null, directActive = false))
    }

    @Test
    fun `unknown car state decides nothing`() {
        assertNull(ListenerPolicy.wanted(available = true, carConnected = null, directActive = false))
        assertEquals(Action.NONE, ListenerPolicy.action(null, connected = true))
        assertEquals(Action.NONE, ListenerPolicy.action(null, connected = false))
    }

    @Test
    fun actions() {
        assertEquals(Action.REBIND, ListenerPolicy.action(true, connected = false))
        assertEquals(Action.KEEP, ListenerPolicy.action(true, connected = true))
        assertEquals(Action.UNBIND_LATER, ListenerPolicy.action(false, connected = true))
        assertEquals(Action.NONE, ListenerPolicy.action(false, connected = false))
    }
}
