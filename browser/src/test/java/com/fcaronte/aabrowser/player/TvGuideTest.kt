package com.fcaronte.aabrowser.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvGuideTest {
    private val xml = """<?xml version="1.0" encoding="UTF-8"?><tv>
        <channel id="Rai1.it"><display-name>IT - Rai 1</display-name></channel>
        <programme start="20261212200000 +0100" stop="20261212210000 +0100" channel="Rai1.it"><title>TG</title></programme>
        <programme start="20261212210000 +0100" stop="20261212230000 +0100" channel="Rai1.it"><title>Show &amp; Co</title><desc>x</desc></programme>
        <programme start="20261212230000 +0100" stop="20261213000000 +0100" channel="Rai1.it"><title>No Data</title></programme>
    </tv>"""

    // 12/12/2026 21:30 +0100
    private val now = 1797107400000L
    private val guide = TvGuide.parse(xml.byteInputStream(), "it", now - 3 * 3600_000L, now + 18 * 3600_000L)

    @Test fun byTvgId() {
        val (current, next) = guide.lookup("Rai1.it@SD", "whatever", now)!!
        assertEquals("Show & Co", current.title)
        assertNull(next)
        assertEquals("TG", guide.lookup("rai1.it", "", now - 3600_000L)!!.first.title)
        assertEquals("Show & Co", guide.lookup("rai1.it", "", now - 3600_000L)!!.second!!.title)
    }

    @Test fun byName() {
        assertEquals("Show & Co", guide.lookup("", "Rai 1 (1080p)", now)!!.first.title)
        assertEquals("Show & Co", guide.lookup("", "RAI 1 HD [Geo-blocked]", now)!!.first.title)
        // Un canale di un altro Paese con lo stesso nome non prende questa guida
        assertNull(guide.lookup("Rai1.de", "Rai 1", now))
        assertNull(guide.lookup("", "Rai 2", now))
    }

    // La guida di una lista (nessun Paese): per nome anche se il tvg-id è di un altro Paese
    @Test fun listGuide() {
        val own = TvGuide.parse(xml.byteInputStream(), "", now - 3 * 3600_000L, now + 18 * 3600_000L)
        assertEquals("Show & Co", own.lookup("Rai1.de", "Rai 1", now)!!.first.title)
    }

    @Test fun headerOfTheList() {
        assertEquals(
            listOf("https://a.example/g.xml.gz", "http://b.example/g.xml"),
            IptvLibrary.guideUrlsOf("""#EXTM3U url-tvg="https://a.example/g.xml.gz, http://b.example/g.xml,file:///x" x-other="y"""")
        )
        assertEquals(emptyList<String>(), IptvLibrary.guideUrlsOf("#EXTM3U"))
    }
}
