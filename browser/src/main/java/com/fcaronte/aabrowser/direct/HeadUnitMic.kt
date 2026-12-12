// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Il microfono che Android Auto chiede all'autoradio (Gemini, comandi vocali): CarWeb fa da autoradio, quindi lo dà il microfono
 * del telefono. 16 kHz mono a 16 bit in pezzi da 20 ms, ognuno con la sua ora in microsecondi, come il canale del microfono
 * di un'autoradio vera. Si apre e si chiude a richiesta di Android Auto (`MICROPHONE_REQUEST`).
 */
internal class HeadUnitMic(private val context: Context, private val sendChunk: (ByteArray) -> Unit) {
    @Volatile
    private var running = false
    private var thread: Thread? = null
    private var viaCar = false

    @SuppressLint("MissingPermission")
    @Synchronized
    fun start() {
        if (running) return
        // Con la modalità diretta e il microfono dell'auto acceso, Gemini sente l'auto (come un'autoradio vera)
        if (DirectMic.startRelay { pcm -> sendPcm(pcm) }) {
            viaCar = true
            running = true
            Log.i(TAG, "microphone open (the car's)")
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "microphone asked, but the phone permission is missing")
            return
        }
        val size = maxOf(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), CHUNK * 4)
        val record = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
        }.getOrNull()
        if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
            Log.w(TAG, "microphone asked, but the phone's one cannot be opened")
            record?.release()
            return
        }
        running = true
        thread = Thread({
            var sent = 0
            try {
                record.startRecording()
                val pcm = ByteArray(CHUNK)
                while (running) {
                    var got = 0
                    while (running && got < CHUNK) {
                        val n = record.read(pcm, got, CHUNK - got)
                        if (n <= 0) break
                        got += n
                    }
                    if (got < CHUNK) break
                    val out = ByteArray(8 + CHUNK)
                    val micros = System.nanoTime() / 1000
                    for (i in 0 until 8) out[i] = (micros shr (56 - 8 * i)).toByte()
                    System.arraycopy(pcm, 0, out, 8, CHUNK)
                    sendChunk(out)
                    sent++
                }
            } catch (error: Exception) {
                Log.w(TAG, "microphone stopped: ${error.javaClass.simpleName}")
            } finally {
                runCatching { record.stop() }
                record.release()
                Log.i(TAG, "microphone closed, $sent chunks sent")
            }
        }, "headunit-mic").also { it.start() }
        Log.i(TAG, "microphone open")
    }

    private fun sendPcm(pcm: ByteArray) {
        val out = ByteArray(8 + pcm.size)
        val micros = System.nanoTime() / 1000
        for (i in 0 until 8) out[i] = (micros shr (56 - 8 * i)).toByte()
        System.arraycopy(pcm, 0, out, 8, pcm.size)
        sendChunk(out)
    }

    @Synchronized
    fun stop() {
        if (viaCar) {
            viaCar = false
            DirectMic.stopRelay()
        }
        running = false
        thread = null
    }

    private companion object {
        const val TAG = "HeadUnitMic"
        const val RATE = 16000
        const val CHUNK = 640 // 20 ms
    }
}
