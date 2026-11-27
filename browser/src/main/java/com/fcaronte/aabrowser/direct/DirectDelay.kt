// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Fa partire un compito dopo un po\': serve a spostare il suono o l\'immagine per la sincronia (un solo filo: l\'ordine resta). */
internal object DirectDelay {
    private val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "carweb-direct-delay").apply { isDaemon = true }
    }

    fun run(delayMs: Long, task: () -> Unit) {
        executor.schedule({ runCatching(task) }, delayMs, TimeUnit.MILLISECONDS)
    }
}
