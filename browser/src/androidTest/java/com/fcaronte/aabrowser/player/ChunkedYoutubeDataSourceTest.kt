package com.fcaronte.aabrowser.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChunkedYoutubeDataSourceTest {
    @Test
    fun readsAcrossChunksAndReportsTotalLength() {
        val factory = FakeFactory("abcdefghij")
        val source = ChunkedYoutubeDataSource.Factory(factory, 4).createDataSource()

        assertEquals(10L, source.open(DataSpec(Uri.parse("https://example.test/video"))))
        assertEquals("abcdefghij", readAll(source))
        source.close()

        assertEquals(listOf(0L, 4L, 8L), factory.positions)
    }

    @Test
    fun honorsSeekAndExplicitLength() {
        val factory = FakeFactory("abcdefghij")
        val source = ChunkedYoutubeDataSource.Factory(factory, 4).createDataSource()

        assertEquals(4L, source.open(DataSpec(Uri.parse("https://example.test/video"), 3L, 4L)))
        assertEquals("defg", readAll(source))
        source.close()

        assertEquals(listOf(3L), factory.positions)
    }

    private fun readAll(source: DataSource): String {
        val output = StringBuilder()
        val buffer = ByteArray(3)
        while (true) {
            val count = source.read(buffer, 0, buffer.size)
            if (count == C.RESULT_END_OF_INPUT) break
            assertTrue(count > 0)
            output.append(String(buffer, 0, count))
        }
        return output.toString()
    }

    private class FakeFactory(private val content: String) : DataSource.Factory {
        val positions = mutableListOf<Long>()

        override fun createDataSource(): DataSource = FakeDataSource(content, positions)
    }

    private class FakeDataSource(
        private val content: String,
        private val positions: MutableList<Long>,
    ) : DataSource {
        private var position = 0
        private var end = 0
        private var uri: Uri? = null

        override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) = Unit

        override fun open(dataSpec: DataSpec): Long {
            uri = dataSpec.uri
            position = dataSpec.position.toInt()
            val requestedEnd = if (dataSpec.length == C.LENGTH_UNSET.toLong()) content.length else position + dataSpec.length.toInt()
            end = minOf(content.length, requestedEnd)
            positions += position.toLong()
            return (end - position).toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position >= end) return C.RESULT_END_OF_INPUT
            val count = minOf(length, end - position)
            content.toByteArray().copyInto(buffer, offset, position, position + count)
            position += count
            return count
        }

        override fun getUri(): Uri? = uri

        override fun getResponseHeaders(): Map<String, List<String>> =
            mapOf("Content-Range" to listOf("bytes 0-${content.length - 1}/${content.length}"))

        override fun close() = Unit
    }
}
