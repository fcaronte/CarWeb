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
import androidx.compose.runtime.DisposableEffect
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
import com.fcaronte.aabrowser.saver.SaverTest
import com.fcaronte.aabrowser.saver.SaverType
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
internal fun ScreenSaverOverlay(
    automatic: Boolean, blocked: Boolean, opened: Any?, page: () -> WebView?, modifier: Modifier = Modifier,
    /** Schermo del dispositivo (smartphone, stereo Android): parte da solo se l'utente ha acceso «anche sullo schermo di questo dispositivo». */
    onDevice: Boolean = false,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var shown by remember { mutableStateOf(false) }
    // Acceso dal tasto «Prova» delle Impostazioni: resta anche dove l'avviso lo coprirebbe, fino al primo tocco
    var forced by remember { mutableStateOf(false) }
    val shownAtMs = remember { longArrayOf(0L) }
    val isCarScreen by rememberUpdatedState(automatic)
    val isDeviceScreen by rememberUpdatedState(onDevice)
    DisposableEffect(Unit) {
        // Solo la copia in vista risponde (la Main del telefono e quella dell'auto possono esserci insieme)
        val start: () -> Boolean = start@{
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@start false
            shownAtMs[0] = SystemClock.uptimeMillis()
            forced = true
            shown = true
            true
        }
        SaverTest.register(SaverScreen.MAIN, start)
        onDispose { SaverTest.unregister(SaverScreen.MAIN, start) }
    }
    PhoneBackHandler(enabled = shown) { shown = false; forced = false }
    val isBlocked by rememberUpdatedState(blocked)
    val currentPage by rememberUpdatedState(page)

    LaunchedEffect(blocked, opened) { if (!forced) shown = false }

    LaunchedEffect(Unit) {
        SaverIdle.touched(SaverScreen.MAIN, SystemClock.uptimeMillis())
        fun due() = SaverIdle.due(
            SaverSettings.type(context, SaverScreen.MAIN), SaverSettings.delay(context, SaverScreen.MAIN),
            SaverIdle.idle(SaverScreen.MAIN, SystemClock.uptimeMillis())
        )
        fun show() {
            shown = true
            shownAtMs[0] = SystemClock.uptimeMillis()
            DiagnosticLog.i("Saver", "shown on the Main: ${SaverSettings.type(context, SaverScreen.MAIN).key}")
        }
        // Perché non parte (una riga a ogni cambio, senza indirizzi): nel registro dell'utente non c'era nessuna traccia
        var why = ""
        var ticks = 0
        fun note(reason: String) {
            if (reason != why) {
                why = reason
                DiagnosticLog.i("Saver", "Main: not shown: $reason (type=${SaverSettings.type(context, SaverScreen.MAIN).key}, " +
                        "wait=${SaverSettings.delay(context, SaverScreen.MAIN)}s, homeOnly=${SaverSettings.homeOnly(context, SaverScreen.MAIN)})")
            }
        }
        var wasAutomatic = false
        while (true) {
            // A salvaschermo acceso si guarda spesso: i tasti dell'auto e il mouse non sono tocchi sulla vista
            delay(if (shown) 500L else 5_000L)
            val now = SystemClock.uptimeMillis()
            // L'interruttore del dispositivo si rilegge a ogni giro (non è uno stato di Compose)
            val isAutomatic = isCarScreen || (isDeviceScreen && SaverSettings.onDevice(context))
            // Appena diventa automatico l'attesa riparte da adesso: prima restava quella accumulata mentre non lo era (registro
            // del 21/12/2026: acceso l'interruttore, il salvaschermo partiva e ripartiva subito, senza tocchi che lo chiudessero)
            if (isAutomatic && !wasAutomatic) SaverIdle.touched(SaverScreen.MAIN, now)
            wasAutomatic = isAutomatic
            if (!shown && ++ticks % 6 == 0) {
                DiagnosticLog.i("Saver", "Main: waiting: idle=${SaverIdle.idle(SaverScreen.MAIN, now) / 1000}s " +
                        "wait=${SaverSettings.delay(context, SaverScreen.MAIN)}s blocked=$isBlocked automatic=$isAutomatic " +
                        "type=${SaverSettings.type(context, SaverScreen.MAIN).key}")
            }
            if (!shown) forced = false
            // La copia sul telefono non decide niente da sola: e non deve azzerare l'attesa dell'auto (l'attesa è una sola)
            if (!isAutomatic && !forced) {
                shown = false
            } else if ((isBlocked && !forced) || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                if (isAutomatic && SaverSettings.type(context, SaverScreen.MAIN) != SaverType.OFF) {
                    note(if (isBlocked) "blocked by the screen or the state" else "Main not started")
                }
                shown = false
                SaverIdle.touched(SaverScreen.MAIN, now)
            } else if (shown) {
                if (SaverIdle.idle(SaverScreen.MAIN, now) < now - shownAtMs[0]) {
                    shown = false
                    if (forced) DiagnosticLog.i("Saver", "Main: closed by a touch or key after ${now - shownAtMs[0]} ms")
                }
            } else if (!isAutomatic) {
                note("not an automatic screen (phone)")
            } else if (due()) {
                val view = currentPage()
                DiagnosticLog.i("Saver", "Main: due, checking the page (page=${view != null})")
                if (view == null) show() else view.evaluateJavascript(VIDEO_PLAYING_SCRIPT) { playing ->
                    if (playing == "true") {
                        note("a video with sound is playing")
                        SaverIdle.touched(SaverScreen.MAIN, SystemClock.uptimeMillis())
                    } else if (due() && !isBlocked && !shown) show()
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
