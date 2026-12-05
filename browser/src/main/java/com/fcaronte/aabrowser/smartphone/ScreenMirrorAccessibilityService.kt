// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.smartphone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import com.fcaronte.aabrowser.utils.DiagnosticLog as Log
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
        Log.i(TAG, "connected")
    }

    override fun onDestroy() {
        // Se questo capita mentre il mirroring è ancora in uso, i tocchi dopo spariscono senza che l'app lo veda
        // (segnalato dall'utente, 05/12/2026: "sembrava andare poi ad un tratto ha smesso di rispondere", nessuna
        // traccia nel log perché prima tap()/moveFingers() fallivano in silenzio)
        Log.i(TAG, "destroyed (disconnected by the user or by the system)")
        if (instance === this) instance = null
        strokes[0] = null
        strokes[1] = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        Log.i(TAG, "interrupted")
    }

    companion object {
        private const val TAG = "ScreenMirrorAccessibility"

        @Volatile
        private var instance: ScreenMirrorAccessibilityService? = null

        fun isRunning(): Boolean = instance != null

        // Il primo tocco perso per servizio non connesso si segna nel log; i successivi no (altrimenti ogni tocco
        // dopo la disconnessione ne scriverebbe uno): si azzera quando il servizio si riconnette
        @Volatile
        private var loggedMissingService = false

        private fun missingService(): Boolean {
            if (!loggedMissingService) {
                loggedMissingService = true
                Log.w(TAG, "touch ignored: the accessibility service is not connected")
            }
            return false
        }

        // `dispatchGesture` che torna vero dice solo che il sistema ha accettato la richiesta, non che il gesto sia
        // arrivato a destinazione: un tocco accettato ma poi `onCancelled` (schermo spento, un altro gesto arrivato
        // nel frattempo, l'app bersaglio che non lo riceve) sparisce senza nessuna traccia se non si guarda anche
        // l'esito del callback (segnalato dall'utente, 05/12/2026: "il tocco non arriva nell'app" nonostante i tasti
        // Indietro/Home/Recenti, che usano `performGlobalAction` e non `dispatchGesture`, funzionassero)
        private var gestureResultsLogged = 0

        private val resultCallback = object : android.accessibilityservice.AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (gestureResultsLogged < 40) {
                    gestureResultsLogged++
                    Log.i(TAG, "gesture completed")
                }
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                Log.w(TAG, "gesture cancelled by the system")
            }
        }

        /** Un tocco nel punto ([x], [y]) in pixel dello schermo del telefono. Vero se il gesto è partito. */
        fun tap(x: Float, y: Float): Boolean {
            val service = instance ?: return missingService()
            loggedMissingService = false
            val path = Path().apply { moveTo(x, y) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, TAP_DURATION_MS))
                .build()
            val started = try {
                service.dispatchGesture(gesture, resultCallback, null)
            } catch (error: Exception) {
                Log.w(TAG, "dispatchGesture failed: ${error.javaClass.simpleName} ${error.message}")
                false
            }
            if (!started) Log.w(TAG, "tap rejected by dispatchGesture")
            return started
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
            val service = instance ?: return missingService()
            loggedMissingService = false
            if (moves.isEmpty()) return false
            val builder = GestureDescription.Builder()
            try {
                for (move in moves) {
                    val path = Path().apply { moveTo(move.fromX, move.fromY); lineTo(move.toX, move.toY) }
                    val previous = strokes[move.slot]
                    val stroke = previous?.continueStroke(path, 0, durationMs, move.willContinue)
                        ?: GestureDescription.StrokeDescription(path, 0, durationMs, move.willContinue)
                    strokes[move.slot] = if (move.willContinue) stroke else null
                    builder.addStroke(stroke)
                }
            } catch (error: Exception) {
                // `continueStroke` può rifiutare uno stroke che il sistema non considera più continuabile (un
                // pizzico che finisce in un momento storto): senza questo try/catch l'eccezione saliva fino al
                // chiamante (il gestore del tocco della Wide, chiamato dall'host), senza nessuna riga nel nostro
                // log, e lasciava `strokes` con un riferimento vecchio che bloccava anche i tocchi dopo
                // (segnalato dall'utente, 05/12/2026: "provato un tocco con 2 dita... poi ha smesso di funzionare
                // anche il singolo tocco")
                Log.w(TAG, "continueStroke failed: ${error.javaClass.simpleName} ${error.message}")
                strokes[0] = null
                strokes[1] = null
                return false
            }
            val started = try {
                service.dispatchGesture(builder.build(), resultCallback, null)
            } catch (error: Exception) {
                Log.w(TAG, "dispatchGesture failed: ${error.javaClass.simpleName} ${error.message}")
                strokes[0] = null
                strokes[1] = null
                false
            }
            if (!started) Log.w(TAG, "move rejected by dispatchGesture")
            return started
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
