// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.voice

import android.app.Application
import android.content.Context
import androidx.car.app.connection.CarConnection
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import com.fcaronte.aabrowser.direct.DirectState
import com.fcaronte.aabrowser.smartphone.CarGone
import com.fcaronte.aabrowser.utils.DiagnosticLog

/**
 * La ripresa automatica (opzione «Riproduzione automatica media») parte una volta sola per ogni collegamento all'auto, e da una
 * sola schermata: la Main del telefono rimandata dietro, la Main sull'auto o la Wide. Senza, la stessa scheda era riaperta due volte
 * (telefono e auto) e le due pagine di Spotify, con lo stesso account, si mettevano in pausa a vicenda (visto nel log del 28/11/2026).
 * Si riarma a ogni nuovo collegamento (servizio multimediale, sessione diretta) e, sempre, quando l'auto si stacca ([watch]):
 * dopo aver usato la Wide Android chiude il servizio multimediale prima che lo scollegamento sia segnalato, il riarmo si perdeva
 * e al collegamento dopo nessuno riprendeva (registro del 12/12/2026).
 */
object ResumeGate {
    @Volatile
    private var claimed = false

    /** L'auto è collegata ora (Android Auto), per chi è in ascolto da [watch]. */
    @Volatile
    var carConnected = false
        private set

    private val quiet = mutableStateOf(false)
    private var app: Application? = null

    /**
     * Si è scesi dall'auto e il telefono non è ancora stato toccato: sul telefono niente parte da solo (le schede rimaste
     * ricominciavano la canzone da capo appena si apriva l'app). Resta anche se il processo viene chiuso.
     */
    val phoneQuiet: State<Boolean> get() = quiet

    private fun prefs(context: Context) = context.getSharedPreferences("resume_state", Context.MODE_PRIVATE)

    private fun setQuiet(value: Boolean) {
        if (quiet.value == value) return
        quiet.value = value
        app?.let { prefs(it).edit().putBoolean("phone_quiet", value).apply() }
    }

    /** L'utente ha toccato lo schermo del telefono: da qui le pagine partono come sempre. */
    fun phoneTouched() = setQuiet(false)

    /** Ascolta il collegamento per tutta la vita del processo. Dal thread principale, una volta. */
    fun watch(app: Application) {
        this.app = app
        quiet.value = prefs(app).getBoolean("phone_quiet", false)
        CarConnection(app).type.observeForever { type ->
            // Android Auto collegato a CarWeb stessa non è un'auto
            if (com.fcaronte.aabrowser.direct.OwnHeadUnit.active()) return@observeForever
            val connected = type != CarConnection.CONNECTION_TYPE_NOT_CONNECTED
            if (onCarConnection(connected)) {
                DiagnosticLog.i("ResumePoint", "car disconnected: the resume is armed for the next connection")
                CarGone.left(app)
            } else if (connected) {
                CarGone.back(app)
            }
        }
    }

    /** Vero se con questo stato l'auto si è appena staccata (e la ripresa si è riarmata). */
    internal fun onCarConnection(connected: Boolean): Boolean {
        val left = carConnected && !connected
        carConnected = connected
        // Solo al distacco: un «non collegato» di partenza non deve riaprire una ripresa già fatta
        if (left) reset()
        if (left) setQuiet(true) else if (connected) setQuiet(false)
        return left
    }

    /**
     * La modalità diretta non passa da [watch] (Android Auto non è collegato): a fine sessione vale la stessa regola, niente
     * parte da solo sul telefono finché non lo si tocca. Se intanto c'è Android Auto non cambia niente.
     */
    fun directSessionEnded() {
        if (!carConnected) setQuiet(true)
    }

    /** Un nuovo collegamento all'auto: la ripresa può ripartire. */
    fun reset() {
        claimed = false
    }

    /** Vero per la prima schermata che la chiede dopo un [reset]; falso per le altre. */
    @Synchronized
    fun claim(): Boolean {
        if (claimed) return false
        claimed = true
        return true
    }

    /**
     * Questa schermata può riprendere? Sul telefono no mentre c'è una sessione diretta (a riprendere è lo schermo dell'auto);
     * [inCar] = la schermata è quella dell'auto.
     */
    fun mayResume(inCar: Boolean): Boolean = inCar || !DirectState.active.value
}
