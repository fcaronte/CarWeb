package com.fcaronte.aabrowser.pages

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RangeSupportTest {
    @Test
    fun `a closed range, an open range and a suffix`() {
        assertEquals(0L..99L, parseByteRange("bytes=0-99", 1000))
        assertEquals(500L..999L, parseByteRange("bytes=500-", 1000))
        assertEquals(900L..999L, parseByteRange("bytes=-100", 1000))
    }

    @Test
    fun `the end is cut at the file size and only the first range counts`() {
        assertEquals(10L..999L, parseByteRange("bytes=10-5000", 1000))
        assertEquals(0L..9L, parseByteRange("bytes=0-9,20-29", 1000))
    }

    @Test
    fun `a suffix longer than the file is the whole file`() {
        assertEquals(0L..999L, parseByteRange("bytes=-5000", 1000))
    }

    @Test
    fun `missing, wrong or impossible ranges give null`() {
        assertNull(parseByteRange(null, 1000))
        assertNull(parseByteRange("items=0-9", 1000))
        assertNull(parseByteRange("bytes=abc-9", 1000))
        assertNull(parseByteRange("bytes=-abc", 1000))
        assertNull(parseByteRange("bytes=1000-", 1000))
        assertNull(parseByteRange("bytes=50-10", 1000))
        assertNull(parseByteRange("bytes=0-9", 0))
        assertNull(parseByteRange("bytes=-0", 1000))
    }

    @Test
    fun `the stream stops at the end of the range and reports what is left`() {
        val input = RangeInputStream(ByteArrayInputStream(ByteArray(100) { it.toByte() }), 10L)
        assertEquals(10, input.available())
        val buffer = ByteArray(50)
        assertEquals(10, input.read(buffer, 0, 50))
        assertEquals(-1, input.read(buffer, 0, 50))
        assertEquals(-1, input.read())
        assertEquals(0, input.available())
    }

    @Test
    fun `skip never goes past the end`() {
        val input = RangeInputStream(ByteArrayInputStream(ByteArray(100)), 30L)
        assertEquals(30L, input.skip(1000))
        assertEquals(0L, input.skip(10))
        assertEquals(-1, input.read())
    }

    @Test
    fun `an unknown end reads to the end of the file`() {
        val input = RangeInputStream(ByteArrayInputStream(ByteArray(7)), null)
        assertEquals(7, input.readBytes().size)
    }
}
