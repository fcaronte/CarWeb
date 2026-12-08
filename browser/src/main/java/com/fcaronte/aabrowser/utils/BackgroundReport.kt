// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.utils

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.net.TrafficStats
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import com.fcaronte.aabrowser.direct.DirectState
import com.fcaronte.aabrowser.mediaservice.MediaFocusManager
import com.fcaronte.aabrowser.mediaservice.MediaSessionManager
import com.fcaronte.aabrowser.phone.MessageListener
import com.fcaronte.aabrowser.phone.PhoneMessagesGate
import java.util.Collections
import java.util.WeakHashMap

/**
 * Diagnosi del consumo in background: ogni [INTERVAL_MS] scrive nel registro che cosa tiene vivo il processo (servizi,
 * schermate, pagine, listener delle notifiche) e quanta CPU e rete ha usato dall'ultima riga. Non sveglia il telefono:
 * con il telefono addormentato il conto aspetta. Solo nomi di classi e numeri.
 */
object BackgroundReport {
    private const val TAG = "Background"
    private const val INTERVAL_MS = 15 * 60_000L
    private const val FIRST_MS = 6 * 60_000L

    private val main = Handler(Looper.getMainLooper())
    private val activities = LinkedHashMap<Activity, Boolean>()

    /** Le pagine create (una per WebView); una chiusa resta contata finché la memoria non viene liberata. */
    val pages: MutableSet<MediaSessionManager> = Collections.newSetFromMap(WeakHashMap())

    private var lastAt = 0L
    private var lastCpu = 0L
    private var lastRx = 0L
    private var lastTx = 0L

    fun start(app: Application) {
        mark()
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, state: Bundle?) { activities[activity] = false }
            override fun onActivityStarted(activity: Activity) { activities[activity] = true }
            override fun onActivityStopped(activity: Activity) { activities[activity] = false }
            override fun onActivityDestroyed(activity: Activity) { activities.remove(activity) }
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
        })
        main.postDelayed(object : Runnable {
            override fun run() {
                runCatching { write(app) }
                main.postDelayed(this, INTERVAL_MS)
            }
        }, FIRST_MS)
    }

    private fun mark() {
        lastAt = SystemClock.elapsedRealtime()
        lastCpu = Process.getElapsedCpuTime()
        lastRx = TrafficStats.getUidRxPackets(Process.myUid())
        lastTx = TrafficStats.getUidTxPackets(Process.myUid())
    }

    private fun write(app: Application) {
        val minutes = (SystemClock.elapsedRealtime() - lastAt) / 60_000
        val cpu = (Process.getElapsedCpuTime() - lastCpu) / 1000
        val packets = TrafficStats.getUidRxPackets(Process.myUid()) - lastRx +
            TrafficStats.getUidTxPackets(Process.myUid()) - lastTx
        mark()
        // Da Android 8 l'elenco contiene solo i servizi della propria app
        @Suppress("DEPRECATION")
        val services = app.getSystemService(ActivityManager::class.java).getRunningServices(100).joinToString {
            it.service.className.substringAfterLast('.') +
                (if (it.foreground) "[foreground]" else "") + (if (it.clientCount > 0) "[bound ${it.clientCount}]" else "")
        }
        val screens = activities.entries.joinToString { it.key.javaClass.simpleName + if (it.value) "[visible]" else "" }
        DiagnosticLog.i(
            TAG,
            "last $minutes min: cpu=${cpu}s packets=$packets car=${PhoneMessagesGate.car} direct=${DirectState.active.value} " +
                "listener=${MessageListener.instance != null} player=${MediaFocusManager.activeClient() != null} " +
                "pages=${pages.size} screens=[$screens] services=[$services]"
        )
    }
}
