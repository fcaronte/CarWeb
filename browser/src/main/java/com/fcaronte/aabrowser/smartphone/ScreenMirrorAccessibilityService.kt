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
        // Il tetto di "gesture completed" non si azzerava da solo (una variabile dell'object, viva per tutto il
        // processo): due prove nella stessa sessione dell'app sembravano fermarsi allo stesso numero di successi
        // prima della cancellazione, ma era solo perché il log dei successi aveva già smesso di scrivere da un pezzo
        // (segnalato dall'utente, 06/12/2026, e scoperto riletto il codice: coincidenza del tetto, non un limite
        // vero di Android). Ora si azzera a ogni (ri)connessione, così una nuova prova riparte sempre da zero.
        gestureResultsLogged = 0
        consecutiveCancels = 0
        touchJammed = false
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

        // Il sistema (su alcuni telefoni Samsung, visto nei log del 06/12/2026) può mettersi a rifiutare ogni
        // gesto per un po', indipendentemente da noi: prima l'utente lo scopriva solo provando a toccare senza
        // risultato, senza nessun avviso, finendo per riavviare il telefono "a tentativi". Tre cancellazioni di
        // fila senza nessun successo in mezzo = "bloccato": lo si dice subito (vedi [WideVirtualApp]) invece di
        // lasciare che l'utente se ne accorga da solo; un solo successo lo sblocca di nuovo.
        @Volatile
        var touchJammed = false
            private set
        private var consecutiveCancels = 0
        var onJamChanged: ((Boolean) -> Unit)? = null

        private val resultCallback = object : android.accessibilityservice.AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (gestureResultsLogged < 200) {
                    gestureResultsLogged++
                    Log.i(TAG, "gesture completed")
                }
                consecutiveCancels = 0
                if (touchJammed) {
                    touchJammed = false
                    onJamChanged?.invoke(false)
                }
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                Log.w(TAG, "gesture cancelled by the system")
                consecutiveCancels++
                if (consecutiveCancels >= 3 && !touchJammed) {
                    touchJammed = true
                    Log.w(TAG, "touch jammed: 3 cancellations in a row")
                    onJamChanged?.invoke(true)
                }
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
            if (!started) {
                // `dispatchGesture` che torna false (rifiutato, nessuna eccezione) lasciava comunque `strokes[]`
                // con il riferimento appena assegnato qui sopra (`willContinue`): il tocco dopo avrebbe continuato
                // uno stroke che il sistema ha già scartato, probabile causa del blocco visto dall'utente
                // (06/12/2026). Un'app concorrente di mirroring (decompilata dall'utente, letta il 06/12/2026) fa
                // la stessa cosa: azzera il suo stroke salvato appena `dispatchGesture` torna false, non solo
                // sull'eccezione.
                Log.w(TAG, "move rejected by dispatchGesture")
                strokes[0] = null
                strokes[1] = null
            }
            return started
        }

        /**
         * Chiude per davvero uno stroke a un dito ancora "in corso" (`willContinue=true`, da [moveFingers]) prima di
         * un pizzico vero: [pinchBurst] non lo continua mai (non passa da [strokes]), quindi senza questa chiusura lo
         * stroke di prima resta aperto lato sistema e blocca i tocchi a un dito dopo, finché un altro gesto qualunque
         * non lo libera per caso (segnalato dall'utente, 06/12/2026: "quando uso le 2 dita poi sembra smettere di
         * andare il tocco singolo... come se rimanga un tocco a 2 dita sospeso e finché non finisce non sblocca il
         * dito singolo"). Il punto d'arrivo del path non conta (`continueStroke` parte sempre da dove finiva lo
         * stroke precedente): basta un segmento di 1 ms con `willContinue=false`.
         */
        private fun endOpenStrokes() {
            if (strokes[0] == null && strokes[1] == null) return
            val builder = GestureDescription.Builder()
            var any = false
            try {
                for (slot in 0..1) {
                    val previous = strokes[slot] ?: continue
                    val path = Path().apply { moveTo(0f, 0f); lineTo(0f, 0f) }
                    builder.addStroke(previous.continueStroke(path, 0, 1L, false))
                    any = true
                }
            } catch (error: Exception) {
                Log.w(TAG, "endOpenStrokes continueStroke failed: ${error.javaClass.simpleName} ${error.message}")
                strokes[0] = null
                strokes[1] = null
                return
            }
            strokes[0] = null
            strokes[1] = null
            if (!any) return
            try {
                instance?.dispatchGesture(builder.build(), resultCallback, null)
            } catch (error: Exception) {
                Log.w(TAG, "endOpenStrokes dispatchGesture failed: ${error.javaClass.simpleName} ${error.message}")
            }
        }

        /**
         * Un pizzico sintetico: un solo colpo di [PINCH_BURST_MS], mai continuato con `continueStroke`. Stesso schema
         * di un'app concorrente di mirroring (decompilata dall'utente, letta il 06/12/2026, `MirrorAccessibilityService`
         * con `RunnableC0293et` caso 3): non prova mai a seguire il pizzico vero dito per dito nel tempo (quello rompe
         * la coda dei gesti dell'Accessibilità, vedi [moveFingers]), ma costruisce due stroke di durata fissa una sola
         * volta e li lascia andare, senza nemmeno salvarli in [strokes] (non c'è niente da continuare dopo). Chiude
         * prima ogni stroke a un dito ancora aperto ([endOpenStrokes]). Vero se il gesto è partito.
         */
        fun pinchBurst(x: Float, y: Float, spanPx: Float, zoomIn: Boolean): Boolean {
            endOpenStrokes()
            val service = instance ?: return missingService()
            loggedMissingService = false
            val half = spanPx.coerceAtLeast(20f) / 2f
            val near = half * 0.4f
            val (start, end) = if (zoomIn) near to half else half to near
            val path1 = Path().apply { moveTo(x - start, y); lineTo(x - end, y) }
            val path2 = Path().apply { moveTo(x + start, y); lineTo(x + end, y) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path1, 0, PINCH_BURST_MS))
                .addStroke(GestureDescription.StrokeDescription(path2, 0, PINCH_BURST_MS))
                .build()
            val started = try {
                service.dispatchGesture(gesture, resultCallback, null)
            } catch (error: Exception) {
                Log.w(TAG, "pinchBurst dispatchGesture failed: ${error.javaClass.simpleName} ${error.message}")
                false
            }
            if (!started) Log.w(TAG, "pinchBurst rejected by dispatchGesture")
            return started
        }

        /** Il tasto Indietro di sistema, per quando il mirroring non ha un suo modo di tornare indietro. */
        fun back(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_BACK) ?: false

        /** Il tasto Home di sistema: senza un display virtuale (mirroring), è la sola strada per tornare al launcher. */
        fun home(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_HOME) ?: false

        /** Le app recenti (multitasking) di sistema. */
        fun recents(): Boolean = instance?.performGlobalAction(GLOBAL_ACTION_RECENTS) ?: false

        private const val TAP_DURATION_MS = 50L
        private const val PINCH_BURST_MS = 200L
    }
}
