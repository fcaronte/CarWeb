// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.phone

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Abbassa l'audio che suona mentre la voce parla (lettura di un messaggio, domande dei comandi vocali, un vocale di WhatsApp):
 * una richiesta di focus «transitoria, si può abbassare» con l'uso di una voce di navigatore. Chromium (le pagine, i video)
 * risponde abbassando il volume e, finita la voce, lo rialza; non mette in pausa. Senza questo, nella modalità diretta il video e
 * la voce arrivavano insieme all'autoradio e non si capiva niente.
 *
 * È l'unica richiesta di focus dell'app: non è mai permanente e non si fa a nome di una pagina (regola del progetto). Dal thread
 * principale. Se la fine non arriva (una frase interrotta) il focus si rilascia da solo dopo [MAX_MS].
 */
object SpeechDucking {
    private const val TAG = "SpeechDucking"
    private const val MAX_MS = 60_000L
    private val main = Handler(Looper.getMainLooper())
    private var request: AudioFocusRequest? = null
    private var audio: AudioManager? = null
    private val release = Runnable { endNow() }

    /** Comincia ad abbassare l'audio degli altri (si può chiamare più volte di fila). */
    fun begin(context: Context) {
        main.removeCallbacks(release)
        main.postDelayed(release, MAX_MS)
        if (request != null) return
        val audio = context.applicationContext.getSystemService(AudioManager::class.java) ?: return
        this.audio = audio
        val built = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener { }
            .build()
        val result = audio.requestAudioFocus(built)
        Log.i(TAG, "ducking requested: ${if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) "granted" else "refused ($result)"}")
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) request = built
    }

    private var listenRequest: AudioFocusRequest? = null
    private val listenRelease = Runnable { endListening() }

    /**
     * Mentre l'assistente ascolta in modalità diretta il microfono dell'auto sente anche il video o la musica dagli altoparlanti e
     * il riconoscimento si confonde (richiesta dell'utente, 21/12/2026): focus «transitorio esclusivo», quindi chi suona si ferma
     * (non basta abbassare) e riprende da solo alla fine. Se la fine non arriva si rilascia dopo 30 s.
     */
    fun beginListening(context: Context) {
        main.removeCallbacks(listenRelease)
        main.postDelayed(listenRelease, 30_000L)
        if (listenRequest != null) return
        val audio = context.applicationContext.getSystemService(AudioManager::class.java) ?: return
        this.audio = audio
        val built = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            .setOnAudioFocusChangeListener { }
            .build()
        val result = audio.requestAudioFocus(built)
        Log.i(TAG, "listening: others paused: ${if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) "granted" else "refused ($result)"}")
        if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) listenRequest = built
    }

    fun endListening() {
        main.removeCallbacks(listenRelease)
        val held = listenRequest ?: return
        listenRequest = null
        audio?.abandonAudioFocusRequest(held)
        Log.i(TAG, "listening ended: others can go on")
    }

    /** La voce ha finito: l'audio torna al volume di prima. */
    fun end() = endNow()

    private fun endNow() {
        main.removeCallbacks(release)
        val held = request ?: return
        request = null
        audio?.abandonAudioFocusRequest(held)
        Log.i(TAG, "ducking released")
    }
}
