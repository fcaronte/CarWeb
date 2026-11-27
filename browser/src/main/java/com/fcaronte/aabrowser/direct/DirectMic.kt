// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.os.ParcelFileDescriptor
import android.speech.RecognizerIntent
import net.prototux.aare.aap.channels.MicrophoneChannel
import java.io.FileOutputStream

/**
 * Microfono dell'autoradio in modalità diretta: l'audio PCM che l'auto manda sul canale del microfono diventa la
 * sorgente del riconoscimento vocale (EXTRA_AUDIO_SOURCE, Android 13+). Senza modalità diretta, senza il canale o
 * sotto Android 13 non cambia niente: si usa il microfono del telefono. Mai audio su disco né nel registro.
 */
object DirectMic {
    private const val TAG = "DirectMic"

    @Volatile private var channel: MicrophoneChannel? = null
    @Volatile private var sink: FileOutputStream? = null
    @Volatile private var rate = 16000
    @Volatile private var channels = 1

    internal fun attach(mic: MicrophoneChannel) {
        channel = mic
        mic.config?.let { rate = it.samplingRate; channels = it.numberOfChannels.coerceAtLeast(1) }
    }

    internal fun detach() {
        closeSink()
        micOpen = false
        channel = null
    }

    internal fun onData(data: ByteArray, offset: Int, length: Int) {
        val out = sink ?: return
        try {
            out.write(data, offset, length)
        } catch (_: Exception) {
            stop()
        }
    }

    val available: Boolean get() = Build.VERSION.SDK_INT >= 33 && channel != null

    /**
     * Apre il microfono dell'auto e mette nell'[intent] la sorgente audio. Restituisce false (intent intatto) se
     * non è possibile: chi chiama ascolta con il microfono del telefono.
     */
    fun start(intent: Intent): Boolean {
        val mic = channel ?: return false
        if (Build.VERSION.SDK_INT < 33) return false
        return try {
            // Niente chiusura del microfono prima di riaprirlo: l'autoradio (Ford SYNC 3) si bloccava con apri/chiudi ravvicinati
            closeSink()
            closeTask?.let { main.removeCallbacks(it) }
            closeTask = null
            val pipe = ParcelFileDescriptor.createPipe()
            sink = FileOutputStream(pipe[1].fileDescriptor)
            sinkFd = pipe[1]
            intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
            intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, channels)
            intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)
            intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, rate)
            if (!micOpen) {
                mic.openMic()
                micOpen = true
                openedAt = SystemClock.elapsedRealtime()
            }
            Log.i(TAG, "car microphone requested ($rate Hz, $channels ch)")
            true
        } catch (e: Exception) {
            Log.w(TAG, "car microphone not available: ${e.javaClass.simpleName}")
            closeSink()
            false
        }
    }

    @Volatile private var sinkFd: ParcelFileDescriptor? = null

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var micOpen = false
    private var openedAt = 0L
    private var closeTask: Runnable? = null
    private const val MIN_OPEN_MS = 1500L

    private fun closeSink() {
        sink = null
        runCatching { sinkFd?.close() }
        sinkFd = null
    }

    /** Smette di mandare audio e chiude il microfono dell'auto, mai prima di [MIN_OPEN_MS] dall'apertura. */
    fun stop() {
        closeSink()
        if (!micOpen) return
        closeTask?.let { main.removeCallbacks(it) }
        val wait = (openedAt + MIN_OPEN_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        val task = Runnable {
            closeTask = null
            if (sink == null && micOpen) {
                micOpen = false
                runCatching { channel?.closeMic() }
                Log.i(TAG, "car microphone closed")
            }
        }
        closeTask = task
        main.postDelayed(task, wait)
    }
}
