// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import com.fcaronte.aabrowser.utils.DiagnosticLog as Log
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * L'audio che Android Auto manda alla sua «autoradio» ([HeadUnitSession]): PCM a 16 bit, un [AudioTrack] per canale.
 *
 * Non esce come musica: Android Auto cattura la musica e la voce del navigatore del telefono, e risuonandole così le
 * ricatturerebbe (eco). Esce con [usage], un uso che resta al telefono (sveglia, o accessibilità se si sceglie quella).
 * Non si chiede mai il focus audio: lo prendono le app che Android Auto fa suonare, e quando tacciono resta a chi l'aveva.
 */
internal class HeadUnitAudio(private val usage: Int) {
    private class Output(val rate: Int, val channels: Int) {
        // Circa un paio di secondi: se si resta indietro si butta il vecchio, il ritardo non cresce
        val queue = LinkedBlockingQueue<ByteArray>(50)

        @Volatile
        var running = true
    }

    private val outputs = HashMap<Int, Output>()

    @Volatile
    private var guidanceAt = 0L

    /** [guidance]: la voce del navigatore, sotto cui la musica si abbassa. Chiamare sempre dallo stesso thread. */
    fun play(channel: Int, rate: Int, channels: Int, guidance: Boolean, data: ByteArray, offset: Int, length: Int) {
        if (length <= 0) return
        if (guidance) guidanceAt = System.currentTimeMillis()
        val output = outputs.getOrPut(channel) {
            Log.i(TAG, "channel $channel: first sound, $rate Hz x$channels, usage $usage")
            Output(rate, channels).also { start(it, channel, ducks = !guidance) }
        }
        val chunk = data.copyOfRange(offset, offset + length)
        while (!output.queue.offer(chunk)) output.queue.poll()
    }

    fun release() {
        outputs.values.forEach { it.running = false }
        outputs.clear()
    }

    private fun start(output: Output, channel: Int, ducks: Boolean) {
        Thread({
            var track: AudioTrack? = null
            try {
                val mask = if (output.channels == 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
                val smallest = AudioTrack.getMinBufferSize(output.rate, mask, AudioFormat.ENCODING_PCM_16BIT)
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE) }
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder().setSampleRate(output.rate).setChannelMask(mask)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
                    )
                    // Un quinto di secondo
                    .setBufferSizeInBytes(maxOf(smallest * 2, output.rate * output.channels * 2 / 5))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                track.play()
                var volume = 1f
                while (output.running) {
                    val chunk = output.queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
                    val wanted = if (ducks && System.currentTimeMillis() - guidanceAt < DUCK_MS) DUCKED else 1f
                    if (wanted != volume) {
                        volume = wanted
                        track.setVolume(volume)
                    }
                    track.write(chunk, 0, chunk.size)
                }
            } catch (error: Exception) {
                Log.w(TAG, "channel $channel: ${error.javaClass.simpleName} ${error.message}")
            } finally {
                runCatching { track?.release() }
            }
        }, "headunit-audio-$channel").start()
    }

    private companion object {
        const val TAG = "HeadUnitAudio"
        const val DUCK_MS = 800L
        const val DUCKED = 0.3f
    }
}
