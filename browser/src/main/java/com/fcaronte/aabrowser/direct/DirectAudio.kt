package com.fcaronte.aabrowser.direct

import android.content.Context
import android.os.ParcelFileDescriptor
import com.fcaronte.aabrowser.smartphone.ShizukuAppBridge
import com.fcaronte.aabrowser.smartphone.ShizukuManager
import android.util.Log
import net.prototux.aare.aap.channels.AudioChannel
import java.io.InputStream
import kotlin.math.abs

/**
 * L'audio delle app verso l'autoradio (modalità diretta, tappa M4). Con Shizuku il servizio della shell registra una politica
 * audio (vedi VirtualDisplayService.startAudioCapture): l'audio di tutte le app, non solo di CarWeb, esce dall'altoparlante del
 * telefono e arriva come PCM; da qui parte sul canale audio del protocollo. La voce del navigatore (se l'autoradio ha il canale)
 * viaggia a parte, come in Android Auto. Senza Shizuku non c'è audio: è un limite dichiarato, non un errore.
 *
 * Il canale dell'autoradio si apre solo mentre c'è suono e si chiude dopo qualche secondo di silenzio (come fa Android Auto per
 * le indicazioni): un canale aperto senza suono può far tacere la radio dell'auto.
 */
internal class DirectAudio(private val context: Context, private val onSound: (Boolean) -> Unit = {}) {
    private class Feed(val kind: Int, val channel: AudioChannel, val rate: Int, val channels: Int) {
        @Volatile
        var running = true
        var pipe: ParcelFileDescriptor? = null
    }

    private val feeds = HashMap<Int, Feed>()

    // L'ultima richiesta per canale, anche quella rifiutata (niente Shizuku, niente condivisione dello schermo): quando una
    // delle due arriva DOPO che il canale si è già aperto (il caso del 29/11/2026: «Attiva l'audio» della notifica mentre
    // l'autoradio è già collegata), retry() la ritenta senza dover ricollegare tutta la sessione
    private data class Pending(val channel: AudioChannel, val rate: Int, val channels: Int)
    private val lastRequest = HashMap<Int, Pending>()

    /** Chiamato dal canale quando l'autoradio dice com'è fatto l'audio ([rate] Hz, [channels] canali, 16 bit). */
    @Synchronized
    fun start(kind: Int, channel: AudioChannel, rate: Int, channels: Int) {
        lastRequest[kind] = Pending(channel, rate, channels)
        val shizuku = ShizukuManager.status(context) == ShizukuManager.Status.READY
        if (!shizuku && !ProjectionAudio.isActive()) {
            Log.i(TAG, "no audio: Shizuku is not ready (${ShizukuManager.status(context)}) and there is no screen sharing")
            return
        }
        stop(kind)
        Log.i(TAG, "capture $kind requested ($rate Hz, $channels ch, ${if (shizuku) "Shizuku" else "screen sharing"})")
        val feed = Feed(kind, channel, rate, channels)
        feeds[kind] = feed
        val onPipe = { pipe: ParcelFileDescriptor? ->
            if (pipe == null || !feed.running) {
                Log.i(TAG, if (shizuku) "no audio: the system refused the audio policy" else "no audio from the screen sharing for stream $kind")
                pipe?.close()
            } else {
                feed.pipe = pipe
                Log.i(TAG, "capture $kind running: the app's sound now goes to the head unit")
                Thread({ pump(feed, ParcelFileDescriptor.AutoCloseInputStream(pipe)) }, "carweb-direct-audio-$kind").start()
            }
        }
        if (shizuku) ShizukuAppBridge.startAudioCapture(context, kind, rate, channels) { onPipe(it) }
        else onPipe(ProjectionAudio.capture(kind, rate, channels))
    }

    @Synchronized
    fun stop(kind: Int) {
        val feed = feeds.remove(kind) ?: return
        feed.running = false
        runCatching { feed.pipe?.close() }
        if (ShizukuManager.status(context) == ShizukuManager.Status.READY) ShizukuAppBridge.stopAudioCapture(context, kind)
    }

    @Synchronized
    fun stopAll() {
        for (kind in feeds.keys.toList()) stop(kind)
        lastRequest.clear()
    }

    /**
     * Ritenta i canali già aperti ma senza audio (richiesti prima che Shizuku o la condivisione dello schermo fossero pronti):
     * da chiamare quando una delle due arriva, senza dover ricollegare la sessione. Chi ha già l'audio non è toccato.
     */
    @Synchronized
    fun retry() {
        for ((kind, pending) in lastRequest.toMap()) {
            if (!feeds.containsKey(kind)) start(kind, pending.channel, pending.rate, pending.channels)
        }
    }

    private fun pump(feed: Feed, input: InputStream) {
        val chunk = feed.rate * feed.channels * 2 / 50 // 20 ms
        val data = ByteArray(chunk)
        val startedAt = System.nanoTime()
        var open = false
        var lastSound = 0L
        val lane = DirectDelay.Lane()
        try {
            while (feed.running) {
                var filled = 0
                while (filled < chunk) {
                    val read = input.read(data, filled, chunk - filled)
                    if (read < 0) return
                    filled += read
                }
                val now = System.nanoTime()
                // Ritardo del suono rispetto all'immagine (impostazione): i pacchetti partono in ordine, spostati di [delay] ms
                val delay = com.fcaronte.aabrowser.settings.AppSettings.directAvOffsetMs.value.coerceAtLeast(0).toLong()
                if (hasSound(data, chunk)) {
                    lastSound = now
                    if (!open) {
                        onSound(true)
                        feed.channel.startPlayback()
                        open = true
                        Log.i(TAG, "sound on stream ${feed.kind}: channel opened")
                    }
                } else if (open && now - lastSound > SILENCE_NS) {
                    feed.channel.stopPlayback()
                    onSound(false)
                    open = false
                    Log.i(TAG, "silence on stream ${feed.kind}: channel closed")
                }
                if (open) {
                    val buffer = ByteArray(HEADROOM + chunk)
                    System.arraycopy(data, 0, buffer, HEADROOM, chunk)
                    // Stessa base dei tempi del video (orologio monotono), così l'autoradio può sincronizzarli
                    val stamp = now / 1000
                    if (delay > 0 || lane.lastReleaseNs > now) DirectDelay.run(lane, delay) { feed.channel.sendPcm(buffer, HEADROOM, chunk, stamp) }
                    else feed.channel.sendPcm(buffer, HEADROOM, chunk, stamp)
                }
            }
        } catch (_: Exception) {
        } finally {
            if (open) runCatching { feed.channel.stopPlayback(); onSound(false) }
        }
    }

    /** Qualcosa sopra il rumore di fondo (campioni a 16 bit little-endian). */
    private fun hasSound(data: ByteArray, length: Int): Boolean {
        var i = 0
        while (i + 1 < length) {
            val sample = (data[i].toInt() and 0xFF) or (data[i + 1].toInt() shl 8)
            if (abs(sample.toShort().toInt()) > SOUND_THRESHOLD) return true
            i += 2
        }
        return false
    }

    companion object {
        private const val TAG = "DirectAudio"
        private const val HEADROOM = 10
        private const val SOUND_THRESHOLD = 12
        private const val SILENCE_NS = 3_000_000_000L
    }
}
