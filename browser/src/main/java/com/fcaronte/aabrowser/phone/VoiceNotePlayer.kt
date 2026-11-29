// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.phone

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import com.fcaronte.aabrowser.smartphone.ShizukuAppBridge
import android.util.Log
import com.fcaronte.aabrowser.utils.AppLog

/**
 * Ascolta i vocali di WhatsApp. La notifica non porta l'audio: il file sta nella cartella "WhatsApp Voice Notes",
 * che l'app non può leggere ma la shell di Shizuku sì ([ShizukuAppBridge.openVoiceNote]). Il file può arrivare
 * qualche secondo dopo la notifica: si riprova per ~8 s. Mai nome del file né contenuto nel registro.
 */
object VoiceNotePlayer {
    private const val TAG = "VoiceNotePlayer"
    private const val RETRIES = 8
    private const val RETRY_MS = 1000L
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var generation = 0

    @Volatile
    var playing = false
        private set

    enum class Result { PLAYING, NOT_FOUND, FAILED }

    /** Riproduce il vocale della conversazione; [onResult] sul thread principale (una volta, all'avvio o al fallimento). */
    fun play(context: Context, conversation: MessageStore.Conversation, messageTime: Long? = null, onResult: (Result) -> Unit = {}) {
        val app = context.applicationContext
        stop()
        val id = ++generation
        // L'ora del messaggio (quello toccato, o l'ultimo): la shell sceglie il file più vicino a quell'ora
        val since = messageTime ?: conversation.messages.lastOrNull()?.time ?: System.currentTimeMillis()
        Log.i(TAG, "voice note: looking for the file")
        // Il messaggio vocale finto delle Impostazioni (Prova): legge una registrazione di prova (Download/voice_message_test.m4a)
        // con lo stesso percorso di quelli veri (Shizuku + lettore), senza cercare in WhatsApp
        val pkg = if (conversation.key == "test") "carweb.test" else conversation.app
        attempt(app, pkg, since, id, 0, onResult)
    }

    private fun attempt(app: Context, pkg: String, since: Long, id: Int, n: Int, onResult: (Result) -> Unit) {
        ShizukuAppBridge.openVoiceNote(app, pkg, since) { file ->
            if (id != generation) {
                runCatching { file?.close() }
                return@openVoiceNote
            }
            if (file != null) {
                Log.i(TAG, "voice note: file opened, playing")
                start(app, file, id, onResult)
            } else if (n < RETRIES) {
                main.postDelayed({ if (id == generation) attempt(app, pkg, since, id, n + 1, onResult) }, RETRY_MS)
            } else {
                Log.i(TAG, "voice note: file not found after ${RETRIES} tries (Shizuku ready? folder name?)")
                onResult(Result.NOT_FOUND)
            }
        }
    }

    private fun start(app: Context, file: ParcelFileDescriptor, id: Int, onResult: (Result) -> Unit) {
        try {
            val p = MediaPlayer()
            p.setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            p.setDataSource(file.fileDescriptor)
            p.setOnCompletionListener { if (id == generation) stop() }
            p.setOnErrorListener { _, _, _ -> if (id == generation) stop(); true }
            p.prepare()
            p.start()
            player = p
            playing = true
            SpeechDucking.begin(app)
            onResult(Result.PLAYING)
        } catch (e: Exception) {
            AppLog.e(TAG, "voice note playback failed", e)
            stop()
            onResult(Result.FAILED)
        } finally {
            runCatching { file.close() }
        }
    }

    fun stop() {
        generation++
        if (playing) SpeechDucking.end()
        playing = false
        player?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        player = null
    }
}
