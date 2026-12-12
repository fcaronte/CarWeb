// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.player

import android.content.Context
import com.fcaronte.aabrowser.settings.AppLocale
import com.fcaronte.aabrowser.utils.DiagnosticLog
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.GZIPInputStream
import javax.xml.parsers.SAXParserFactory

/**
 * Guida TV (programma in onda e successivo) per la TV di CarWeb Media: il file XMLTV del Paese dell'app, scaricato da
 * free-epg.de (servizio di terzi: niente nel repository né nell'APK). Si tiene in memoria solo la finestra di ore vicine,
 * rinnovata ogni 6 ore. I canali si riconoscono dal `tvg-id` della lista, altrimenti dal nome.
 */
internal object TvGuide {
    private const val TAG = "TvGuide"
    private const val BASE_URL = "https://free-epg.de/api/epg/"
    private const val CACHE_MS = 6 * 3600_000L
    private const val RETRY_MS = 10 * 60_000L
    private const val PAST_MS = 3 * 3600_000L
    private const val AHEAD_MS = 18 * 3600_000L
    private const val MAX_BYTES = 200L * 1024 * 1024
    private const val MAX_TITLE = 200

    class Programme(val start: Long, val stop: Long, val title: String)

    class Guide(private val country: String, private val byId: Map<String, List<Programme>>, private val byName: Map<String, String>) {
        val channels: Int get() = byId.size

        /** Il programma in onda a [now] e quello dopo; null se il canale non è nella guida o non ha niente in onda. */
        fun lookup(tvgId: String, name: String, now: Long): Pair<Programme, Programme?>? {
            val id = tvgId.substringBefore('@').trim().lowercase(Locale.ROOT)
            var programmes = byId[id]
            // Per nome solo se la lista non dice che il canale è di un altro Paese
            val suffix = id.substringAfterLast('.', "")
            if (programmes == null && (suffix.isEmpty() || suffix == country)) programmes = byId[byName[normalize(name)]]
            val current = programmes?.firstOrNull { it.start <= now && now < it.stop } ?: return null
            return current to programmes.firstOrNull { it.start >= current.stop }
        }
    }

    private val BRACKETS = Regex("""\([^)]*\)|\[[^\]]*\]""")
    private val QUALITY = Regex("""\b(uhd|fhd|hd|sd|4k)\b""")
    private val OTHER = Regex("""[^\p{L}\p{N}+]""")
    private val COUNTRY_PREFIX = Regex("""^[A-Z]{2} - """)
    private val TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z", Locale.ROOT)

    fun normalize(name: String): String {
        val plain = Normalizer.normalize(name, Normalizer.Form.NFKD).lowercase(Locale.ROOT)
        return plain.replace(BRACKETS, " ").replace(QUALITY, " ").replace(OTHER, "")
    }

    private fun time(value: String?): Long? =
        runCatching { OffsetDateTime.parse(value?.trim().orEmpty(), TIME).toInstant().toEpochMilli() }.getOrNull()

    /** Legge il file XMLTV tenendo solo quello che va in onda tra [from] e [to]. */
    fun parse(stream: InputStream, country: String, from: Long, to: Long): Guide {
        val programmes = HashMap<String, ArrayList<Programme>>()
        val names = HashMap<String, String>()
        val handler = object : DefaultHandler() {
            private var channel = ""
            private var start = 0L
            private var stop = 0L
            private var title: String? = null
            private var text: StringBuilder? = null

            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                when (qName) {
                    "channel" -> channel = attributes.getValue("id").orEmpty().lowercase(Locale.ROOT)
                    "programme" -> {
                        channel = attributes.getValue("channel").orEmpty().lowercase(Locale.ROOT)
                        start = time(attributes.getValue("start")) ?: 0L
                        stop = time(attributes.getValue("stop")) ?: 0L
                        title = null
                    }
                    "display-name" -> text = StringBuilder()
                    "title" -> if (title == null) text = StringBuilder()
                }
            }

            override fun characters(ch: CharArray, offset: Int, length: Int) {
                text?.let { if (it.length < MAX_TITLE) it.append(ch, offset, length) }
            }

            override fun endElement(uri: String?, localName: String?, qName: String) {
                val value = text?.toString()?.trim()
                when (qName) {
                    "display-name" -> if (value != null) {
                        names.putIfAbsent(normalize(value.replace(COUNTRY_PREFIX, "")), channel)
                    }
                    "title" -> if (value != null) title = value.take(MAX_TITLE)
                    "programme" -> {
                        val name = title
                        // «No Data» è il riempitivo della guida per le ore senza programmi
                        if (!name.isNullOrEmpty() && name != "No Data" && stop > from && start < to) {
                            programmes.getOrPut(channel) { ArrayList() }.add(Programme(start, stop, name))
                        }
                    }
                }
                if (qName == "title" || qName == "display-name") text = null
            }
        }
        SAXParserFactory.newInstance().newSAXParser().parse(stream, handler)
        programmes.values.forEach { list -> list.sortBy { it.start } }
        return Guide(country, programmes, names)
    }

    private class Loaded(val country: String, val guide: Guide, val at: Long)

    @Volatile private var loaded: Loaded? = null
    @Volatile private var loading = false
    @Volatile private var failedAt = 0L

    private fun countryFor(context: Context): String {
        val code = RadioApi.countryCodeFor(AppLocale.wrap(context).resources.configuration.locales[0]).lowercase(Locale.ROOT)
        return if (code == "gb") "uk" else code
    }

    /** La guida se c'è (anche vecchia mentre si rinnova); altrimenti la scarica in sottofondo e [second] dice di riprovare. */
    @Synchronized
    fun current(context: Context): Pair<Guide?, Boolean> {
        val country = countryFor(context)
        val now = System.currentTimeMillis()
        val cached = loaded?.takeIf { it.country == country }
        if ((cached == null || now - cached.at >= CACHE_MS) && !loading && now - failedAt >= RETRY_MS) {
            loading = true
            Thread({ load(country) }, "TvGuide").start()
        }
        return cached?.guide to (cached == null && loading)
    }

    private fun load(country: String) {
        try {
            val connection = URL("$BASE_URL$country.xml.gz").openConnection() as HttpURLConnection
            connection.connectTimeout = 10_000
            connection.readTimeout = 30_000
            try {
                if (connection.responseCode >= 400) throw IOException("HTTP ${connection.responseCode}")
                // Il server comprime nel trasporto (lo scioglie HttpURLConnection) o dà il file già compresso
                val raw = PushbackInputStream(connection.inputStream, 2)
                val magic = ByteArray(2)
                val read = raw.read(magic)
                if (read > 0) raw.unread(magic, 0, read)
                val stream = if (read == 2 && magic[0] == 0x1f.toByte() && magic[1] == 0x8b.toByte()) GZIPInputStream(raw) else raw
                val now = System.currentTimeMillis()
                val guide = parse(Limited(stream), country, now - PAST_MS, now + AHEAD_MS)
                loaded = Loaded(country, guide, now)
                DiagnosticLog.i(TAG, "guide for $country: ${guide.channels} channels")
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            failedAt = System.currentTimeMillis()
            DiagnosticLog.w(TAG, "guide for $country not loaded: ${e.javaClass.simpleName}")
        } catch (e: OutOfMemoryError) {
            failedAt = System.currentTimeMillis()
            DiagnosticLog.w(TAG, "guide for $country too big")
        } finally {
            loading = false
        }
    }

    private class Limited(stream: InputStream) : FilterInputStream(stream) {
        private var total = 0L
        override fun read(): Int = super.read().also { if (it >= 0) count(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count(it) }
        private fun count(bytes: Int) {
            total += bytes
            if (total > MAX_BYTES) throw IOException("Guide too big")
        }
    }
}
