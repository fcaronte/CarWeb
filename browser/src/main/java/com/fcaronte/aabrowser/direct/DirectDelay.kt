// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Fa partire un compito dopo un po': serve a spostare il suono o l'immagine per la sincronia. Ogni flusso ha la sua corsia
 * ([Lane]): i compiti escono sempre nell'ordine in cui sono entrati, anche quando il ritardo cambia mentre si va (un
 * ritardo che scende non fa superare i pacchetti già in attesa: sull'immagine rovinerebbe la decodifica dell'autoradio).
 */
internal object DirectDelay {
    class Lane {
        internal var lastReleaseNs = 0L
    }

    private val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "carweb-direct-delay").apply { isDaemon = true }
    }

    fun run(lane: Lane, delayMs: Long, task: () -> Unit) {
        val now = System.nanoTime()
        val release = synchronized(lane) {
            maxOf(now + delayMs * 1_000_000L, lane.lastReleaseNs).also { lane.lastReleaseNs = it }
        }
        executor.schedule({ runCatching(task) }, (release - now).coerceAtLeast(0L), TimeUnit.NANOSECONDS)
    }
}
