// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.car

import android.content.Context
import android.os.SystemClock
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.saver.SaverIdle
import com.fcaronte.aabrowser.saver.SaverScreen
import com.fcaronte.aabrowser.saver.SaverSettings
import com.fcaronte.aabrowser.saver.SaverType
import com.fcaronte.aabrowser.saver.VIDEO_PLAYING_SCRIPT
import com.fcaronte.aabrowser.saver.SaverTest
import com.fcaronte.aabrowser.saver.createSaverWebView
import com.fcaronte.aabrowser.utils.DiagnosticLog

/**
 * Il salvaschermo della Wide: dopo l'attesa scelta senza gesti copre la pagina; il primo gesto lo chiude e basta. Non parte
 * sopra un video che suona, un'app del telefono, due pagine affiancate, le Impostazioni o un riquadro aperto.
 */
internal class WideSaver(private val screen: WideScreen) {
    private var layer: FrameLayout? = null
    private var web: WebView? = null
    private var dismissedByGestureAt = 0L
    /** Acceso dal tasto «Prova»: resta anche dove l'avviso lo coprirebbe (le Impostazioni), fino al primo gesto. */
    private var forced = false
    private val testStart: () -> Boolean = { screen.handler.post { forced = true; show() }; true }
    private val margins = IntArray(4)

    /** L'area che il salvaschermo può coprire (sinistra, alto, destra, basso), la calcola la disposizione della Wide. */
    fun setMargins(left: Int, top: Int, right: Int, bottom: Int) {
        intArrayOf(left, top, right, bottom).copyInto(margins)
        layer?.let(::applyMargins)
    }

    private fun applyMargins(view: FrameLayout) {
        val lp = view.layoutParams as? FrameLayout.LayoutParams ?: return
        lp.setMargins(margins[0], margins[1], margins[2], margins[3])
        view.layoutParams = lp
    }

    private val tick = object : Runnable {
        override fun run() {
            check()
            // A salvaschermo acceso si guarda spesso: il mouse che si muove non è un gesto dell'host
            screen.handler.postDelayed(this, if (web != null) SHOWN_TICK_MS else IDLE_TICK_MS)
        }
    }

    fun install(context: Context): View {
        release()
        SaverIdle.touched(SaverScreen.WIDE, SystemClock.uptimeMillis())
        val view = FrameLayout(context).apply { visibility = View.GONE }
        view.layoutParams = FrameLayout.LayoutParams(-1, -1)
        applyMargins(view)
        layer = view
        screen.handler.postDelayed(tick, IDLE_TICK_MS)
        SaverTest.register(SaverScreen.WIDE, testStart)
        return view
    }

    fun release() {
        screen.handler.removeCallbacks(tick)
        SaverTest.unregister(SaverScreen.WIDE, testStart)
        forced = false
        web?.destroy()
        web = null
        layer = null
    }

    /**
     * Un gesto o un tasto: conta come presenza e chiude il salvaschermo. Vero se il gesto era per chiuderlo (anche il resto
     * di uno scorrimento appena usato per chiuderlo) e quindi non deve fare altro.
     */
    fun userActed(): Boolean {
        val now = SystemClock.uptimeMillis()
        SaverIdle.touched(SaverScreen.WIDE, now)
        if (web != null) {
            dismiss()
            dismissedByGestureAt = now
            return true
        }
        if (now - dismissedByGestureAt < GESTURE_TAIL_MS) {
            dismissedByGestureAt = now
            return true
        }
        return false
    }

    /** L'app ha aperto qualcosa (comando vocale, condivisione, una pagina): il salvaschermo lascia il posto. */
    fun dismiss() {
        val view = web ?: return
        web = null
        forced = false
        SaverIdle.touched(SaverScreen.WIDE, SystemClock.uptimeMillis())
        val holder = layer
        view.animate().alpha(0f).setDuration(FADE_OUT_MS).withEndAction {
            holder?.removeView(view)
            if (web == null) holder?.visibility = View.GONE
            view.destroy()
        }.start()
    }

    private fun blocked(): Boolean {
        val url = screen.webView?.url.orEmpty()
        return !WideScreen.isWideResumed || screen.isDriveLocked() || screen.customView != null ||
                screen.virtualApp.isShown || screen.otherApp.isShown || screen.pairMode || screen.isInputPopupVisible ||
                screen.passengerKeyboard?.isVisible == true || screen.qrOverlayReference?.visibility == View.VISIBLE ||
                screen.voiceCardReference?.visibility == View.VISIBLE || screen.isBtSearchOpen ||
                url.startsWith(LocalPlayer.SETTINGS_URL) ||
                (SaverSettings.homeOnly(screen.carContext, SaverScreen.WIDE) && !url.startsWith(HomePage.BASE_URL))
    }

    private fun check() {
        val now = SystemClock.uptimeMillis()
        if (blocked() && !forced) {
            dismiss()
            SaverIdle.touched(SaverScreen.WIDE, now)
            return
        }
        // Il mouse del telefono mosso dopo l'accensione
        if (web != null) {
            if (SaverIdle.idle(SaverScreen.WIDE, now) < now - shownAt) dismiss()
            return
        }
        if (!due(now)) return
        val page = screen.webView ?: return show()
        page.evaluateJavascript(VIDEO_PLAYING_SCRIPT) { playing ->
            val later = SystemClock.uptimeMillis()
            if (playing == "true") SaverIdle.touched(SaverScreen.WIDE, later)
            else if (due(later) && !blocked()) show()
        }
    }

    private fun due(now: Long): Boolean {
        val context = screen.carContext
        return SaverIdle.due(
            SaverSettings.type(context, SaverScreen.WIDE), SaverSettings.delay(context, SaverScreen.WIDE),
            SaverIdle.idle(SaverScreen.WIDE, now)
        )
    }

    private var shownAt = 0L

    private fun show() {
        val holder = layer ?: return
        if (web != null) return
        holder.removeAllViews()
        val view = createSaverWebView(holder.context, SaverScreen.WIDE).apply { alpha = 0f }
        web = view
        shownAt = SystemClock.uptimeMillis()
        holder.addView(view, FrameLayout.LayoutParams(-1, -1))
        holder.visibility = View.VISIBLE
        view.animate().alpha(1f).setDuration(FADE_IN_MS).start()
        DiagnosticLog.i(
            "Saver",
            "shown on the Wide: ${SaverSettings.type(screen.carContext, SaverScreen.WIDE).key} " +
                    "fit=${SaverSettings.fit(screen.carContext, SaverScreen.WIDE)} margins=${margins.joinToString()}"
        )
    }

    private companion object {
        const val IDLE_TICK_MS = 5_000L
        const val SHOWN_TICK_MS = 500L
        const val FADE_IN_MS = 900L
        const val FADE_OUT_MS = 500L
        const val GESTURE_TAIL_MS = 700L
    }
}
