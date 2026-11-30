// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.smartphone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.accessibility.AccessibilityEvent

/**
 * Serve solo al mirroring senza Shizuku (Altre App): simula i tocchi sullo schermo del telefono per l'app mostrata
 * specchiata in auto. Non legge il contenuto dello schermo (`canRetrieveWindowContent` false nella configurazione):
 * l'unica cosa che fa è `dispatchGesture`. L'utente la attiva a mano nelle Impostazioni di Accessibilità di Android.
 */
class ScreenMirrorAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        strokes[0] = null
        strokes[1] = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    companion object {
        @Volatile
        private var instance: ScreenMirrorAccessibilityService? = null

        fun isRunning(): Boolean = instance != null

        /** Un tocco nel punto ([x], [y]) in pixel dello schermo del telefono. Vero se il gesto è partito. */
        fun tap(x: Float, y: Float): Boolean {
            val service = instance ?: return false
            val path = Path().apply { moveTo(x, y) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, TAP_DURATION_MS))
                .build()
            return service.dispatchGesture(gesture, null, null)
        }

        // Lo stroke in corso di ogni dito (0 e 1, per il pizzico): null = quel dito non sta scorrendo in questo momento
        private val strokes = arrayOfNulls<GestureDescription.StrokeDescription>(2)

        /**
         * Un segmento di uno o due dita insieme (il pizzico vuole le due dita nello STESSO `dispatchGesture`, mai due
         * chiamate separate: non si muoverebbero insieme). Ogni voce di [moves] continua lo stroke del suo dito se è
         * già in corso ([MirrorTouchTracker.Segment.willContinue] falso = il dito si alza qui, ultimo segmento) o ne
         * comincia uno nuovo. Vero se il gesto è partito.
         */
        fun moveFingers(moves: List<MirrorTouchTracker.Segment>, durationMs: Long): Boolean {
            val service = instance ?: return false
            if (moves.isEmpty()) return false
            val builder = GestureDescription.Builder()
            for (move in moves) {
                val path = Path().apply { moveTo(move.fromX, move.fromY); lineTo(move.toX, move.toY) }
                val previous = strokes[move.slot]
                val stroke = previous?.continueStroke(path, 0, durationMs, move.willContinue)
                    ?: GestureDescription.StrokeDescription(path, 0, durationMs, move.willContinue)
                strokes[move.slot] = if (move.willContinue) stroke else null
                builder.addStroke(stroke)
            }
            return service.dispatchGesture(builder.build(), null, null)
        }

        /** Il tasto Indietro di sistema, per quando il mirroring non ha un suo modo di tornare indietro. */
        fun back(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_BACK) ?: false

        /** Il tasto Home di sistema: senza un display virtuale (mirroring), è la sola strada per tornare al launcher. */
        fun home(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_HOME) ?: false

        /** Le app recenti (multitasking) di sistema. */
        fun recents(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_RECENTS) ?: false

        private const val TAP_DURATION_MS = 50L
    }
}
