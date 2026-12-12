// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.smartphone

import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import com.fcaronte.aabrowser.utils.DiagnosticLog as Log
import android.view.Surface
import com.fcaronte.aabrowser.direct.ProjectionAudio

/**
 * Il mirroring vero di Altre App senza Shizuku: specchia TUTTO lo schermo del telefono (non una sola app, a differenza
 * del display virtuale di Shizuku) riusando la proiezione già concessa ([ProjectionAudio], nessun nuovo consenso).
 * `VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR` fa seguire al nostro display quello di default, invece di crearne uno nuovo e
 * separato su cui le app potrebbero essere spostate.
 *
 * **`MediaProjection.createVirtualDisplay` si può chiamare una volta sola per ogni consenso** (Android lo rifiuta la
 * seconda volta con `SecurityException: Don't take multiple captures…`, segnalato dall'utente il 29/11/2026, visto
 * nel log: la vista (TextureView dentro Compose) può ricreare la sua superficie più volte nella vita della scheda —
 * cambio scheda, rotazione, ridisegno — e un codice che chiamasse `createVirtualDisplay` di nuovo a ogni volta
 * fallirebbe sempre dopo la prima. Il display virtuale si crea quindi una volta sola in [attach] e le volte dopo gli
 * si dà solo la superficie nuova (`VirtualDisplay.surface`), mai un nuovo display.
 */
class ScreenMirrorSession(private var width: Int, private var height: Int, private var dpi: Int) {
    private var display: VirtualDisplay? = null

    // Il consenso (MediaProjection) per cui [display] è stato creato: ogni nuovo consenso (es. una nuova connessione
    // in Modalità Diretta senza Shizuku) dà un oggetto MediaProjection DIVERSO (ProjectionAudio.adopt() lo ricrea da
    // zero). Riusare il vecchio VirtualDisplay con un `setSurface` su un consenso già finito non dà errore ma non
    // mostra più niente (solo "Update surface", mai un nuovo frame): segnalato dall'utente, 05/12/2026 ("do subito il
    // permesso... poi quando avvio le app in teoria ha già il permesso ma non si vede l'app"), visto nel log senza
    // alcuna riga "Creating virtual display: CarWebMirror" per quella sessione, segno che l'oggetto era quello vecchio
    private var createdForProjection: MediaProjection? = null

    val running: Boolean get() = display != null

    /**
     * Crea il display, senza superficie, appena c'è il consenso: Android (14+) lo lascia usare per un display solo per pochi
     * minuti, e uno dato per la modalità diretta (che lì serve solo all'audio) scadeva prima che si aprisse un'app.
     * Niente se per questo consenso c'è già: toglierebbe la superficie a chi lo sta mostrando.
     */
    fun prepare(): Boolean {
        val current = ProjectionAudio.projection() ?: return false
        return (display != null && createdForProjection === current) || attach(null)
    }

    /** La vista ha una superficie (nuova o di nuovo la stessa scheda): la dà al display, creandolo la prima volta. */
    fun attach(surface: Surface?): Boolean {
        val current = ProjectionAudio.projection()
        display?.let {
            if (createdForProjection === current && current != null) {
                runCatching { it.setSurface(surface) }
                return true
            }
            // Il consenso di prima non vale più (finito, o sostituito da uno nuovo): il display è muto, va rifatto
            Log.i(TAG, "screen sharing consent changed: recreating the mirror display")
            runCatching { it.release() }
            display = null
            createdForProjection = null
        }
        val projection = current ?: run {
            Log.i(TAG, "no screen sharing: cannot mirror")
            return false
        }
        return try {
            val created = projection.createVirtualDisplay(
                "CarWebMirror", width, height, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                surface, null, null,
            )
            display = created
            createdForProjection = if (created != null) projection else null
            if (created == null) Log.w(TAG, "createVirtualDisplay returned null")
            created != null
        } catch (error: Exception) {
            Log.w(TAG, "attach failed: ${error.javaClass.simpleName} ${error.message}")
            false
        }
    }

    /** La scheda non ha più una superficie (nascosta, schermata chiusa): il display resta, pronto per [attach]. */
    fun detach() {
        runCatching { display?.setSurface(null) }
    }

    /**
     * Cambia le misure del display già creato (una rotazione imposta da [ScreenMirror.forceRotation]): mai un nuovo
     * `createVirtualDisplay` (si può chiamare una volta sola per consenso), `VirtualDisplay.resize` lo ridimensiona
     * sul posto. Vero se applicato.
     */
    fun resize(width: Int, height: Int, dpi: Int): Boolean {
        val current = display ?: return false
        if (width == this.width && height == this.height && dpi == this.dpi) return true
        return try {
            current.resize(width, height, dpi)
            this.width = width
            this.height = height
            this.dpi = dpi
            true
        } catch (error: Exception) {
            Log.w(TAG, "resize failed: ${error.javaClass.simpleName} ${error.message}")
            false
        }
    }

    /** La scheda si chiude per davvero: libera il display, che non si potrà più ricreare con questo consenso. */
    fun stop() {
        runCatching { display?.release() }
        display = null
        createdForProjection = null
    }

    companion object {
        private const val TAG = "ScreenMirror"
    }
}
