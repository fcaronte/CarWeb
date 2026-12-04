package com.fcaronte.aabrowser.direct

import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import aap_protobuf.service.inputsource.message.PointerActionOuterClass.PointerAction
import aap_protobuf.service.inputsource.message.TouchEventOuterClass.TouchEvent

/**
 * Dai tocchi dell'autoradio (coordinate del suo pannello, [panelWidth] x [panelHeight]) ai `MotionEvent` veri del display
 * virtuale ([displayWidth] x [displayHeight]): più dita, tocco, scorrimento e rilascio, come un touchscreen. Si usa dal solo
 * thread principale.
 */
internal class DirectTouch(
    private val panelWidth: Int,
    private val panelHeight: Int,
    private val displayWidth: Int,
    private val displayHeight: Int,
    // Margini che l'autoradio copre ai lati del video (width_margin / 2, height_margin / 2): con un margine i tocchi arrivano nelle
    // coordinate del riquadro visibile, da 0, e non del video intero (prova in verticale, 29/11/2026: 720x1280 con margine 129,
    // gli angoli davano x 19 e 572, il centro 296): si sommano al margine, senza scala
    private val offsetX: Int = 0,
    private val offsetY: Int = 0,
) {
    private var downTime = 0L

    // Un'autoradio aftermarket può dichiarare un pannello touch sbagliato (log dell'utente, 03/12/2026: dichiarava
    // 1024x600 ma mandava tocchi fino a x=1246, mentre il video vero era 1280x720 — i tocchi corrispondevano a
    // QUELLA misura, non a quella dichiarata). Un tocco oltre i confini dichiarati è la prova che il pannello mente:
    // da quel momento si tratta il tocco come se fosse già nello spazio del video (nessuna scala), per tutta la
    // sessione. Solo nel ramo a scala (offsetX/Y a 0): col margine il pannello non c'entra.
    @Volatile private var panelUnreliable = false

    /** L'evento da consegnare alla vista, o null se il messaggio non si può rifare (azione sconosciuta, senza dita). */
    fun convert(touch: TouchEvent): MotionEvent? {
        val pointers = touch.pointerDataList
        if (pointers.isEmpty()) return null
        if (!panelUnreliable && offsetX <= 0 && offsetY <= 0 &&
            pointers.any { it.x > panelWidth || it.y > panelHeight }
        ) {
            panelUnreliable = true
            Log.w(
                TAG,
                "head unit touch out of the declared panel ($panelWidth x $panelHeight): " +
                    "using the display's own size ($displayWidth x $displayHeight) from now on"
            )
        }
        val action = when (touch.action) {
            PointerAction.ACTION_DOWN -> MotionEvent.ACTION_DOWN
            PointerAction.ACTION_UP -> MotionEvent.ACTION_UP
            PointerAction.ACTION_MOVED -> MotionEvent.ACTION_MOVE
            PointerAction.ACTION_POINTER_DOWN -> MotionEvent.ACTION_POINTER_DOWN
            PointerAction.ACTION_POINTER_UP -> MotionEvent.ACTION_POINTER_UP
            else -> return null
        }
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downTime = now
        val properties = Array(pointers.size) { i ->
            MotionEvent.PointerProperties().apply {
                id = pointers[i].pointerId
                toolType = MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val fromWidth = if (panelUnreliable) displayWidth else panelWidth
        val fromHeight = if (panelUnreliable) displayHeight else panelHeight
        val coords = Array(pointers.size) { i ->
            MotionEvent.PointerCoords().apply {
                x = place(pointers[i].x, fromWidth, displayWidth, offsetX)
                y = place(pointers[i].y, fromHeight, displayHeight, offsetY)
                pressure = 1f
                size = 1f
            }
        }
        // Per i tocchi con più dita l'indice del dito che cambia sta nei bit alti dell'azione
        val encoded = if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
            action or (touch.actionIndex.coerceIn(0, pointers.size - 1) shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        } else {
            action
        }
        return MotionEvent.obtain(
            downTime, now, encoded, pointers.size, properties, coords, 0, 0, 1f, 1f, 0, 0,
            InputDevice.SOURCE_TOUCHSCREEN, 0
        )
    }

    private fun place(value: Int, from: Int, to: Int, offset: Int): Float =
        if (offset > 0) (value + offset).toFloat().coerceIn(0f, (to - 1).toFloat()) else scale(value, from, to)

    private fun scale(value: Int, from: Int, to: Int): Float {
        if (from <= 0) return value.toFloat()
        return (value.toFloat() * to / from).coerceIn(0f, (to - 1).toFloat())
    }

    companion object {
        private const val TAG = "DirectTouch"
    }
}
