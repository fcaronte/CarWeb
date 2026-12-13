package com.fcaronte.aabrowser.ui

import android.content.Context
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.FrameLayout
import com.fcaronte.aabrowser.input.CarPad
import com.fcaronte.aabrowser.saver.SaverIdle
import com.fcaronte.aabrowser.saver.SaverScreen
import com.fcaronte.aabrowser.utils.DiagnosticLog

/**
 * La radice della Main in Android Auto: vede i tasti dell'auto prima della pagina e di Compose, per la manopola e il
 * touchpad ([KnobPointer]). Scrive nel registro (anche in rilascio) quello che arriva:
 * per le auto che non possiamo provare è l'unico modo di sapere cosa mandano. Solo codici e numeri.
 */
class CarKnobFrame(context: Context, private val pointer: KnobPointer) : FrameLayout(context) {

    private var logged = 0
    private var padLogged = 0
    private var padMoves = 0

    private var pad: CarPad? = null

    // L'ultimo evento del touchpad: l'Audi ha mandato ognuno due volte
    private var lastPad: List<Number> = emptyList()

    private val touchScreen: Boolean
        get() = resources.configuration.touchscreen != android.content.res.Configuration.TOUCHSCREEN_NOTOUCH

    /** Un tasto dell'auto (anche quelli che arrivano solo all'attività); true se l'ha preso il puntatore. */
    fun carKey(event: KeyEvent): Boolean {
        // Una tastiera vera (il mouse e tastiera Bluetooth del telefono) scrive: non è la manopola, e non si registra. I tasti
        // dell'auto possono arrivare come tastiera virtuale: quelli sì
        val device = event.device
        if (device != null && !device.isVirtual && device.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC) return false
        SaverIdle.touched(SaverScreen.MAIN, SystemClock.uptimeMillis())
        log("key ${event.keyCode} ${if (event.action == KeyEvent.ACTION_DOWN) "down" else "up"} source=${event.source} touchScreen=$touchScreen")
        return pointer.key(event.keyCode, event.action == KeyEvent.ACTION_DOWN, touchScreen)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = carKey(event) || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_TOUCHPAD)) {
            touchpad(event)
            return true
        }
        // La rotazione come scorrimento, se Android Auto la passa: per ora si registra soltanto
        if (event.source and InputDevice.SOURCE_MOUSE != InputDevice.SOURCE_MOUSE) {
            log("motion action=${event.actionMasked} source=${event.source} v=${event.getAxisValue(MotionEvent.AXIS_VSCROLL)} rotary=${event.getAxisValue(MotionEvent.AXIS_SCROLL)}")
        }
        return super.dispatchGenericMotionEvent(event)
    }

    // Il touchpad dell'auto (visto nel log di un'Audi, 11/12/2026): un dito sposta il puntatore, due scorrono. Il tocco
    // sul pad non è un clic: non si sa se l'auto manda anche il tasto di conferma, e sarebbero due clic
    private fun touchpad(event: MotionEvent) {
        val seen = listOf(event.actionMasked, event.eventTime, event.x, event.y)
        if (seen == lastPad) return
        lastPad = seen
        SaverIdle.touched(SaverScreen.MAIN, SystemClock.uptimeMillis())
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> CarPad.Action.DOWN
            MotionEvent.ACTION_MOVE -> CarPad.Action.MOVE
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> CarPad.Action.UP
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> CarPad.Action.FINGERS
            else -> return
        }
        val width = event.device?.getMotionRange(MotionEvent.AXIS_X, InputDevice.SOURCE_TOUCHPAD)?.max?.toInt() ?: 0
        logPad(event, action, width)
        val points = (0 until event.pointerCount).map { event.getX(it).toInt() to event.getY(it).toInt() }
        val handler = pad ?: CarPad(width, tapSelects = true).also { pad = it }
        handler.handle(action, points, event.eventTime)?.let { pointer.gesture(it) }
    }

    // Coordinate del pad (non dello schermo), per tarare la velocità: inizio e fine del dito, un movimento ogni dieci
    private fun logPad(event: MotionEvent, action: CarPad.Action, width: Int) {
        if (action == CarPad.Action.MOVE && padMoves++ % 10 != 0) return
        if (padLogged >= LOG_LIMIT) return
        padLogged++
        DiagnosticLog.i(TAG, "touchpad $action n=${event.pointerCount} x=${event.x.toInt()} y=${event.y.toInt()} width=$width")
    }

    private fun log(text: String) {
        if (logged >= LOG_LIMIT) return
        logged++
        DiagnosticLog.i(TAG, text)
    }

    private companion object {
        const val TAG = "CarKnob"
        const val LOG_LIMIT = 200
    }
}
