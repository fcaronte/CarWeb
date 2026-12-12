// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.cockpit

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import com.fcaronte.aabrowser.utils.DiagnosticLog

/**
 * Cosa mostra il cockpit (il quadro strumenti): il video mandato con "invia al cockpit" (indirizzo della pagina e secondo da cui
 * ripartire), `null` = niente, schermata a riposo. Chi disegna ([CockpitWebHost]) ascolta; i comandi della barra nelle home
 * (play/pausa, avanti, indietro, forma del video) passano da qui. Si può chiamare da qualunque thread: chi ascolta si
 * porta da sé su quello principale. L'indirizzo è uno stato di Compose, così la home della Main segue da sola.
 */
object CockpitSource {
    enum class Command { PREVIOUS, BACK, TOGGLE, FORWARD, NEXT, FIT }

    private val FITS = listOf("fit", "fill", "stretch")

    private val current = mutableStateOf<String?>(null)
    private val shape = mutableStateOf(FITS.first())
    private val videoTitle = mutableStateOf("")
    private val isPlaying = mutableStateOf(false)
    private val hasSequel = mutableStateOf(false)

    /** Quello che la barra mostra, riletto dalla pagina del cockpit una volta al secondo. */
    val title: String get() = videoTitle.value
    val playing: Boolean get() = isPlaying.value

    /** Il sito ha un video prima e dopo (YouTube): altrimenti la barra non mostra quei due tasti. */
    val canSkip: Boolean get() = hasSequel.value

    val url: String? get() = current.value

    /** Adatta (di serie, niente tagliato), Riempi o Allunga. */
    val fit: String get() = shape.value

    var startSeconds = 0f
        private set

    /** Cambia a ogni invio: lo stesso video mandato di nuovo si ricarica. */
    var generation = 0
        private set

    private var screens = 0

    /** C'è un cockpit collegato (il cluster di Android Auto o quello dell'autoradio in modalità diretta). */
    val hasScreen: Boolean get() = screens > 0

    private val listeners = mutableSetOf<() -> Unit>()
    private val commandListeners = mutableSetOf<(Command) -> Unit>()

    fun start(newUrl: String, seconds: Float) {
        DiagnosticLog.i(TAG, "video sent to the cockpit, from ${seconds.toInt()} s")
        startSeconds = seconds.coerceAtLeast(0f)
        generation++
        report("", playing = false, canSkip = false)
        set(newUrl)
    }

    fun stop() {
        if (url == null) return
        DiagnosticLog.i(TAG, "cockpit video closed")
        set(null)
    }

    fun command(command: Command) {
        if (command == Command.FIT) {
            shape.value = FITS[(FITS.indexOf(shape.value) + 1) % FITS.size]
            Snapshot.sendApplyNotifications()
        }
        val copy = synchronized(this) { commandListeners.toList() }
        copy.forEach { it(command) }
    }

    fun report(title: String, playing: Boolean, canSkip: Boolean) {
        if (title == videoTitle.value && playing == isPlaying.value && canSkip == hasSequel.value) return
        videoTitle.value = title
        isPlaying.value = playing
        hasSequel.value = canSkip
        Snapshot.sendApplyNotifications()
    }

    @Synchronized
    fun screenAdded() {
        screens++
        DiagnosticLog.i(TAG, "cockpit screen available ($screens)")
    }

    /** L'ultimo cockpit se n'è andato (auto spenta): il video si chiude, altrimenti suonerebbe senza vederlo. */
    fun screenRemoved() {
        val none = synchronized(this) {
            if (screens > 0) screens--
            screens == 0
        }
        if (none) stop()
    }

    @Synchronized
    fun addListener(listener: () -> Unit) { listeners += listener }

    @Synchronized
    fun removeListener(listener: () -> Unit) { listeners -= listener }

    @Synchronized
    fun addCommandListener(listener: (Command) -> Unit) { commandListeners += listener }

    @Synchronized
    fun removeCommandListener(listener: (Command) -> Unit) { commandListeners -= listener }

    private fun set(value: String?) {
        current.value = value
        Snapshot.sendApplyNotifications()
        val copy = synchronized(this) { listeners.toList() }
        copy.forEach { it() }
    }

    private const val TAG = "Cockpit"
}
