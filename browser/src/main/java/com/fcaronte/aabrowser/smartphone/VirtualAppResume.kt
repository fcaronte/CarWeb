// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.smartphone

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import com.fcaronte.aabrowser.settings.AppSettings

/**
 * Ripresa automatica delle app del telefono sullo schermo dell'auto (opzione «Riproduzione automatica media», con Shizuku): se
 * un'app era davanti sull'auto mentre il telefono suonava musica o un video, alla prossima apertura della Main o della Wide l'app si
 * riapre sul display virtuale e si prova a premere play (il tasto multimediale «play» mandato al suo display).
 * Si dimentica quando l'audio tace per [FORGET_MS] con l'app ancora davanti (l'utente ha fermato): se l'auto si stacca, l'app esce
 * dallo schermo prima e il punto resta. Il pacchetto dell'app è un dato personale: mai nel registro. Dal thread principale.
 * NON provata su un telefono né in auto: il tasto play dipende dall'app (alcune ascoltano solo la sessione multimediale).
 */
object VirtualAppResume {
    private const val TAG = "VirtualAppResume"
    private const val FORGET_MS = 6_000L
    private const val PLAY_DELAY_MS = 4_000L
    private const val LEFT_SILENT_MS = 2_000L
    private val handler = Handler(Looper.getMainLooper())

    /** Le sessioni sull'auto che sono davanti adesso (la più recente per ultima). */
    private val inFront = LinkedHashSet<String>()
    private var silentSince = 0L
    private var lastTickAt = 0L
    private var appContext: Context? = null

    /** L'auto è scollegata: il silenzio di un'app messa in pausa allora non la fa dimenticare. */
    var carGone = false

    /** Da aprire e far suonare: lo mette l'avvio, lo legge la sessione quando l'app gira. */
    @Volatile
    var pendingPlay: String? = null

    /** Una sessione sull'auto va davanti o esce dallo schermo (dal suo `updateInUse`). */
    fun setInFront(packageName: String, now: Boolean) {
        if (packageName == VirtualApps.HOME) return
        if (now) { inFront.remove(packageName); inFront.add(packageName) } else inFront.remove(packageName)
        // L'app esce dallo schermo che era già muta da un po' (l'utente l'ha fermata e poi chiusa): niente da riprendere. Se invece
        // suonava ancora (l'auto si è staccata) il punto resta. Prima restava per sempre: chiusa dopo meno di 6 s di silenzio, si
        // riapriva a ogni collegamento (registro del 21/12/2026)
        val context = appContext
        if (!now && !carGone && context != null && silentSince != 0L && lastTickAt - silentSince >= LEFT_SILENT_MS &&
            AppSettings.resumeApp.value == packageName
        ) {
            forget(context)
            Log.i(TAG, "the app was closed while silent: forgotten")
        }
        silentSince = 0L
    }

    /**
     * Un controllo ogni mezzo secondo (da [VirtualAppAudio]): con un'app davanti e un lettore di altre app che suona la si ricorda;
     * dopo [FORGET_MS] di silenzio con l'app ancora davanti si dimentica. [browserPlaying]: suona il browser, non l'app.
     */
    fun tick(context: Context, otherPlaying: Boolean, browserPlaying: Boolean, now: Long) {
        appContext = context.applicationContext
        lastTickAt = now
        if (carGone || !AppSettings.autoplayMedia.value) return
        val front = inFront.lastOrNull() ?: return
        if (otherPlaying && !browserPlaying) {
            silentSince = 0L
            if (AppSettings.resumeApp.value != front) {
                AppSettings.setResumeApp(context, front)
                // Un solo punto di ripresa alla volta: l'ultimo che ha suonato (un'app, non più una pagina)
                AppSettings.setMainResumeUrl(context, "")
                AppSettings.setWideResumeUrl(context, "")
                Log.i(TAG, "an app plays on the car screen: remembered for the next connection")
            }
        } else if (!otherPlaying) {
            if (silentSince == 0L) silentSince = now
            else if (now - silentSince >= FORGET_MS && AppSettings.resumeApp.value == front) {
                forget(context)
                Log.i(TAG, "the app is silent with the screen in front: forgotten")
            }
        }
    }

    /**
     * L'utente ha chiuso l'app (tasto Chiudi, scheda chiusa): non si riapre al prossimo collegamento, anche se suonava ancora
     * mentre la chiudeva (registro del 21/12/2026, 13:29: chiusa con la musica in corso, si riapriva a ogni avvio).
     */
    fun closedByUser(context: Context, packageName: String?) {
        if (packageName == null || carGone || AppSettings.resumeApp.value != packageName) return
        forget(context)
        Log.i(TAG, "the user closed the app: forgotten")
    }

    fun forget(context: Context) {
        AppSettings.setResumeApp(context, "")
    }

    /** L'app da riaprire all'avvio, se c'è, la ripresa è accesa, Shizuku è pronto e l'app esiste ancora. */
    fun toOpenAtStart(context: Context): String? {
        if (!AppSettings.autoplayMedia.value) return null
        val pkg = AppSettings.resumeApp.value.takeIf { it.isNotEmpty() } ?: return null
        if (ShizukuManager.status(context) != ShizukuManager.Status.READY) return null
        if (!VirtualApps.isAvailable(context, pkg)) return null
        Log.i(TAG, "reopening the app that was playing")
        return pkg
    }

    /** La sessione ha l'app in esecuzione: se era da riprendere, dopo un momento il tasto play (una volta). */
    fun onRunning(session: VirtualAppSession) {
        val pkg = pendingPlay ?: return
        if (pkg != session.packageName) return
        pendingPlay = null
        handler.postDelayed({
            if (session.isRunning) {
                Log.i(TAG, "pressing play on the app that was playing")
                session.key(KeyEvent.KEYCODE_MEDIA_PLAY)
            }
        }, PLAY_DELAY_MS)
    }
}
