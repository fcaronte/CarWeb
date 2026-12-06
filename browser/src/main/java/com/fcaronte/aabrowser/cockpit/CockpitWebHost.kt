// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.cockpit

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import com.fcaronte.aabrowser.utils.DiagnosticLog as Log
import android.view.Surface
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout

/**
 * Prototipo "invia al cockpit" (07/12/2026): una WebView su un display virtuale che scrive nella [Surface] del
 * cluster di Android Auto, con la stessa tecnica della Wide (`WideScreen.createVirtualDisplayAndPresentation`).
 * La WebView è sua e non di una scheda della Main: questa non compone niente quando è dietro (vedi PROJECT_MEMORY).
 * Solo thread principale.
 */
class CockpitWebHost(
    private val context: Context,
    /** Fuori da Android Auto (modalità diretta) la finestra è di tipo presentazione privata, come quella della Main. */
    private val privateWindow: Boolean = false,
) {
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var webView: WebView? = null
    private var shownUrl: String? = null

    /** La superficie del cluster è disponibile (o ha cambiato misure): crea tutto, o la riattacca. */
    @SuppressLint("SetJavaScriptEnabled")
    fun attach(surface: Surface, width: Int, height: Int, dpi: Int) {
        if (!surface.isValid || width <= 0 || height <= 0) return
        val existing = display
        if (existing != null) {
            runCatching {
                existing.surface = surface
                existing.resize(width, height, dpi)
            }.onFailure { Log.w(TAG, "attach: swap failed, recreating: $it") }.onSuccess { return }
            release()
        }
        val manager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val vd = manager.createVirtualDisplay(
            "CarWebCockpit", width, height, dpi, surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
        )
        display = vd
        val target = vd.display ?: return
        presentation = object : Presentation(context, target) {
            override fun onCreate(savedInstanceState: Bundle?) {
                super.onCreate(savedInstanceState)
                if (privateWindow) window?.setType(WindowManager.LayoutParams.TYPE_PRIVATE_PRESENTATION)
                // Il contesto della presentazione (non quello di chi ci chiama): è quello che sta sul suo display
                val frame = FrameLayout(this.context)
                val view = WebView(this.context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                }
                webView = view
                frame.addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setContentView(frame)
                showCurrent()
            }
        }.also { it.show() }
        Log.i(TAG, "attached ${width}x$height dpi=$dpi")
    }

    /** Mostra la pagina del [CockpitSource] se c'è, altrimenti la schermata a riposo. */
    fun showCurrent() {
        val view = webView ?: return
        val url = CockpitSource.url
        if (url == shownUrl && view.url != null) return
        shownUrl = url
        if (url == null) {
            view.loadDataWithBaseURL(null, IDLE_PAGE, "text/html", "utf-8", null)
        } else {
            view.loadUrl(url)
        }
    }

    fun detach() {
        runCatching { display?.surface = null }
    }

    fun release() {
        runCatching { webView?.destroy() }
        runCatching { presentation?.dismiss() }
        runCatching { display?.release() }
        webView = null
        presentation = null
        display = null
        shownUrl = null
    }

    private companion object {
        const val TAG = "CockpitWebHost"
        const val IDLE_PAGE = "<html><body style='margin:0;background:#101010;color:#fff;font-family:sans-serif;" +
            "display:flex;align-items:center;justify-content:center;height:100vh'>" +
            "<div style='font-size:20vh;font-weight:bold'>CarWeb</div></body></html>"
    }
}
