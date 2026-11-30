// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.smartphone

import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.util.Log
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
class ScreenMirrorSession(private val width: Int, private val height: Int, private val dpi: Int) {
    private var display: VirtualDisplay? = null

    val running: Boolean get() = display != null

    /** La vista ha una superficie (nuova o di nuovo la stessa scheda): la dà al display, creandolo la prima volta. */
    fun attach(surface: Surface): Boolean {
        display?.let {
            runCatching { it.setSurface(surface) }
            return true
        }
        val projection = ProjectionAudio.projection() ?: run {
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
        return try {
            current.resize(width, height, dpi)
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
    }

    companion object {
        private const val TAG = "ScreenMirror"
    }
}
