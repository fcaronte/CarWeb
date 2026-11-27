package com.fcaronte.aabrowser.phone

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.os.Bundle

/**
 * La dettatura per le risposte ai messaggi: il riconoscimento vocale di Android dal telefono (nell'app, non nella pagina: la
 * WebView non ha l'API del parlato). La pagina chiede di cominciare e legge lo stato ogni poco: ascolta, testo parziale, testo
 * finale o errore. Il testo detto va nel campo di risposta, da controllare prima di inviare: niente parte da solo.
 */
object Dictation {
    enum class Phase { IDLE, LISTENING, DONE, ERROR, NO_PERMISSION, UNAVAILABLE }

    class State(val phase: Phase, val text: String)

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null

    @Volatile
    private var phase = Phase.IDLE

    @Volatile
    private var text = ""
    private var callback: ((String?) -> Unit)? = null

    private fun finish(result: String?) {
        val done = callback
        callback = null
        done?.invoke(result)
    }

    fun state() = State(phase, text)

    /** [onFinished] (thread principale) riceve il testo detto, o null se non si è capito o manca il permesso. */
    fun start(context: Context, bias: List<String>? = null, onFinished: ((String?) -> Unit)? = null) {
        val app = context.applicationContext
        main.post {
            stopNow()
            text = ""
            callback = onFinished
            if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                phase = Phase.NO_PERMISSION
                finish(null)
                return@post
            }
            if (!SpeechRecognizer.isRecognitionAvailable(app)) {
                phase = Phase.UNAVAILABLE
                finish(null)
                return@post
            }
            val created = SpeechRecognizer.createSpeechRecognizer(com.fcaronte.aabrowser.direct.DirectMic.uiContext ?: app)
            recognizer = created
            created.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { phase = Phase.LISTENING }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onPartialResults(partialResults: Bundle?) {
                    partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { text = it }
                }

                override fun onResults(results: Bundle?) {
                    text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    phase = if (text.isBlank()) Phase.ERROR else Phase.DONE
                    finish(text.takeIf { it.isNotBlank() })
                    release()
                }

                override fun onError(error: Int) {
                    android.util.Log.i("Dictation", "recognizer error $error")
                    if (text.isBlank() && com.fcaronte.aabrowser.direct.DirectMic.shouldFallBack(error)) {
                        // L'audio dell'auto non ha funzionato: si riprova con il microfono del telefono
                        stopNow()
                        start(app, bias, onFinished)
                        return
                    }
                    // Il testo parziale già detto resta: l'utente lo vede e decide
                    phase = if (text.isNotBlank()) Phase.DONE else Phase.ERROR
                    finish(text.takeIf { it.isNotBlank() })
                    release()
                }
            })
            phase = Phase.LISTENING
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, app.packageName)
            // Per le risposte brevi (sì, no, invia…) le parole attese aiutano il riconoscimento (Android 13+)
            if (bias != null && android.os.Build.VERSION.SDK_INT >= 33) {
                intent.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(bias))
            }
            // Modalità diretta: si parla nel microfono dell'auto
            if (com.fcaronte.aabrowser.settings.AppSettings.directMode.value) com.fcaronte.aabrowser.direct.DirectMic.start(intent)
            created.startListening(intent)
        }
    }

    /** L'utente ferma l'ascolto: quello che c'è già diventa il testo. */
    fun stop() {
        main.post {
            recognizer?.stopListening()
            if (phase == Phase.LISTENING && text.isBlank()) phase = Phase.IDLE
        }
    }

    fun cancel() {
        main.post {
            stopNow()
            phase = Phase.IDLE
            text = ""
        }
    }

    private fun stopNow() {
        com.fcaronte.aabrowser.direct.DirectMic.stop()
        recognizer?.let {
            runCatching { it.cancel() }
            runCatching { it.destroy() }
        }
        recognizer = null
    }

    private fun release() {
        main.post { stopNow() }
    }
}
