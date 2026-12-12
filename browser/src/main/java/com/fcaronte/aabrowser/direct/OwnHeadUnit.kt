// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import android.os.SystemClock

/**
 * Android Auto collegato a CarWeb ([HeadUnitSession], lo stesso telefono) risulta «auto collegata» per [androidx.car.app.connection.CarConnection]:
 * non è un'auto. Senza questo partiva la ripresa automatica in una finestra nascosta (suonavano in tre) e, a sessione finita, si
 * riarmava come se si fosse scesi (registri del 12/12/2026). Vale anche per [GRACE_MS] dopo la fine, quando arriva lo «scollegato».
 */
object OwnHeadUnit {
    private const val GRACE_MS = 10_000L
    private var open = 0
    private var endedAt = 0L
    internal var clock: () -> Long = { SystemClock.elapsedRealtime() }

    /** Chiamata a ogni collegamento aperto o chiuso, dal thread della sessione: il player ci regola la sua scheda. */
    @Volatile
    var listener: (() -> Unit)? = null

    /** Un collegamento è aperto adesso (senza l'attesa di [active]). */
    @Synchronized
    fun linked(): Boolean = open > 0

    @Synchronized
    fun started() {
        open++
        listener?.invoke()
    }

    @Synchronized
    fun ended() {
        if (open > 0) open--
        endedAt = clock()
        listener?.invoke()
    }

    /** Il collegamento (o lo scollegamento) che arriva ora è il nostro. */
    @Synchronized
    fun active(): Boolean = open > 0 || (endedAt != 0L && clock() - endedAt < GRACE_MS)
}
