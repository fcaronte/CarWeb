package com.fcaronte.aabrowser.ui

import android.content.Context
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.FrameLayout
import com.fcaronte.aabrowser.utils.DiagnosticLog

/**
 * La radice della Main in Android Auto: vede i tasti dell'auto prima della pagina e di Compose, per la manopola
 * ([KnobPointer]). Scrive nel registro (anche in rilascio) quello che arriva:
 * per le auto che non possiamo provare è l'unico modo di sapere cosa mandano. Solo codici e numeri.
 */
class CarKnobFrame(context: Context, private val pointer: KnobPointer) : FrameLayout(context) {

    private var logged = 0

    private val touchScreen: Boolean
        get() = resources.configuration.touchscreen != android.content.res.Configuration.TOUCHSCREEN_NOTOUCH

    /** Un tasto dell'auto (anche quelli che arrivano solo all'attività); true se l'ha preso il puntatore. */
    fun carKey(event: KeyEvent): Boolean {
        // Una tastiera vera (il mouse e tastiera Bluetooth del telefono) scrive: non è la manopola, e non si registra. I tasti
        // dell'auto possono arrivare come tastiera virtuale: quelli sì
        val device = event.device
        if (device != null && !device.isVirtual && device.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC) return false
        log("key ${event.keyCode} ${if (event.action == KeyEvent.ACTION_DOWN) "down" else "up"} source=${event.source} touchScreen=$touchScreen")
        return pointer.key(event.keyCode, event.action == KeyEvent.ACTION_DOWN, touchScreen)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = carKey(event) || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        // La rotazione come scorrimento (e il touchpad, se Android Auto lo passa): per ora si registra soltanto
        if (event.source and InputDevice.SOURCE_MOUSE != InputDevice.SOURCE_MOUSE) {
            log("motion action=${event.actionMasked} source=${event.source} v=${event.getAxisValue(MotionEvent.AXIS_VSCROLL)} rotary=${event.getAxisValue(MotionEvent.AXIS_SCROLL)}")
        }
        return super.dispatchGenericMotionEvent(event)
    }

    private fun log(text: String) {
        if (logged >= LOG_LIMIT) return
        logged++
        DiagnosticLog.i(TAG, text)
    }

    private companion object {
        const val TAG = "CarKnob"
        const val LOG_LIMIT = 100
    }
}
