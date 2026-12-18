package com.fcaronte.aabrowser.web

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlUtilsStoreTest {
    @Test fun storeLinks() {
        assertTrue(UrlUtils.isStoreUrl("market://details?id=com.google.android.apps.maps"))
        assertTrue(UrlUtils.isStoreUrl("https://play.google.com/store/apps/details?id=com.google.android.apps.maps"))
        assertTrue(UrlUtils.isStoreUrl("https://play.google.com/store?hl=it"))
        assertFalse(UrlUtils.isStoreUrl("https://play.google.com/music"))
        assertFalse(UrlUtils.isStoreUrl("https://www.google.com/maps/dir/?api=1&destination=play.google.com/store"))
    }
}
