// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.utils

import android.app.Activity
import android.app.Application
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.car.app.connection.CarConnection
import com.fcaronte.aabrowser.ForegroundService
import com.fcaronte.aabrowser.direct.DirectState
import com.fcaronte.aabrowser.web.RestableWebView
import java.util.Collections
import java.util.WeakHashMap

/**
 * Mette a riposo le pagine quando CarWeb non serve a nessuno ([RestPolicy]): le WebView della Main non vanno mai in
 * pausa da sole (l'audio deve continuare in background), quindi una pagina lasciata aperta continuava a lavorare tutto
 * il giorno (batteria in background). Le schede restano dove sono. Il controllo è ogni [CHECK_MS], quindi il riposo
 * arriva tra 5 e 10 minuti; il risveglio è subito ([wake], [check]). Righe `Background` nel registro.
 *
 * `pauseTimers()` ferma i timer di TUTTE le WebView del processo: chi ne crea una o le comanda fuori da una schermata
 * deve chiamare [wake].
 */
object BackgroundRest {
    private const val TAG = "Background"
    private const val CHECK_MS = 5 * 60_000L

    private val main = Handler(Looper.getMainLooper())
    private val views: MutableSet<RestableWebView> = Collections.newSetFromMap(WeakHashMap())
    private var appContext: Application? = null
    var carConnected: Boolean? = null
        private set
    private var visibleScreens = 0
    private var idleOnce = false
    private var resting = false

    private val tick = object : Runnable {
        override fun run() {
            val app = appContext ?: return
            val audio = app.getSystemService(AudioManager::class.java)
            val busy = audio.isMusicActive || audio.mode != AudioManager.MODE_NORMAL
            val may = RestPolicy.mayRest(needed(), busy)
            // Due controlli di fila senza niente da fare: così passano almeno CHECK_MS
            if (may && idleOnce && !resting) rest()
            idleOnce = may
            main.postDelayed(this, CHECK_MS)
        }
    }

    fun start(app: Application) {
        appContext = app
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                visibleScreens++
                wake("a screen")
            }

            override fun onActivityStopped(activity: Activity) { visibleScreens-- }
            override fun onActivityCreated(activity: Activity, state: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
        CarConnection(app).type.observeForever { type ->
            carConnected = type != CarConnection.CONNECTION_TYPE_NOT_CONNECTED
            check()
        }
        main.postDelayed(tick, CHECK_MS)
    }

    /** Una pagina nuova: entra nell'elenco, e chi la crea la usa subito. */
    fun add(view: RestableWebView) {
        views.add(view)
        wake("a new page")
    }

    fun remove(view: RestableWebView) {
        views.remove(view)
    }

    /** Qualcosa che conta è cambiato (auto, modalità diretta): se ora serve, sveglia. */
    fun check() {
        main.post { if (needed()) wake("needed again") }
    }

    /** Subito svegli, e si ricomincia a contare. Da qualunque thread. */
    fun wake(reason: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { wake(reason) }
            return
        }
        idleOnce = false
        if (!resting) return
        resting = false
        // resumeTimers vale per tutto il processo: se le pagine di prima non ci sono più ne basta una qualunque
        val pages = views.toList()
        runCatching {
            if (pages.isEmpty()) appContext?.let { app -> WebView(app).apply { resumeTimers() }.destroy() }
            else pages.first().resumeTimers()
        }
        pages.forEach { runCatching { it.wake() } }
        DiagnosticLog.i(TAG, "pages awake again ($reason)")
    }

    private fun needed(): Boolean = RestPolicy.needed(
        carConnected, DirectState.active.value, visibleScreens, BackgroundReport.pages.any { it.isPlaying }
    )

    private fun rest() {
        val app = appContext ?: return
        val pages = views.toList()
        // Il servizio in primo piano lo riavvia la Main in auto quando si riapre
        runCatching { ForegroundService.stopForegroundService(app) }
        if (pages.isEmpty()) return
        resting = true
        pages.forEach { runCatching { it.rest() } }
        runCatching { pages.first().pauseTimers() }
        DiagnosticLog.i(TAG, "nothing to do: ${pages.size} pages at rest")
    }
}
