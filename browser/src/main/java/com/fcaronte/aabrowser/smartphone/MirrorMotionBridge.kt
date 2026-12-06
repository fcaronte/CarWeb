// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.smartphone

import android.os.SystemClock
import android.view.MotionEvent
import kotlin.math.hypot

/**
 * Un `MotionEvent` (vero, dal tocco della vista nella Main; sintetico da [VirtualTouch] nella Wide, già nello spazio
 * del telefono) dentro [MirrorTouchTracker] e [ScreenMirrorAccessibilityService]: la stessa logica serve a entrambe
 * le schermate, che differiscono solo per come arrivano le coordinate del punto (la Main le scala dalla vista col suo
 * `phonePoint`, la Wide le passa come sono perché [VirtualTouch.area] è già nella misura del telefono).
 */
object MirrorMotionBridge {

    /** L'orario dell'ultimo evento di questo tocco, per la durata dei segmenti di [ScreenMirrorAccessibilityService.moveFingers]. */
    class State {
        var lastTouchTime = 0L
        // Pizzico vero a due dita (vedi sotto): distanza del frame prima (0 = non ancora misurata), fattore
        // accumulato da sparare come colpo sintetico, e orario dell'ultimo colpo.
        internal var pinchDist = 0f
        internal var pinchAccum = 1f
        internal var lastPinchBurstAt = 0L
    }

    /**
     * Smista [event] su [tracker]: giù/su/scorrimento diventano tap o `moveFingers` dell'Accessibilità. [point] dà la
     * posizione del dito [index] nello spazio del telefono (di serie, l'identità: l'evento è già in quello spazio).
     * Niente succede senza [ScreenMirrorAccessibilityService.isRunning] (il mirroring resta di sola visione).
     */
    fun dispatch(
        tracker: MirrorTouchTracker,
        event: MotionEvent,
        state: State,
        point: (MotionEvent, Int) -> Pair<Float, Float> = { e, i -> e.getX(i) to e.getY(i) },
    ) {
        if (!ScreenMirrorAccessibilityService.isRunning()) return
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                val (x, y) = point(event, index)
                tracker.down(event.getPointerId(index), x, y)
                state.lastTouchTime = event.eventTime
            }
            MotionEvent.ACTION_MOVE -> {
                val points = (0 until event.pointerCount).associate { i -> event.getPointerId(i) to point(event, i) }
                val segments = tracker.move(points)
                if (points.size >= 2) {
                    // Due dita vere insieme (pizzico): mai `moveFingers` continuo su due stroke alla volta, rompe la
                    // coda dei gesti dell'Accessibilità esattamente come nella Wide (06/12/2026, vedi
                    // WideVirtualApp.onScale) — lì l'host dà solo un fattore, qui invece arrivano le due dita vere,
                    // quindi lo stesso colpo sintetico a scatti si ricava dalla distanza vera fra le due punte.
                    pinchBurstFromPoints(points, state)
                } else {
                    if (segments.isNotEmpty()) {
                        val duration = (event.eventTime - state.lastTouchTime).coerceIn(16L, 200L)
                        ScreenMirrorAccessibilityService.moveFingers(segments, duration)
                    }
                    state.pinchDist = 0f
                    state.pinchAccum = 1f
                }
                state.lastTouchTime = event.eventTime
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                state.pinchDist = 0f
                state.pinchAccum = 1f
                when (val result = tracker.up(event.getPointerId(event.actionIndex))) {
                    is MirrorTouchTracker.UpResult.Tap -> ScreenMirrorAccessibilityService.tap(result.x, result.y)
                    is MirrorTouchTracker.UpResult.EndDrag -> ScreenMirrorAccessibilityService.moveFingers(listOf(result.segment), 16L)
                    null -> Unit
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                tracker.cancelAll()
                state.pinchDist = 0f
                state.pinchAccum = 1f
            }
        }
    }

    private fun pinchBurstFromPoints(points: Map<Int, Pair<Float, Float>>, state: State) {
        val (x1, y1) = points.values.elementAt(0)
        val (x2, y2) = points.values.elementAt(1)
        val dist = hypot(x2 - x1, y2 - y1)
        val midX = (x1 + x2) / 2f
        val midY = (y1 + y2) / 2f
        if (state.pinchDist <= 0f) {
            state.pinchDist = dist
            return
        }
        val factor = dist / state.pinchDist
        state.pinchDist = dist
        if (factor <= 0f || factor.isNaN()) return
        state.pinchAccum *= factor
        val now = SystemClock.uptimeMillis()
        if (now - state.lastPinchBurstAt < PINCH_BURST_COOLDOWN_MS) return
        if (state.pinchAccum > PINCH_BURST_THRESHOLD || state.pinchAccum < 1f / PINCH_BURST_THRESHOLD) {
            ScreenMirrorAccessibilityService.pinchBurst(midX, midY, PINCH_BURST_SPAN_PX, state.pinchAccum > 1f)
            state.pinchAccum = 1f
            state.lastPinchBurstAt = now
        }
    }

    private const val PINCH_BURST_THRESHOLD = 1.15f
    private const val PINCH_BURST_COOLDOWN_MS = 500L
    private const val PINCH_BURST_SPAN_PX = 220f
}
