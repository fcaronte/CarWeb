package com.fcaronte.aabrowser.web

import com.fcaronte.aabrowser.smartphone.VirtualApps
import com.fcaronte.aabrowser.voice.VoiceCommands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapsLinkTest {
    @Test fun onlyMapsLinks() {
        assertTrue(VirtualApps.isMapsLink("google.navigation:q=Milano"))
        assertTrue(VirtualApps.isMapsLink("https://www.google.com/maps/dir/?api=1&destination=Roma"))
        assertTrue(VirtualApps.isMapsLink("https://maps.google.it/?daddr=Roma"))
        assertFalse(VirtualApps.isMapsLink("https://www.google.com/search?q=maps"))
        assertFalse(VirtualApps.isMapsLink("https://evil.example/www.google.com/maps/"))
        assertFalse(VirtualApps.isMapsLink("tel:123"))
    }

    @Test fun navigationLinks() {
        assertEquals(VirtualApps.WAZE_PACKAGE, VirtualApps.navigationPackage(VoiceCommands.navigationAppLink("Via Roma 1", true)))
        assertEquals(VirtualApps.MAPS_PACKAGE, VirtualApps.navigationPackage(VoiceCommands.navigationAppLink("Via Roma 1", false)))
        assertNull(VirtualApps.navigationPackage("https://evil.example/waze.com/ul?q=1"))
    }

    @Test fun appAskedByVoice() {
        assertEquals("via Roma 1" to true, VoiceCommands.splitNavigationApp("via Roma 1 con Waze"))
        assertEquals("Milano" to false, VoiceCommands.splitNavigationApp("Milano su Google Maps"))
        assertEquals("via Waze" to false, VoiceCommands.splitNavigationApp("via Waze"))
    }
}
