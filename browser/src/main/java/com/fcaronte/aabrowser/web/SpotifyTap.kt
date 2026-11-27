package com.fcaronte.aabrowser.web

import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.webkit.WebView

/**
 * Su Spotify un click da script non fa partire l'audio (serve un tocco vero dell'utente). Lo script della ricerca lascia
 * in `window.__aabSpotifyTap` il punto della canzone da toccare (pixel CSS); qui si guarda ogni secondo se c'è e si
 * manda alla WebView un tocco come quello del dito.
 */
object SpotifyTap {
    private const val SCRIPT =
        "(function(){var t=window.__aabSpotifyTap;if(!t)return '';window.__aabSpotifyTap=null;" +
            "return t.x+','+t.y+','+(window.devicePixelRatio||1);})()"

    fun watch(webView: WebView, onTap: (Boolean) -> Unit = {}) {
        var n = 0
        fun poll() {
            n++
            webView.evaluateJavascript(SCRIPT) { raw ->
                val parts = raw?.trim('"').orEmpty().split(',')
                if (parts.size == 3) {
                    val x = parts[0].toFloatOrNull()
                    val y = parts[1].toFloatOrNull()
                    val dpr = parts[2].toFloatOrNull()
                    if (x != null && y != null && dpr != null) {
                        webView.settings.mediaPlaybackRequiresUserGesture = false
                        onTap(true)
                        try {
                            tap(webView, x * dpr, y * dpr)
                        } finally {
                            onTap(false)
                        }
                        Log.i("SpotifyFill", "real tap sent at ${(x * dpr).toInt()},${(y * dpr).toInt()} (view ${webView.width}x${webView.height})")
                        return@evaluateJavascript
                    }
                }
                if (n < 45) webView.postDelayed({ poll() }, 1000)
            }
        }
        webView.postDelayed({ poll() }, 1000)
    }

    private fun tap(webView: WebView, x: Float, y: Float) {
        val downTime = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            webView.dispatchTouchEvent(event)
            event.recycle()
        }
    }
}
