// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.mediaservice

import android.content.Context
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import com.fcaronte.aabrowser.direct.DirectProjection
import com.fcaronte.aabrowser.voice.ResumeGate

/**
 * La ripresa automatica in sottofondo SENZA Shizuku e senza aprire nessuna attività (da Android 15 un'app non può aprirne una dallo
 * sfondo): la Main gira in una finestra nascosta su un display virtuale dell'app stessa, come fanno la modalità diretta e la Wide,
 * che non chiede permessi. Fa la sua ripresa (`runMainResume`) e la pagina suona: in auto si vede il player di Android Auto.
 *
 * Il display disegna su un `ImageReader` che si svuota di continuo. Finisce da sola se in [START_TIMEOUT_MS] non ha mai suonato, quando
 * l'auto si stacca, o quando si apre la Main vera sull'auto (o parte una sessione diretta): allora la pagina si riprende da lì
 * (`ResumeGate.reset()`), con un piccolo stacco. Dal thread principale. NON provata su un telefono.
 */
internal object ResumeHost {
    private const val TAG = "ResumeHost"
    private const val WIDTH = 800
    private const val HEIGHT = 480
    private const val DPI = 160
    private const val START_TIMEOUT_MS = 45_000L
    private val main = Handler(Looper.getMainLooper())
    private var projection: DirectProjection? = null
    private var reader: ImageReader? = null
    private var readerThread: HandlerThread? = null
    private var hasPlayed = false

    private val timeout = object : Runnable {
        override fun run() {
            if (projection == null) return
            if (hasPlayed || CarMediaService.isBrowserPlaying()) {
                // Suona, o ha suonato ed è in pausa (il tasto play di Android Auto deve trovarla ancora): resta finché l'auto è collegata (lo ferma onCarDisconnected o la Main vera)
                return
            }
            stop("nothing plays after ${START_TIMEOUT_MS / 1000} s")
        }
    }

    val isRunning: Boolean get() = projection != null

    /** Si è aperta la Main vera e la finestra nascosta suona ancora: finché la pagina vera non parte non si chiude (passaggio al volo). */
    @Volatile
    var handOverPending = false
        private set

    /** Vero se la finestra nascosta è partita. */
    fun start(context: Context): Boolean {
        if (projection != null) return true
        return try {
            val thread = HandlerThread("carweb-resume-host").also { it.start() }
            val images = ImageReader.newInstance(WIDTH, HEIGHT, PixelFormat.RGBA_8888, 2)
            images.setOnImageAvailableListener({ source ->
                runCatching { source.acquireLatestImage()?.close() }
            }, Handler(thread.looper))
            val host = DirectProjection(context, resumeOnly = true)
            host.show(images.surface, WIDTH, HEIGHT, DPI)
            if (!host.isShown) {
                host.release()
                images.close()
                thread.quitSafely()
                return false
            }
            readerThread = thread
            reader = images
            projection = host
            hasPlayed = false
            main.removeCallbacks(timeout)
            main.postDelayed(timeout, START_TIMEOUT_MS)
            Log.i(TAG, "started: the Main runs in a hidden window for the media resume")
            com.fcaronte.aabrowser.utils.StartupClock.note("hidden window shown")
            true
        } catch (error: Throwable) {
            Log.w(TAG, "not started: ${error.javaClass.simpleName} ${error.message}")
            stop("failed")
            false
        }
    }

    /** La pagina della finestra nascosta ha suonato: non si chiude più per il tempo scaduto. */
    fun hiddenPlays() {
        hasPlayed = true
    }

    /** Chiude la finestra nascosta. */
    fun stop(reason: String) {
        main.removeCallbacks(timeout)
        main.removeCallbacks(handOverCheck)
        handOverPending = false
        val host = projection ?: return
        projection = null
        runCatching { host.release() }
        runCatching { reader?.close() }
        reader = null
        runCatching { readerThread?.quitSafely() }
        readerThread = null
        Log.i(TAG, "stopped: $reason")
        com.fcaronte.aabrowser.utils.StartupClock.note("hidden window stopped: $reason")
    }

    /**
     * Si apre la Main vera sull'auto mentre la finestra nascosta suona: NON si chiude subito (la pagina vera avrebbe un vuoto, specie
     * con Spotify, finché si ricarica). La Main vera carica la sua pagina e ne fa la ripresa ([ResumeGate.reset]); appena quella suona
     * ([realMainPlays]) la nascosta si chiude. Se la pagina vera non parte, la nascosta resta finché suona (prima si chiudeva dopo
     * 30 secondi e restava il silenzio): si guarda ogni [HAND_OVER_CHECK_MS] e si chiude quando non suona più niente.
     */
    fun handOverToRealMain() {
        if (projection == null) return
        ResumeGate.reset()
        // La finestra nascosta non suona ancora (telefono lento, pagina in caricamento): non si tiene aperta. Due Main che caricano
        // insieme rallentano tutte e due (log del 09/12/2026: la Main vera si apriva mentre la nascosta caricava, schermo nero
        // per un bel po'); la Main vera fa da sola la sua ripresa
        if (!CarMediaService.isBrowserPlaying()) {
            com.fcaronte.aabrowser.utils.StartupClock.note("the real Main opened before the hidden window played: it takes over")
            stop("the real Main opened before the hidden window played")
            return
        }
        handOverPending = true
        Log.i(TAG, "the real Main opened: the hidden window plays on until the real page does")
        main.removeCallbacks(handOverCheck)
        main.postDelayed(handOverCheck, HAND_OVER_CHECK_MS)
    }

    private val handOverCheck: Runnable = object : Runnable {
        override fun run() {
            if (!handOverPending) return
            if (CarMediaService.isBrowserPlaying()) {
                Log.i(TAG, "hand over: the real page doesn't play yet, the hidden window goes on")
                main.postDelayed(this, HAND_OVER_CHECK_MS)
            } else {
                stop("the hand over ended with nothing playing")
            }
        }
    }

    /** La pagina della Main vera ha cominciato a suonare: la nascosta ha finito. */
    fun realMainPlays() {
        if (!handOverPending) return
        main.postDelayed({ stop("the real page took over") }, 400L)
    }

    private const val HAND_OVER_CHECK_MS = 30_000L
}
