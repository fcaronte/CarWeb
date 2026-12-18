package com.fcaronte.aabrowser.web

import com.fcaronte.aabrowser.smartphone.VirtualApps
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
}
