// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log

/**
 * Statistiche della sessione diretta nel registro (anche in rilascio, solo numeri): ogni 30 s fotogrammi e kbit/s usciti dal
 * codificatore, carico della CPU del processo (in % di un nucleo: 100 = un nucleo pieno), temperatura e carica della batteria,
 * stato termico di Android. Servono a capire quanto scalda la modalità diretta e se il limite di fotogrammi serve.
 */
internal class DirectStats(
    private val context: Context,
    private val handler: Handler,
    private val video: DirectVideo?,
    private val description: String,
) {
    private var running = false
    private var lastAt = 0L
    private var lastCpu = 0L
    private var lastFrames = 0L
    private var lastBytes = 0L

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            report()
            handler.postDelayed(this, INTERVAL_MS)
        }
    }

    fun start() {
        if (running || video == null) return
        running = true
        lastAt = SystemClock.elapsedRealtime()
        lastCpu = Process.getElapsedCpuTime()
        lastFrames = video.framesOut.get()
        lastBytes = video.bytesOut.get()
        Log.i(TAG, "start: $description; phone screen ${phoneScreen()}")
        handler.postDelayed(tick, INTERVAL_MS)
    }

    fun stop() {
        if (!running) return
        running = false
        handler.removeCallbacks(tick)
        report()
    }

    private fun phoneScreen(): String = try {
        val display = (context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(0)
        val mode = display.mode
        "${mode.physicalWidth}x${mode.physicalHeight} at ${"%.0f".format(display.refreshRate)} Hz"
    } catch (_: Exception) {
        "unknown"
    }

    private fun report() {
        val video = video ?: return
        val now = SystemClock.elapsedRealtime()
        val seconds = (now - lastAt) / 1000.0
        if (seconds < 1) return
        val cpu = Process.getElapsedCpuTime()
        val frames = video.framesOut.get()
        val bytes = video.bytesOut.get()
        val cpuPercent = (cpu - lastCpu) * 100.0 / (now - lastAt)
        val fps = (frames - lastFrames) / seconds
        val kbits = (bytes - lastBytes) * 8 / 1000.0 / seconds
        lastAt = now; lastCpu = cpu; lastFrames = frames; lastBytes = bytes

        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tenths = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val headroom = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) Float.NaN else try { power.getThermalHeadroom(10) } catch (_: Exception) { Float.NaN }
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) power.currentThermalStatus.toString() else "n/a"
        Log.i(
            TAG,
            "video ${"%.1f".format(fps)} fps, ${"%.0f".format(kbits)} kbit/s; cpu ${"%.0f".format(cpuPercent)}% of one core; " +
                "battery ${if (tenths == Int.MIN_VALUE) "?" else "%.1f".format(tenths / 10.0)} C, $level%${if (plugged) " charging" else ""}; " +
                "thermal status $thermal, headroom ${if (headroom.isNaN()) "n/a" else "%.2f".format(headroom)}"
        )
    }

    companion object {
        private const val TAG = "DirectStats"
        private const val INTERVAL_MS = 30_000L
    }
}
