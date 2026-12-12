// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.voice

import android.os.Handler
import android.os.Looper
import com.fcaronte.aabrowser.phone.PhoneMessagesGate
import com.fcaronte.aabrowser.utils.DiagnosticLog

/**
 * Una pausa con la schermata davanti vuol dire che l'utente ha smesso: il punto di ripresa si dimentica, ma NON subito.
 * Spegnendo l'auto l'audio si ferma un attimo prima che lo schermo si stacchi (1,3 s nel log di un utente dell'08/12/2026):
 * la pausa sembrava dell'utente e al viaggio dopo non c'era più niente da riprendere. Qui si aspetta [DELAY_MS] e si
 * ricontrolla; una riproduzione che riparte (il video dopo, in una playlist) annulla tutto. Dal thread principale o no.
 */
object ResumeForget {
    private const val TAG = "ResumePoint"
    private const val DELAY_MS = 8_000L

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var pending: Runnable? = null

    /** La pausa era dell'utente: la schermata è ancora davanti e l'auto non se n'è andata nel frattempo. */
    fun userStopped(inFrontNow: Boolean, carAtPause: Boolean?, carNow: Boolean?, directEndedRecently: Boolean): Boolean =
        inFrontNow && !(carAtPause == true && carNow != true) && !directEndedRecently

    /** Le segnalazioni di pausa si ripetono: conta la prima, le altre non rimandano. */
    fun later(inFront: () -> Boolean, directEndedRecently: () -> Boolean, forget: () -> Unit) {
        main.post {
            if (pending != null) return@post
            // Android Auto che si collega (o si stacca) da CarWeb ferma l'audio: non è una pausa dell'utente
            if (com.fcaronte.aabrowser.direct.OwnHeadUnit.active()) {
                DiagnosticLog.i(TAG, "paused while Android Auto was connecting to CarWeb: kept")
                return@post
            }
            val carAtPause = PhoneMessagesGate.car
            val task = Runnable {
                pending = null
                if (userStopped(inFront(), carAtPause, PhoneMessagesGate.car, directEndedRecently())) {
                    DiagnosticLog.i(TAG, "paused by the user: forgotten")
                    forget()
                } else {
                    DiagnosticLog.i(TAG, "paused while the car or the screen was going away: kept")
                }
            }
            pending = task
            main.postDelayed(task, DELAY_MS)
        }
    }

    /** Suona di nuovo, o la pausa non conta. */
    fun cancel() {
        main.post {
            pending?.let { main.removeCallbacks(it) }
            pending = null
        }
    }
}
