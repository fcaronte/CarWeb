// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

/** PCM a 16 bit little-endian da un formato all'altro (frequenza e 1 o 2 canali), per interpolazione lineare. Senza Android. */
internal object PcmConvert {
    fun convert(data: ByteArray, offset: Int, length: Int, rate: Int, channels: Int, toRate: Int, toChannels: Int): ByteArray {
        if (rate == toRate && channels == toChannels) return data.copyOfRange(offset, offset + length)
        val frames = length / (2 * channels)
        if (frames == 0) return ByteArray(0)
        val outFrames = (frames.toLong() * toRate / rate).toInt()
        val out = ByteArray(outFrames * 2 * toChannels)

        fun sample(frame: Int, channel: Int): Int {
            val i = offset + (frame * channels + channel) * 2
            return ((data[i].toInt() and 0xFF) or (data[i + 1].toInt() shl 8)).toShort().toInt()
        }
        // Un campione del canale d'uscita: stereo -> mono è la media, mono -> stereo si ripete
        fun value(frame: Int, channel: Int): Int = when {
            channels == toChannels -> sample(frame, channel)
            channels == 2 -> (sample(frame, 0) + sample(frame, 1)) / 2
            else -> sample(frame, 0)
        }
        for (f in 0 until outFrames) {
            val at = f.toDouble() * rate / toRate
            val first = at.toInt().coerceAtMost(frames - 1)
            val next = (first + 1).coerceAtMost(frames - 1)
            val part = at - first
            for (c in 0 until toChannels) {
                val v = (value(first, c) + (value(next, c) - value(first, c)) * part).toInt()
                val i = (f * toChannels + c) * 2
                out[i] = v.toByte()
                out[i + 1] = (v shr 8).toByte()
            }
        }
        return out
    }
}
