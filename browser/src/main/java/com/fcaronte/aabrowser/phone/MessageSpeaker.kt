package com.fcaronte.aabrowser.phone

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Legge a voce un messaggio. La sintesi è quella di Android; l'audio esce come la voce di un navigatore (si abbassa la musica, e
 * nella modalità diretta viaggia sul canale della navigazione dell'auto). Dal thread principale.
 */
object MessageSpeaker {
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null

    fun speak(context: Context, text: String) {
        val app = context.applicationContext
        main.post {
            val engine = tts
            if (engine != null && ready) {
                engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "carweb-message")
                return@post
            }
            pending = text
            if (engine == null) {
                tts = TextToSpeech(app) { status ->
                    ready = status == TextToSpeech.SUCCESS
                    val created = tts
                    if (ready && created != null) {
                        created.language = Locale.getDefault()
                        created.setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
                        )
                        pending?.let { created.speak(it, TextToSpeech.QUEUE_FLUSH, null, "carweb-message") }
                        pending = null
                    }
                }
            }
        }
    }

    fun stop() {
        main.post { tts?.stop() }
    }
}
