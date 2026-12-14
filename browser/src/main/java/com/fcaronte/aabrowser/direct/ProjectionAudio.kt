// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log

/**
 * L'audio per l'autoradio SENZA Shizuku: la condivisione dello schermo di Android (MediaProjection) con la cattura dell'audio
 * di riproduzione. L'utente dà il consenso sul telefono a ogni collegamento (Android 14+ non lo ricorda), scegliendo «Tutto lo
 * schermo» perché valga per tutte le app ([DirectProjectionActivity]). Limiti di Android: si catturano solo musica, video e
 * giochi (non la voce del navigatore) e il suono esce anche dall'altoparlante del telefono.
 */
object ProjectionAudio {
    private const val TAG = "ProjectionAudio"

    private var pendingCode = 0
    private var pendingData: Intent? = null

    @Volatile
    private var projection: MediaProjection? = null

    /** Il consenso dato dall'utente, in attesa che parta il servizio in primo piano (il token si usa dopo `startForeground`). */
    @Synchronized
    fun setConsent(resultCode: Int, data: Intent) {
        pendingCode = resultCode
        pendingData = data
    }

    @Synchronized
    fun hasConsent(): Boolean = pendingData != null

    @Synchronized
    fun isActive(): Boolean = projection != null

    /** La proiezione già concessa, per riusarla altrove (il mirroring senza Shizuku di Altre App): niente nuovo consenso. */
    @Synchronized
    fun projection(): MediaProjection? = projection

    // Quanti servizi la stanno usando (modalità diretta, mirroring di Altre App): si chiude solo quando l'ultimo
    // la lascia, così uno dei due non la toglie da sotto i piedi all'altro se la condividono
    private var refCount = 0

    @Synchronized
    fun acquire() {
        refCount++
    }

    /** Il chiamante non la usa più: la proiezione si chiude davvero solo se nessun altro la sta ancora usando. */
    @Synchronized
    fun releaseRef() {
        refCount = (refCount - 1).coerceAtLeast(0)
        if (refCount == 0) release()
    }

    /** Chiamata dal servizio DOPO `startForeground` con il tipo mediaProjection: prende la proiezione dal consenso. */
    @Synchronized
    fun adopt(context: Context) {
        val data = pendingData ?: return
        val code = pendingCode
        pendingData = null
        volumeContext = context.applicationContext
        main.removeCallbacks(giveBack)
        try {
            val manager = context.getSystemService(MediaProjectionManager::class.java)
            val created = manager.getMediaProjection(code, data) ?: return
            // Android 14+: la richiesta di richiamo va registrata prima di usare la proiezione
            created.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    Log.i(TAG, "the screen sharing was stopped")
                    synchronized(this@ProjectionAudio) {
                        if (projection === created) {
                            projection = null
                            refCount = 0
                            restorePhoneVolume()
                        }
                    }
                }
            }, Handler(Looper.getMainLooper()))
            projection = created
            Log.i(TAG, "screen sharing consent taken: audio of the apps can be captured")
            lowerPhoneVolume(context)
        } catch (error: Exception) {
            Log.w(TAG, "cannot take the screen sharing: ${error.javaClass.simpleName} ${error.message}")
        }
    }

    // Il contesto dell'ultimo adopt(), per ridare il volume quando la proiezione finisce (onStop o release())
    private var volumeContext: Context? = null

    // Il volume di prima, da ridare quando ci si disconnette; null se non l'abbiamo mai toccato
    private var savedVolume: Int? = null

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val giveBack = Runnable { synchronized(this) { setBackVolume() } }

    /** La pausa passa per la pagina: il volume si ridà quando ha avuto il tempo di fermarsi. */
    private const val PAUSE_BEFORE_VOLUME_MS = 700L

    /**
     * Abbassa il volume della musica del telefono, come sostituto (grezzo: vale per tutto il telefono, non solo per l'app
     * catturata) del non poterlo zittire con questa strada. Non si sa ancora se l'auto senta meno anche lei: la condivisione
     * dello schermo cattura il suono delle app, ma se lo fa prima o dopo il volume del telefono non è stato provato.
     */
    private fun lowerPhoneVolume(context: Context) {
        val percent = com.fcaronte.aabrowser.settings.AppSettings.directPhoneVolumePercent.value
        if (percent >= 100) return
        try {
            val manager = context.getSystemService(AudioManager::class.java) ?: return
            val current = manager.getStreamVolume(AudioManager.STREAM_MUSIC)
            val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val target = (max * percent / 100).coerceIn(0, max)
            if (current <= target) return // già più basso (l'utente l'ha abbassato lui): non si alza
            savedVolume = current
            manager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
            Log.i(TAG, "phone volume lowered: $current -> $target (of $max)")
        } catch (error: Exception) {
            Log.w(TAG, "cannot lower the phone volume: ${error.javaClass.simpleName}")
        }
    }

    /**
     * Ridà il volume di prima, se l'avevamo abbassato noi. Senza più un'auto, una pagina di CarWeb che intanto suonava (muta, col
     * volume abbassato) si metteva a suonare dal telefono in standby (registro del 12/12/2026): prima la si mette in pausa.
     */
    private fun restorePhoneVolume() {
        if (savedVolume == null) return
        main.removeCallbacks(giveBack)
        if (!DirectState.active.value && !com.fcaronte.aabrowser.voice.ResumeGate.carConnected &&
            com.fcaronte.aabrowser.mediaservice.CarMediaService.isBrowserPlaying()
        ) {
            Log.i(TAG, "no car any more: pausing before the phone volume comes back")
            // Questa pausa non è dell'utente: il punto di ripresa resta
            DirectState.endedAt = android.os.SystemClock.elapsedRealtime()
            main.post {
                com.fcaronte.aabrowser.mediaservice.CarMediaService.sendPlayerCommand(com.fcaronte.aabrowser.voice.VoiceCommands.PlayerAction.PAUSE)
            }
            main.postDelayed(giveBack, PAUSE_BEFORE_VOLUME_MS)
        } else {
            setBackVolume()
        }
    }

    private fun setBackVolume() {
        val saved = savedVolume ?: return
        savedVolume = null
        val context = volumeContext ?: return
        try {
            context.getSystemService(AudioManager::class.java)?.setStreamVolume(AudioManager.STREAM_MUSIC, saved, 0)
            Log.i(TAG, "phone volume restored: $saved")
        } catch (error: Exception) {
            Log.w(TAG, "cannot restore the phone volume: ${error.javaClass.simpleName}")
        }
    }

    @Synchronized
    fun release() {
        pendingData = null
        refCount = 0
        runCatching { projection?.stop() }
        projection = null
        restorePhoneVolume()
    }

    /**
     * Il suono di musica, video e giochi come PCM a 16 bit ([rate] Hz, [channels] canali) nel lato di lettura di un tubo; null se
     * non si può (nessuna proiezione, il tipo di audio non è catturabile, errore di sistema). Un filo legge e scrive finché il
     * tubo si chiude.
     */
    @android.annotation.SuppressLint("MissingPermission") // RECORD_AUDIO: già chiesto per i comandi vocali; senza, il sistema rifiuta qui e si registra
    fun capture(kind: Int, rate: Int, channels: Int): ParcelFileDescriptor? {
        // Catturare l'audio delle app esiste da Android 10
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val active = projection
        if (active == null) {
            Log.i(TAG, "no screen sharing: no audio")
            return null
        }
        if (kind != 0) {
            Log.i(TAG, "stream $kind (navigation voice) cannot be captured without Shizuku")
            return null
        }
        return try {
            val config = AudioPlaybackCaptureConfiguration.Builder(active)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val mask = if (channels >= 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
            val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(mask).build()
            val minimum = AudioRecord.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(rate * channels / 5)
            val record = AudioRecord.Builder().setAudioPlaybackCaptureConfig(config).setAudioFormat(format).setBufferSizeInBytes(minimum * 4).build()
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                Log.w(TAG, "AudioRecord not initialised")
                return null
            }
            val pipe = ParcelFileDescriptor.createPipe()
            val reading = pipe[0]
            val writing = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
            record.startRecording()
            Thread({
                val buffer = ByteArray(rate * channels * 2 / 50)
                try {
                    while (true) {
                        val read = record.read(buffer, 0, buffer.size)
                        if (read < 0) break
                        if (read > 0) writing.write(buffer, 0, read)
                    }
                } catch (_: Exception) {
                    // il tubo si è chiuso: la sessione è finita
                } finally {
                    runCatching { record.stop() }
                    record.release()
                    runCatching { writing.close() }
                }
            }, "carweb-projection-audio").start()
            Log.i(TAG, "capture $kind running (${rate} Hz, $channels ch)")
            reading
        } catch (error: Exception) {
            Log.w(TAG, "capture failed: ${error.javaClass.simpleName} ${error.message}")
            null
        }
    }
}
