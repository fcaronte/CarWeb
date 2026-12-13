// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.ui

import android.os.SystemClock
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.fcaronte.aabrowser.saver.SaverIdle
import com.fcaronte.aabrowser.saver.SaverScreen
import com.fcaronte.aabrowser.saver.SaverSettings
import com.fcaronte.aabrowser.saver.VIDEO_PLAYING_SCRIPT
import com.fcaronte.aabrowser.saver.createSaverWebView
import com.fcaronte.aabrowser.utils.DiagnosticLog
import kotlinx.coroutines.delay

/** Ogni tocco sulla Main conta come presenza, senza toglierlo a chi lo riceve (le pagine, le app del telefono). */
internal fun Modifier.saverTouches(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent(PointerEventPass.Initial)
            SaverIdle.touched(SaverScreen.MAIN, SystemClock.uptimeMillis())
        }
    }
}

/**
 * Il salvaschermo della Main (Android Auto e modalità diretta): dopo l'attesa scelta senza tocchi copre la schermata; il primo
 * tocco lo chiude e basta. [blocked]: c'è qualcosa da non coprire (app del telefono, Android Auto dentro CarWeb, ascolto
 * vocale, Impostazioni, movimento). [page]: la pagina in vista, per non coprire un video che suona.
 */
@Composable
internal fun ScreenSaverOverlay(blocked: Boolean, opened: Any?, page: () -> WebView?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var shown by remember { mutableStateOf(false) }
    val isBlocked by rememberUpdatedState(blocked)
    val currentPage by rememberUpdatedState(page)

    LaunchedEffect(blocked, opened) { shown = false }
    LaunchedEffect(Unit) {
        SaverIdle.touched(SaverScreen.MAIN, SystemClock.uptimeMillis())
        var shownAt = 0L
        fun due() = SaverIdle.due(
            SaverSettings.type(context, SaverScreen.MAIN), SaverSettings.delay(context, SaverScreen.MAIN),
            SaverIdle.idle(SaverScreen.MAIN, SystemClock.uptimeMillis())
        )
        fun show() {
            shown = true
            shownAt = SystemClock.uptimeMillis()
            DiagnosticLog.i("Saver", "shown on the Main: ${SaverSettings.type(context, SaverScreen.MAIN).key}")
        }
        while (true) {
            // A salvaschermo acceso si guarda spesso: i tasti dell'auto e il mouse non sono tocchi sulla vista
            delay(if (shown) 500L else 5_000L)
            val now = SystemClock.uptimeMillis()
            if (isBlocked || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                shown = false
                SaverIdle.touched(SaverScreen.MAIN, now)
            } else if (shown) {
                if (SaverIdle.idle(SaverScreen.MAIN, now) < now - shownAt) shown = false
            } else if (due()) {
                val view = currentPage()
                if (view == null) show() else view.evaluateJavascript(VIDEO_PLAYING_SCRIPT) { playing ->
                    if (playing == "true") SaverIdle.touched(SaverScreen.MAIN, SystemClock.uptimeMillis())
                    else if (due() && !isBlocked && !shown) show()
                }
            }
        }
    }

    AnimatedVisibility(visible = shown, enter = fadeIn(tween(900)), exit = fadeOut(tween(500)), modifier = modifier) {
        Box(
            modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    // Tutto il gesto resta qui: chiude il salvaschermo e non preme niente sotto
                    awaitFirstDown(pass = PointerEventPass.Initial).consume()
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                    shown = false
                }
            }
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx -> FrameLayout(ctx).apply { addView(createSaverWebView(ctx, SaverScreen.MAIN)) } },
                onRelease = { frame ->
                    (frame.getChildAt(0) as? WebView)?.let {
                        frame.removeView(it)
                        it.destroy()
                    }
                },
            )
        }
    }
}
