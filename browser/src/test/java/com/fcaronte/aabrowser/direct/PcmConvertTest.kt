package com.fcaronte.aabrowser.direct

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PcmConvertTest {
    private fun pcm(vararg samples: Int) = ByteArray(samples.size * 2).also {
        samples.forEachIndexed { i, s -> it[i * 2] = s.toByte(); it[i * 2 + 1] = (s shr 8).toByte() }
    }

    @Test
    fun sameFormatIsCopied() {
        val data = pcm(1, -2, 3, -4)
        assertArrayEquals(data, PcmConvert.convert(data, 0, data.size, 48000, 2, 48000, 2))
    }

    @Test
    fun monoToStereoAtTripleRate() {
        val data = pcm(0, 300)
        val out = PcmConvert.convert(data, 0, data.size, 16000, 1, 48000, 2)
        assertArrayEquals(pcm(0, 0, 100, 100, 200, 200, 300, 300, 300, 300, 300, 300), out)
    }

    @Test
    fun stereoToMonoAtThirdRate() {
        val data = pcm(100, 200, 0, 0, 0, 0, -100, -300, 0, 0, 0, 0)
        val out = PcmConvert.convert(data, 0, data.size, 48000, 2, 16000, 1)
        assertArrayEquals(pcm(150, -200), out)
        assertEquals(4, out.size)
    }
}
