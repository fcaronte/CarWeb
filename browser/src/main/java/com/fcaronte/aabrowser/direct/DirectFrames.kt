package com.fcaronte.aabrowser.direct

import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.ComposeView
import com.fcaronte.aabrowser.utils.DiagnosticLog
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Chi ridisegna l'interfaccia di CarWeb sullo schermo dell'auto. Di suo Compose aspetta i fotogrammi delle animazioni del
 * sistema, che alcuni telefoni (Samsung: «stop animation in background states») fermano quando l'app non ha schermate visibili
 * sul telefono, per esempio a schermo spento: l'auto restava ferma su «Collegamento ad Android Auto…» finché non si riaccendeva
 * il telefono, perché il riquadro del video non nasceva mai (registro del 12/12/2026). Qui il fotogramma arriva dal sistema se
 * c'è, altrimenti da un timer. Solo thread principale.
 */
internal class DirectFrames {
    private val clock = FallbackFrameClock()
    private val context = Dispatchers.Main + clock
    private val scope = CoroutineScope(context)
    private val recomposer = Recomposer(context)

    init {
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
    }

    /** Prima di `setContent`. */
    fun attach(view: ComposeView) = view.setParentCompositionContext(recomposer)

    fun release() {
        recomposer.cancel()
        scope.cancel()
    }

    private class FallbackFrameClock : MonotonicFrameClock {
        private val handler = Handler(Looper.getMainLooper())
        private var stalled = false

        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            val time = suspendCancellableCoroutine { waiting ->
                val choreographer = Choreographer.getInstance()
                var done = false
                lateinit var timer: Runnable
                val frame = Choreographer.FrameCallback { nanos ->
                    if (done) return@FrameCallback
                    done = true
                    handler.removeCallbacks(timer)
                    report(false)
                    waiting.resume(nanos)
                }
                timer = Runnable {
                    if (done) return@Runnable
                    done = true
                    choreographer.removeFrameCallback(frame)
                    report(true)
                    waiting.resume(System.nanoTime())
                }
                choreographer.postFrameCallback(frame)
                handler.postDelayed(timer, FALLBACK_MS)
                waiting.invokeOnCancellation {
                    handler.post {
                        choreographer.removeFrameCallback(frame)
                        handler.removeCallbacks(timer)
                    }
                }
            }
            return onFrame(time)
        }

        // Solo ai cambi: dice nel registro se su quel telefono le animazioni si sono fermate
        private fun report(now: Boolean) {
            if (now == stalled) return
            stalled = now
            DiagnosticLog.i("DirectProjection", if (now) "no system animation frames: drawing with the timer" else "system animation frames are back")
        }
    }

    private companion object {
        const val FALLBACK_MS = 48L
    }
}
