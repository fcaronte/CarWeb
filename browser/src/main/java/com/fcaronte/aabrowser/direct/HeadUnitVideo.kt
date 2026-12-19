// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import android.media.MediaCodec
import android.media.MediaFormat
import android.view.Surface
import com.fcaronte.aabrowser.utils.DiagnosticLog as Log

/** Il video H.264 che Android Auto manda a CarWeb-autoradio, decodificato sulla [surface] di una vista. */
internal class HeadUnitVideo(surface: Surface, width: Int, height: Int) {
    private val codec = MediaCodec.createDecoderByType(MIME).apply {
        configure(MediaFormat.createVideoFormat(MIME, width, height), surface, null, 0)
        start()
    }

    @Volatile
    private var running = true
    private var dropped = 0

    /** Fotogrammi disegnati dall'inizio, per la riga periodica nel registro (un blocco si vede da qui). */
    @Volatile
    var rendered = 0
        private set

    // I fotogrammi pronti vanno mostrati appena escono, anche quando non ne arrivano di nuovi (schermo fermo)
    private val output = Thread({
        val info = MediaCodec.BufferInfo()
        var shown = false
        while (running) {
            try {
                val index = codec.dequeueOutputBuffer(info, WAIT_US)
                if (index >= 0) {
                    codec.releaseOutputBuffer(index, true)
                    rendered++
                    if (!shown) {
                        shown = true
                        Log.i(TAG, "first frame on screen")
                    }
                }
            } catch (error: IllegalStateException) {
                if (running) Log.w(TAG, "decoder stopped: ${error.message}")
                break
            }
        }
    }, "headunit-video").apply { start() }

    /** [config]: i parametri del flusso (SPS/PPS), prima dei fotogrammi. */
    fun feed(data: ByteArray, offset: Int, length: Int, config: Boolean) {
        if (!running || length <= 0) return
        try {
            repeat(TRIES) {
                val index = codec.dequeueInputBuffer(WAIT_US)
                if (index >= 0) {
                    codec.getInputBuffer(index)?.apply { clear(); put(data, offset, length) }
                    codec.queueInputBuffer(
                        index, 0, length, System.nanoTime() / 1000,
                        if (config) MediaCodec.BUFFER_FLAG_CODEC_CONFIG else 0
                    )
                    return
                }
            }
            if (++dropped % 30 == 1) Log.w(TAG, "decoder busy: $dropped frames dropped")
        } catch (error: Exception) {
            Log.w(TAG, "frame refused: ${error.javaClass.simpleName} ${error.message}")
        }
    }

    fun release() {
        running = false
        runCatching { output.join(500) }
        runCatching { codec.stop() }
        runCatching { codec.release() }
    }

    private companion object {
        const val TAG = "HeadUnitVideo"
        const val MIME = "video/avc"
        const val WAIT_US = 10_000L
        const val TRIES = 20
    }
}
