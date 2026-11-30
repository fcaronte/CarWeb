package com.fcaronte.aabrowser.phone

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Legge a voce un messaggio. La sintesi è quella di Android; l'audio esce come la voce di un navigatore (si abbassa la musica, e
 * con Shizuku viaggia sul canale della navigazione dell'auto). **Senza Shizuku** quel canale non si può catturare affatto
 * (limite di Android sulla condivisione dello schermo, `ProjectionAudio`: solo musica/video/giochi): la voce esce invece come
 * `USAGE_MEDIA`, così la condivisione dello schermo la cattura e si sente in auto anche senza Shizuku (29/11/2026, richiesta
 * dell'utente). Dal thread principale.
 */
object MessageSpeaker {
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null
    private var pendingDone: (() -> Unit)? = null
    private val doneCallbacks = HashMap<String, () -> Unit>()
    private var counter = 0
    // Le frasi che stanno parlando (una nuova sostituisce la vecchia): finché ce n'è una l'audio degli altri resta abbassato
    private val speaking = HashSet<String>()
    private var appContext: Context? = null

    /** Dice [text]; [onDone] parte (sul thread principale) quando ha finito o se non si può parlare. */
    fun speak(context: Context, text: String, onDone: (() -> Unit)? = null) {
        val app = context.applicationContext
        appContext = app
        main.post {
            val engine = tts
            if (engine != null && ready) {
                say(engine, text, onDone)
                return@post
            }
            pending = text
            pendingDone = onDone
            if (engine == null) {
                tts = TextToSpeech(app) { status ->
                    ready = status == TextToSpeech.SUCCESS
                    val created = tts
                    if (ready && created != null) {
                        created.language = Locale.getDefault()
                        created.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {}
                            override fun onDone(utteranceId: String?) = finished(utteranceId)
                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) = finished(utteranceId)
                        })
                        // Con Shizuku il canale di navigazione è catturabile (voce separata dalla musica); senza, solo
                        // USAGE_MEDIA arriva in auto (ProjectionAudio cattura solo musica/video/giochi)
                        val shizukuReady = com.fcaronte.aabrowser.smartphone.ShizukuManager.status(app) ==
                            com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.READY
                        created.setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(if (shizukuReady) AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE else AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
                        )
                        pending?.let { say(created, it, pendingDone) }
                        pending = null
                        pendingDone = null
                    } else {
                        pendingDone?.let { done -> main.post { done() } }
                        pending = null
                        pendingDone = null
                    }
                }
            }
        }
    }

    private fun say(engine: TextToSpeech, text: String, onDone: (() -> Unit)?) {
        val id = "carweb-message-${counter++}"
        if (onDone != null) doneCallbacks[id] = onDone
        speaking.clear()
        speaking.add(id)
        appContext?.let { SpeechDucking.begin(it) }
        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) finished(id)
    }

    private fun finished(id: String?) {
        main.post {
            id?.let { speaking.remove(it) }
            if (speaking.isEmpty()) SpeechDucking.end()
            id?.let { doneCallbacks.remove(it) }?.invoke()
        }
    }

    fun stop() {
        main.post {
            tts?.stop()
            speaking.clear()
            SpeechDucking.end()
        }
    }
}
