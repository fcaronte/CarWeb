// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.smartphone

import android.view.MotionEvent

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
                if (segments.isNotEmpty()) {
                    val duration = (event.eventTime - state.lastTouchTime).coerceIn(16L, 200L)
                    ScreenMirrorAccessibilityService.moveFingers(segments, duration)
                }
                state.lastTouchTime = event.eventTime
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                when (val result = tracker.up(event.getPointerId(event.actionIndex))) {
                    is MirrorTouchTracker.UpResult.Tap -> ScreenMirrorAccessibilityService.tap(result.x, result.y)
                    is MirrorTouchTracker.UpResult.EndDrag -> ScreenMirrorAccessibilityService.moveFingers(listOf(result.segment), 16L)
                    null -> Unit
                }
            }
            MotionEvent.ACTION_CANCEL -> tracker.cancelAll()
        }
    }
}
