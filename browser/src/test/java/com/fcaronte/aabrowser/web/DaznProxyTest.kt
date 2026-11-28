package com.fcaronte.aabrowser.web

import org.junit.Assert.assertFalse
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
}
