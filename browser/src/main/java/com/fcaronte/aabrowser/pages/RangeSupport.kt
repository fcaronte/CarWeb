package com.fcaronte.aabrowser.pages

import java.io.FilterInputStream
import java.io.InputStream

// Range delle richieste dei file serviti all'app (LocalPlayer): lettura dell'intestazione e flusso fermo alla fine del range

// "bytes=START-END", "bytes=START-" oppure "bytes=-ULTIMI"; null se assente o non valido (si risponde col file intero)
internal fun parseByteRange(header: String?, length: Long): LongRange? {
    if (header == null || length <= 0 || !header.startsWith("bytes=")) return null
    val spec = header.removePrefix("bytes=").substringBefore(',').trim()
    val startText = spec.substringBefore('-').trim()
    val endText = spec.substringAfter('-', "").trim()
    val range = if (startText.isEmpty()) {
        val suffix = endText.toLongOrNull() ?: return null
        (length - suffix).coerceAtLeast(0) until length
    } else {
        val start = startText.toLongOrNull() ?: return null
        val end = endText.toLongOrNull()?.coerceAtMost(length - 1) ?: (length - 1)
        start..end
    }
    return range.takeIf { it.first in 0 until length && it.last >= it.first }
}

/**
 * Il file dall'inizio, fermo alla fine del range ([end] escluso; null = dimensione sconosciuta).
 * available() è ciò che resta fino a [end]: la WebView lo legge come dimensione del file per controllare
 * il range e calcolare il Content-Length (è un int: oltre 2 GB non si può andare). skip() salta al massimo
 * Int.MAX_VALUE byte per volta perché la WebView ne legge il risultato come int (ripete finché serve).
 */
internal class RangeInputStream(input: InputStream, private val end: Long?) : FilterInputStream(input) {
    private var position = 0L

    private fun remaining(): Long = if (end == null) Long.MAX_VALUE else end - position

    override fun read(): Int {
        if (remaining() <= 0) return -1
        val value = super.read()
        if (value >= 0) position++
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (remaining() <= 0) return -1
        val read = super.read(buffer, offset, minOf(length.toLong(), remaining()).toInt())
        if (read > 0) position += read
        return read
    }

    override fun skip(count: Long): Long {
        val allowed = minOf(count, remaining(), Int.MAX_VALUE.toLong())
        if (allowed <= 0) return 0
        val skipped = super.skip(allowed)
        if (skipped > 0) position += skipped
        return skipped
    }

    override fun available(): Int =
        if (end == null) super.available() else remaining().coerceIn(0, Int.MAX_VALUE.toLong()).toInt()

    override fun markSupported(): Boolean = false
}
