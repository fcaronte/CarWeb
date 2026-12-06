package com.fcaronte.aabrowser.smartphone

import android.os.Handler
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import com.fcaronte.aabrowser.utils.DiagnosticLog
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Trasforma i gesti di Android Auto in flussi di tocchi veri per il display di un'app.
 *
 * Alla Wide l'host non passa i tocchi: gira un suo riconoscitore di gesti e chiama la schermata con un tocco (un punto),
 * scorrimenti (le distanze, come `GestureDetector`: posizione prima meno posizione dopo), un fling (la velocità) e
 * passi di pizzico, ma **mai la posizione del dito durante un trascinamento**. Allora:
 *  - **tocco**: giù e su nel punto, a [TAP_MS] di distanza;
 *  - **scorrimento**: un dito messo al centro dell'area, spostato prima oltre la soglia di tocco nella direzione dello
 *    scorrimento (le viste la tolgono, così nessuna distanza va persa), poi di ogni distanza; tenuto giù con un nudge finché non si ferma davvero, alzato dopo [IDLE_END_MS]
 *    l'ultimo passo o al bordo del display (il passo dopo riparte dal centro);
 *  - **fling**: poche mosse veloci alla velocità data e poi su, così il VelocityTracker dell'app vede un fling;
 *  - **pizzico**: due dita attorno al punto, a distanza moltiplicata per ogni fattore, tenute giù nello stesso modo.
 *
 * Tutto gira sul thread di [handler], in ordine; ogni gesto nuovo chiude prima quello di prima. [sink] riceve l'evento e
 * lo copia se lo tiene (qui viene riciclato appena dopo).
 */
class VirtualTouch(private val handler: Handler, private val sink: (MotionEvent) -> Unit) {

    private var width = 1
    private var height = 1
    private var slop = 10f
    private var edgeMargin = 0f
    private var centerX = 0f
    private var centerY = 0f
    private var mode = IDLE
    private var generation = 0
    private var downTime = 0L
    private var x = 0f // il dito (tocco e scorrimento) o il centro del pizzico
    private var y = 0f
    private var span = 0f // metà della distanza fra le dita del pizzico

    private val end = Runnable { endNow() }
    private val properties = arrayOf(MotionEvent.PointerProperties(), MotionEvent.PointerProperties())
    private val coords = arrayOf(MotionEvent.PointerCoords(), MotionEvent.PointerCoords())

    init {
        for (i in 0..1) {
            properties[i].id = i
            properties[i].toolType = MotionEvent.TOOL_TYPE_FINGER
            coords[i].pressure = 1f
            coords[i].size = 1f
        }
    }

    /** Misure del display e densità: da qui la soglia di tocco e il punto da cui parte lo scorrimento (il centro). */
    fun area(width: Int, height: Int, dpi: Int) {
        handler.post {
            endNow()
            this.width = max(1, width)
            this.height = max(1, height)
            slop = 10f * dpi / 160f // un po' più degli 8 dp di soglia di ViewConfiguration
            // Mai un tocco esatto sul bordo: il gesto di sistema a scorrimento dal margine (Indietro/Home) lo vede e
            // cancella il tocco in corso sull'app bersaglio, lasciando il nostro dispatchGesture a continuare uno
            // stroke di una sessione che il sistema ha già tagliato via — rifiutato per sempre fino al riavvio del
            // telefono (segnalato dall'utente, 06/12/2026: pizzico/trascinamento che arriva al bordo, poi più niente;
            // nel log di sistema, nell'istante esatto: "InputDispatcher: ... t=0 +(-96,1080)" e subito dopo
            // "HoneySpace.GestureInputHandler: reset" / "InputSession: close" sull'app che stava mostrando)
            edgeMargin = EDGE_MARGIN_DP * dpi / 160f
            centerX = clampX(this.width / 2f)
            centerY = clampY(this.height / 2f)
        }
    }

    fun click(px: Float, py: Float) {
        handler.post {
            endNow()
            x = clampX(px)
            y = clampY(py)
            begin(TAP)
            handler.postDelayed(end, TAP_MS)
        }
    }

    /** Distanze di uno scorrimento di Android Auto (posizione prima meno posizione dopo). */
    fun scroll(dx: Float, dy: Float) {
        handler.post {
            if (mode != DRAG) startDrag(-dx, -dy)
            markRealActivity()
            if (moveBy(-dx, -dy)) endNow() else scheduleIdleCheck()
        }
    }

    /** Velocità del dito in pixel al secondo. */
    fun fling(vx: Float, vy: Float) {
        handler.post {
            if (mode != DRAG) startDrag(vx, vy)
            handler.removeCallbacks(end)
            flingStep(generation, vx, vy, 0)
        }
    }

    // Zoom a un dito (tocco e tieni, poi scorri su/giù): al posto del pizzico vero (due dita, tolto dal mirroring
    // senza Shizuku perché instabile su alcuni telefoni, 06/12/2026), molte app (mappe) riconoscono anche un doppio
    // tocco seguito da un trascinamento verticale senza alzare il dito. Mai alzato da [end] in automatico: lo
    // decide solo chi chiama [releaseHeld], restando giù quanto serve.
    fun pressAndHold(px: Float, py: Float) {
        handler.post {
            endNow()
            x = clampX(px)
            y = clampY(py)
            begin(DRAG)
            handler.removeCallbacks(end)
        }
    }

    /** Sposta il dito già giù (vedi [pressAndHold]) di queste distanze. Niente se non c'è un dito giù da muovere. */
    fun moveHeld(dx: Float, dy: Float) {
        handler.post {
            if (mode != DRAG) return@post
            markRealActivity()
            moveBy(dx, dy)
            scheduleIdleCheck()
        }
    }

    /** Alza il dito tenuto giù da [pressAndHold]. */
    fun releaseHeld() {
        handler.post { endNow() }
    }

    fun scale(focusX: Float, focusY: Float, factor: Float) {
        handler.post {
            if (factor <= 0f || factor.isNaN()) return@post
            if (mode != PINCH) {
                endNow()
                x = clampX(focusX)
                y = clampY(focusY)
                span = max(slop * 4, min(width, height) / 8f)
                begin(PINCH)
            }
            markRealActivity()
            x = clampX(focusX)
            y = clampY(focusY)
            span = max(slop, min(span * factor, max(width, height) / 2f))
            emitTwo(MotionEvent.ACTION_MOVE)
            scheduleIdleCheck()
        }
    }

    /** Alza ogni dito subito (la superficie sparisce, l'app cambia). */
    fun cancel() {
        handler.post { endNow() }
    }

    // ------------------------------------------------------------------ solo sul thread del gestore

    private fun startDrag(dirX: Float, dirY: Float) {
        endNow()
        x = centerX
        y = centerY
        begin(DRAG)
        val length = hypot(dirX, dirY)
        if (length > 0f) moveBy(dirX / length * slop, dirY / length * slop)
    }

    private fun flingStep(gen: Int, vx: Float, vy: Float, index: Int) {
        if (gen != generation || mode != DRAG) return
        val dt = FLING_STEP_MS / 1000f
        if (moveBy(vx * dt, vy * dt) || index + 1 >= FLING_STEPS) {
            endNow()
        } else {
            handler.postDelayed({ flingStep(gen, vx, vy, index + 1) }, FLING_STEP_MS)
        }
    }

    /** Sposta il dito del trascinamento; true se ha toccato il bordo del display. */
    private fun moveBy(dx: Float, dy: Float): Boolean {
        val nextX = x + dx
        val nextY = y + dy
        x = clampX(nextX)
        y = clampY(nextY)
        emitOne(MotionEvent.ACTION_MOVE, x, y)
        return x != nextX || y != nextY
    }

    // La vera causa, vista chiaramente nei log del 06/12/2026 (prove dell'utente): mai la posizione, mai la durata
    // di un tocco tenuto giù, ma il RIAVVIO di uno stroke troppo a ridosso della fine del precedente — nel log si
    // vede sempre lo stesso schema, alza-e-rimette-giù nello stesso millisecondo ("action=6/1" poi "action=0/5"),
    // seguito un istante dopo da "gesture cancelled by the system": l'Accessibilità non fa in tempo a smaltire la
    // coda del gesto appena finito prima che ne arrivi uno nuovo. Ogni nuovo inizio di stroke passa da [begin], che
    // aspetta [RESTART_GAP_MS] dalla fine dell'ultimo prima di mandare davvero il dito giù.
    //
    // KEEP-ALIVE (06/12/2026, da un'app concorrente di mirroring decompilata dall'utente: il suo metodo equivalente
    // non alza mai il dito per inattività, lo CONTINUA con un movimento di 1px): invece di alzare il dito dopo
    // [IDLE_END_MS] di fermo (fine vera = un riavvio vero, il caso rischioso), lo stroke resta giù e
    // si manda un nudge minuscolo ogni [KEEPALIVE_PING_MS] ([scheduleIdleCheck]/[onIdleTick]), così l'Accessibilità
    // lo considera ancora "vivo" senza mai davvero alzarlo e rimetterlo giù. Il dito si alza per davvero solo dopo
    // [IDLE_END_MS] di fermo vero (l'host ha smesso di mandare qualunque cosa): a quel punto un prossimo gesto è
    // comunque un riavvio genuino, non una pausa in mezzo a uno scorrimento.
    private var pendingBegin: Runnable? = null
    private var lastEndAt = 0L
    private var lastRealActivityAt = 0L
    private var nudgeSign = 1f
    private val idleCheck = Runnable { onIdleTick() }

    private fun markRealActivity() {
        lastRealActivityAt = SystemClock.uptimeMillis()
    }

    private fun scheduleIdleCheck() {
        handler.removeCallbacks(end)
        handler.removeCallbacks(idleCheck)
        handler.postDelayed(idleCheck, KEEPALIVE_PING_MS)
    }

    private fun onIdleTick() {
        if (mode != DRAG && mode != PINCH) return
        if (SystemClock.uptimeMillis() - lastRealActivityAt >= IDLE_END_MS) {
            endNow()
            return
        }
        nudgeSign = -nudgeSign
        moveBy(nudgeSign, 0f)
        handler.postDelayed(idleCheck, KEEPALIVE_PING_MS)
    }

    private fun begin(newMode: Int) {
        pendingBegin?.let { handler.removeCallbacks(it) }
        generation++
        mode = newMode
        loggedEdgeX = false
        loggedEdgeY = false
        val gen = generation
        val wait = RESTART_GAP_MS - (SystemClock.uptimeMillis() - lastEndAt)
        val dispatchDown = Runnable {
            pendingBegin = null
            if (gen != generation) return@Runnable
            downTime = SystemClock.uptimeMillis()
            if (newMode == PINCH) {
                emitOne(MotionEvent.ACTION_DOWN, x - span, y)
                emitTwo(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT))
            } else {
                emitOne(MotionEvent.ACTION_DOWN, x, y)
            }
        }
        if (wait > 0) {
            pendingBegin = dispatchDown
            handler.postDelayed(dispatchDown, wait)
        } else {
            dispatchDown.run()
        }
    }

    /** Finisce il gesto in corso; vero se c'era davvero un dito giù da alzare (mai se il giù vero era ancora in attesa). */
    private fun endNow() {
        handler.removeCallbacks(end)
        handler.removeCallbacks(idleCheck)
        val pending = pendingBegin
        if (pending != null) {
            // Il dito giù vero non è ancora stato mandato (in attesa di [RESTART_GAP_MS]): niente da alzare,
            // si annulla solo l'attesa. Mandare qui un UP senza un DOWN prima confonderebbe l'app bersaglio.
            handler.removeCallbacks(pending)
            pendingBegin = null
        } else if (mode == PINCH) {
            emitTwo(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT))
            emitOne(MotionEvent.ACTION_UP, clampX(x - span), y)
        } else if (mode != IDLE) {
            emitOne(MotionEvent.ACTION_UP, x, y)
        }
        if (mode != IDLE) lastEndAt = SystemClock.uptimeMillis()
        mode = IDLE
        generation++
    }

    private fun emitOne(action: Int, px: Float, py: Float) {
        coords[0].x = clampX(px)
        coords[0].y = clampY(py)
        send(action, 1)
    }

    private fun emitTwo(action: Int) {
        coords[0].x = clampX(x - span)
        coords[0].y = y
        coords[1].x = clampX(x + span)
        coords[1].y = y
        send(action, 2)
    }

    private var lastMoveSent = 0L

    // Nel log del 06/12/2026 (prova dell'utente, al centro dello schermo, non al bordo) un gesto durato ~575ms ha
    // lasciato una scia di "gesture completed" che ha continuato ad arrivare per altri ~550ms DOPO che il dito era
    // già stato alzato: la coda di dispatchGesture dell'Accessibilità restava indietro quanto il gesto stesso, mai
    // svuotata. Il gesto SUCCESSIVO, iniziato mentre quella coda era ancora piena, è stato cancellato dal sistema
    // dopo pochi millisecondi — mai un problema di bordo, di rotazione o di durata del singolo tocco, ma di quanti
    // `dispatchGesture` si accumulano: l'host manda una posizione ogni 15-20ms, troppo spesso per l'Accessibilità.
    // I MOVE (mai i DOWN/UP, che contano) si diradano qui a non più di uno ogni [MOVE_THROTTLE_MS].
    private fun send(action: Int, pointers: Int) {
        if (action == MotionEvent.ACTION_MOVE) {
            val now = SystemClock.uptimeMillis()
            if (now - lastMoveSent < MOVE_THROTTLE_MS) return
            lastMoveSent = now
        }
        val event = MotionEvent.obtain(
            downTime, SystemClock.uptimeMillis(), action, pointers, properties, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
        )
        try {
            sink(event)
        } catch (error: Exception) {
            // Mai lasciare che un errore qui (dispatchGesture, continueStroke) salga fino al chiamante (il
            // gestore dei gesti dell'host): un'eccezione non presa lì bloccherebbe ogni tocco dopo, nello stesso
            // modo in cui si bloccava senza mai riaversi (06/12/2026).
            DiagnosticLog.w("VirtualTouch", "send failed: ${error.javaClass.simpleName} ${error.message}")
        } finally {
            event.recycle()
        }
    }

    // Conferma se un trascinamento raggiunge DAVVERO il margine (il tetto del log di [WideVirtualApp] tagliava via la
    // coda di un trascinamento lungo, segnalato dall'utente il 06/12/2026: l'ultima riga vista era quasi un secondo
    // prima della cancellazione del sistema, senza mai mostrare se il dito era arrivato al bordo). Una riga sola per
    // lato per gesto (si resetta in [begin]), mai a ogni passo: un dito tenuto sul margine lo richiederebbe altrimenti.
    private var loggedEdgeX = false
    private var loggedEdgeY = false

    private fun clampX(value: Float): Float {
        val clamped = max(edgeMargin, min(width - 1f - edgeMargin, value))
        if (clamped != value && !loggedEdgeX) {
            loggedEdgeX = true
            DiagnosticLog.i("VirtualTouch", "edge X reached: wanted=$value clamped=$clamped width=$width margin=$edgeMargin")
        }
        return clamped
    }

    private fun clampY(value: Float): Float {
        val clamped = max(edgeMargin, min(height - 1f - edgeMargin, value))
        if (clamped != value && !loggedEdgeY) {
            loggedEdgeY = true
            DiagnosticLog.i("VirtualTouch", "edge Y reached: wanted=$value clamped=$clamped height=$height margin=$edgeMargin")
        }
        return clamped
    }

    companion object {
        const val TAP_MS = 40L
        private const val FLING_STEP_MS = 8L
        private const val FLING_STEPS = 4
        private const val EDGE_MARGIN_DP = 32f
        // Alzati ancora il 06/12/2026 (richiesta dell'utente, "abbassiamo ancora i tempi per evitare di
        // incartare tutto"): più spazio fra la fine di uno stroke e l'inizio del prossimo (RESTART_GAP_MS) e
        // meno MOVE al secondo (MOVE_THROTTLE_MS), per lasciare più margine alla coda di dispatchGesture.
        private const val RESTART_GAP_MS = 150L
        private const val MOVE_THROTTLE_MS = 150L
        // Keep-alive (vedi sopra moveBy/onIdleTick): un nudge ogni KEEPALIVE_PING_MS tiene lo stroke vivo senza
        // alzare il dito; solo dopo IDLE_END_MS di fermo vero il dito si alza per davvero.
        private const val KEEPALIVE_PING_MS = 220L
        private const val IDLE_END_MS = 2500L
        private const val IDLE = 0
        private const val TAP = 1
        private const val DRAG = 2
        private const val PINCH = 3
    }
}
