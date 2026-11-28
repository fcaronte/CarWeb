package com.fcaronte.aabrowser.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Il proxy DAZN lo possono usare solo le pagine DAZN, e chiama solo indirizzi DAZN: il controllo dell'host non si fa con substring. */
class DaznProxyTest {
    @Test
    fun `the DAZN domains and their subdomains`() {
        assertTrue(DaznProxy.isDaznHost("dazn.com"))
        assertTrue(DaznProxy.isDaznHost("www.dazn.com"))
        assertTrue(DaznProxy.isDaznHost("WWW.DAZN.COM"))
        assertTrue(DaznProxy.isDaznHost("api.playback.indazn.com"))
        assertTrue(DaznProxy.isDaznHost("indazn.com"))
    }

    @Test
    fun `look-alike hosts are refused`() {
        assertFalse(DaznProxy.isDaznHost("evildazn.com"))
        assertFalse(DaznProxy.isDaznHost("dazn.com.evil.com"))
        assertFalse(DaznProxy.isDaznHost("notindazn.com"))
        assertFalse(DaznProxy.isDaznHost("dazn.com.evil.indazn.org"))
        assertFalse(DaznProxy.isDaznHost("example.com"))
        assertFalse(DaznProxy.isDaznHost(""))
        assertFalse(DaznProxy.isDaznHost(null))
    }

    // Il preflight CORS lo risponde l'app solo per DAZN: per ogni altro sito avrebbe dato a una pagina qualunque richieste con i
    // cookie verso altri siti e i dispositivi di casa, che il browser blocca

    @Test
    fun `a DAZN preflight is answered with the origin of the page`() {
        val h = DaznProxy.preflightHeaders("OPTIONS", "api.dazn.com", "/v1/x", "https://www.dazn.com", "content-type")
        assertNotNull(h)
        assertEquals("https://www.dazn.com", h!!["Access-Control-Allow-Origin"])
        assertEquals("content-type", h["Access-Control-Allow-Headers"])
        assertEquals("true", h["Access-Control-Allow-Credentials"])
    }

    @Test
    fun `without an origin or requested headers the defaults are used`() {
        val h = DaznProxy.preflightHeaders("options", "www.dazn.com", "/", null, null)!!
        assertEquals("https://www.dazn.com", h["Access-Control-Allow-Origin"])
        assertEquals("*", h["Access-Control-Allow-Headers"])
        assertEquals("https://www.dazn.com", DaznProxy.preflightHeaders("OPTIONS", "www.dazn.com", "/", "", null)!!["Access-Control-Allow-Origin"])
    }

    @Test
    fun `other requests and other sites are not answered`() {
        assertNull(DaznProxy.preflightHeaders("GET", "www.dazn.com", "/", "https://www.dazn.com", null))
        assertNull(DaznProxy.preflightHeaders(null, "www.dazn.com", "/", "https://www.dazn.com", null))
        assertNull(DaznProxy.preflightHeaders("OPTIONS", "example.com", "/", "https://example.com", "x"))
        assertNull(DaznProxy.preflightHeaders("OPTIONS", "evildazn.com", "/", "https://evildazn.com", null))
        assertNull(DaznProxy.preflightHeaders("OPTIONS", "dazn.com.evil.com", "/", "https://dazn.com.evil.com", null))
        assertNull(DaznProxy.preflightHeaders("OPTIONS", null, null, null, null))
    }

    @Test
    fun `an origin that is not an address does not break the check`() {
        assertNull(DaznProxy.preflightHeaders("OPTIONS", "example.com", "/", "null", null))
        assertNull(DaznProxy.preflightHeaders("OPTIONS", "example.com", "/", "not a url", null))
    }

    @Test
    fun `the playback call of DAZN reaches the server`() {
        assertTrue(DaznProxy.isPlaybackPreflight("api.playback.indazn.com", "/v5/Playback"))
        assertTrue(DaznProxy.isPlaybackPreflight("API.PLAYBACK.INDAZN.COM", "/v5/playback"))
        assertFalse(DaznProxy.isPlaybackPreflight("api.playback.indazn.com", "/v5/Other"))
        assertNull(DaznProxy.preflightHeaders("OPTIONS", "api.playback.indazn.com", "/v5/Playback", "https://www.dazn.com", null))
    }
}
