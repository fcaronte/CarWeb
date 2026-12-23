// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import androidx.compose.runtime.mutableStateOf

/** C'è una sessione in modalità diretta in corso (CarWeb è lo schermo dell'auto, senza Android Auto). */
object DirectState {
    val active = mutableStateOf(false)

    /** Un avviso per l'utente dalla modalità diretta (per esempio «Shizuku non è attivo»): la Main lo mostra una volta e lo azzera. */
    val notice = mutableStateOf<String?>(null)

    /** L'indirizzo Bluetooth dell'auto della sessione in corso (null col cavo o la prova da PC): usato per i DPI per auto. */
    @Volatile
    var connectedCarAddress: String? = null

    /** Quando è finita l'ultima sessione (orologio di sistema, ms; 0 = mai): una pausa che arriva subito dopo non è dell'utente. */
    @Volatile
    var endedAt = 0L

    /** Il sensore giorno/notte dell'auto in questa sessione (null = l'auto non lo dice): lo si passa ad Android Auto. */
    @Volatile var carNight: Boolean? = null

    /** H.265 non è partito in questa esecuzione dell'app (codificatore o autoradio): si resta su H.264 fino al riavvio. */
    @Volatile var hevcFailed = false

    /** Finita da poco: la pagina che suonava smette perché sparisce la finestra, non perché l'utente ha messo in pausa. */
    fun endedRecently(withinMs: Long = 30_000L): Boolean =
        endedAt != 0L && android.os.SystemClock.elapsedRealtime() - endedAt < withinMs

    /** Lo ha messo la sessione in corso: chiede all'autoradio di mostrare la sua schermata (lo stereo) senza chiudere il collegamento. */
    @Volatile
    var leaveToHeadUnit: (() -> Unit)? = null

    /**
     * Android Auto dentro CarWeb ha mostrato il primo fotogramma: su USB si ripete la coppia «nativo → proiettato», quella che
     * l'utente fa a mano con Home dell'MMI e riselezione di Android Auto e che toglie l'avviso «modifiche sul telefono»
     * (architettorei, 23/12/2026, Audi: il video girava da 4 minuti con l'avviso ancora sopra). Una volta per sessione.
     */
    var refocusAfterFirstFrame: (() -> Unit)? = null

    /** Applica subito i DPI scelti alla sessione in corso (il display virtuale cambia densità senza riconnettere); null senza sessione. */
    @Volatile
    var applyDensity: (() -> Unit)? = null

    /**
     * «Esci» con la modalità diretta: come in Android Auto si torna alla schermata dell'autoradio e il telefono resta collegato, così
     * l'utente riapre «Android Auto» dall'autoradio quando vuole. Vero se c'era una sessione a cui chiederlo.
     */
    fun leave(): Boolean {
        val action = leaveToHeadUnit ?: return false
        action()
        return true
    }
}
