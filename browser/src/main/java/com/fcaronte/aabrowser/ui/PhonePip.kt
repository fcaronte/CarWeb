// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.ui

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Rational
import androidx.compose.runtime.mutableStateOf
import com.fcaronte.aabrowser.MainActivity
import com.fcaronte.aabrowser.utils.DiagnosticLog

/**
 * Il video nella finestrella (picture-in-picture), solo per la Main sul telefono. Android rimpicciolisce tutta la
 * schermata, ma la pagina non va stretta davvero: la WebView si terrebbe la scala di quando era piccola e tornando si
 * vedrebbe tutto ingrandito. Finché [active] la Main disegna solo la pagina, larga com'era e alta secondo [aspect], e la
 * rimpicciolisce come un'immagine.
 */
internal object PhonePip {
    private const val TAG = "PhonePip"
    // I limiti di forma che Android accetta per la finestrella
    private const val MAX_RATIO = 2.39f
    // Tornando, la finestra ci mette un attimo a essere di nuovo grande: fino ad allora la pagina resta com'è
    private const val BACK_DELAY_MS = 600L

    val active = mutableStateOf(false)
    var aspect = 16f / 9f
        private set
    private var onLeft: ((closed: Boolean) -> Unit)? = null
    private val handler = Handler(Looper.getMainLooper())
    private val restore = Runnable { active.value = false }

    fun available(activity: Activity?): Boolean =
        activity is MainActivity && activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    /** [left]: cosa fare quando la finestrella finisce; `closed` = chiusa dall'utente (il video non deve continuare di nascosto). */
    fun enter(activity: Activity, width: Int, height: Int, left: (closed: Boolean) -> Unit) {
        val ratio = if (width > 0 && height > 0) width.toFloat() / height else 16f / 9f
        aspect = ratio.coerceIn(1 / MAX_RATIO, MAX_RATIO)
        val shape = Rational((aspect * 1000).toInt(), 1000)
        onLeft = left
        // Prima che la finestra si stringa: la pagina prende già la forma della finestrella
        handler.removeCallbacks(restore)
        active.value = true
        // Il sistema rifiuta se l'utente ha tolto il permesso della finestrella a CarWeb
        val entered = runCatching {
            activity.enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(shape).build())
        }.getOrDefault(false)
        if (!entered) {
            active.value = false
            left(false)
            onLeft = null
        }
        DiagnosticLog.i(TAG, "picture in picture ${width}x$height: entered=$entered")
    }

    fun changed(inPip: Boolean, closedByUser: Boolean) {
        handler.removeCallbacks(restore)
        if (inPip) {
            active.value = true
            return
        }
        DiagnosticLog.i(TAG, "picture in picture left, closed=$closedByUser")
        onLeft?.invoke(closedByUser)
        onLeft = null
        // Chiusa dalla sua X la schermata è ferma: niente da aspettare
        if (closedByUser) active.value = false else handler.postDelayed(restore, BACK_DELAY_MS)
    }
}
