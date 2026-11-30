// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.smartphone

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager

/**
 * Il modo in cui lo faceva «Screen to Auto», secondo l'utente (29/11/2026): non tocca mai la luminosità di sistema
 * (niente `WRITE_SETTINGS`). Una finestra con la sua luminosità (`WindowManager.LayoutParams.screenBrightness`, che
 * vale solo mentre questa finestra è in vista, mai scritta su `Settings.System`, serve "Visualizza sopra altre app",
 * `SYSTEM_ALERT_WINDOW`): dopo [IDLE_MS] senza un tocco vero sul telefono la abbassa al minimo (mai 0: problemi noti
 * su alcuni telefoni), e il primo tocco la riporta subito normale e riparte il conto alla rovescia.
 *
 * **Il tocco non deve mai restare bloccato** (correzione dell'utente, 29/11/2026: «il tocco deve mandarlo sotto il
 * layer, dev'essere come se non ci fosse»): la finestra è piccolissima (2x2 dp, in un angolo) e `FLAG_NOT_TOUCHABLE`
 * (non riceve mai un tocco vero: passa sempre a quello che c'è sotto). Per sapere che il telefono è stato toccato
 * comunque si usa `FLAG_WATCH_OUTSIDE_TOUCH`: una finestra piccola e non toccabile riceve un `ACTION_OUTSIDE` per
 * ogni tocco fuori dai suoi 2x2 dp, cioè quasi ovunque sullo schermo, SENZA consumarlo (arriva comunque, intera,
 * all'app vera). La luminosità della finestra vale per tutto lo schermo anche se la finestra stessa è minuscola.
 * NON provato: non è chiaro se `ACTION_OUTSIDE` arrivi in modo affidabile su ogni produttore/versione di Android.
 */
object ScreenMirrorDimOverlay {
    private const val TAG = "ScreenMirrorDim"
    private const val IDLE_MS = 8_000L
    private const val DIM_BRIGHTNESS = 0.01f
    private const val WINDOW_SIZE_DP = 2

    private val main = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var windowManager: WindowManager? = null

    private val dimRunnable = Runnable { dim() }

    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun openOverlayPermission(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** Mostra la finestra e fa partire il conto alla rovescia per il primo oscuramento. Niente senza il permesso. */
    @Synchronized
    fun start(context: Context) {
        if (view != null || !canDrawOverlays(context)) return
        val wm = context.getSystemService(WindowManager::class.java) ?: return
        val sizePx = (WINDOW_SIZE_DP * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
        val layout = WindowManager.LayoutParams(
            sizePx, sizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        val overlay = View(context).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setOnTouchListener { _, event ->
                // ACTION_OUTSIDE: un tocco vero è arrivato da qualche parte sullo schermo (fuori dai 2x2 dp della
                // finestra) e prosegue normalmente verso l'app sotto; qui serve solo a sapere che è successo
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) wake(context)
                false
            }
        }
        try {
            wm.addView(overlay, layout)
        } catch (error: Exception) {
            Log.w(TAG, "cannot add the overlay: ${error.javaClass.simpleName}")
            return
        }
        windowManager = wm
        view = overlay
        params = layout
        scheduleDim()
    }

    @Synchronized
    fun stop(context: Context) {
        main.removeCallbacks(dimRunnable)
        val wm = windowManager ?: return
        val overlay = view ?: return
        runCatching { wm.removeView(overlay) }
        windowManager = null
        view = null
        params = null
    }

    private fun scheduleDim() {
        main.removeCallbacks(dimRunnable)
        main.postDelayed(dimRunnable, IDLE_MS)
    }

    @Synchronized
    private fun dim() {
        val wm = windowManager ?: return
        val overlay = view ?: return
        val layout = params ?: return
        layout.screenBrightness = DIM_BRIGHTNESS
        runCatching { wm.updateViewLayout(overlay, layout) }
    }

    @Synchronized
    private fun wake(context: Context) {
        val wm = windowManager ?: return
        val overlay = view ?: return
        val layout = params ?: return
        layout.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        runCatching { wm.updateViewLayout(overlay, layout) }
        scheduleDim()
    }
}
