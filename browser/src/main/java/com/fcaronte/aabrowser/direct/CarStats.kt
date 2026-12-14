// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log

/**
 * Statistiche di sistema mentre una schermata dell'auto (la Main con Android Auto o la Wide) è davanti: ogni 60 s, anche in rilascio,
 * solo numeri. Sono le stesse del lato sistema di [DirectStats] (carico della CPU di CarWeb, temperatura e carica della batteria,
 * stato termico), così le due modalità si confrontano alla pari: con Android Auto il video lo codifica lui e noi non lo vediamo.
 * Un conteggio per schermata: parte alla prima, finisce con l'ultima.
 */
object CarStats {
    private const val TAG = "CarStats"
    private const val INTERVAL_MS = 60_000L
    private val handler = Handler(Looper.getMainLooper())
    private val active = linkedSetOf<String>()
    private var context: Context? = null
    private var lastAt = 0L
    private var lastCpu = 0L

    private val tick = object : Runnable {
        override fun run() {
            if (active.isEmpty()) return
            report()
            handler.postDelayed(this, INTERVAL_MS)
        }
    }

    fun start(context: Context, screen: String) {
        this.context = context.applicationContext
        val first = active.isEmpty()
        active.add(screen)
        if (!first) return
        lastAt = SystemClock.elapsedRealtime()
        lastCpu = Process.getElapsedCpuTime()
        Log.i(TAG, "start: $screen in front")
        handler.postDelayed(tick, INTERVAL_MS)
    }

    fun stop(screen: String) {
        if (!active.remove(screen)) return
        if (active.isEmpty()) {
            handler.removeCallbacks(tick)
            report(final = true)
        }
    }

    private fun report(final: Boolean = false) {
        val context = context ?: return
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - lastAt
        if (elapsed < 1000) return
        val cpu = Process.getElapsedCpuTime()
        val percent = (cpu - lastCpu) * 100.0 / elapsed
        lastAt = now; lastCpu = cpu
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tenths = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val headroom = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) Float.NaN else try { power.getThermalHeadroom(10) } catch (_: Exception) { Float.NaN }
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) power.currentThermalStatus.toString() else "n/a"
        Log.i(
            TAG,
            "${if (final) "end" else "tick"}: ${active.joinToString().ifEmpty { "-" }}; cpu ${"%.0f".format(percent)}% of one core; " +
                "battery ${if (tenths == Int.MIN_VALUE) "?" else "%.1f".format(tenths / 10.0)} C, $level%${if (plugged) " charging" else ""}; " +
                "thermal status $thermal, headroom ${if (headroom.isNaN()) "n/a" else "%.2f".format(headroom)}"
        )
    }
}
