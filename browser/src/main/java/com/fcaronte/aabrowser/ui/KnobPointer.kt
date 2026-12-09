package com.fcaronte.aabrowser.ui

import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import com.fcaronte.aabrowser.input.BtInput
import com.fcaronte.aabrowser.input.BtInputRouter
import com.fcaronte.aabrowser.input.CarPad

/**
 * Manopola e touchpad dell'auto (auto senza schermo da toccare, come l'MMI di Audi) sulla Main, in modalità diretta e in
 * Android Auto: un puntatore come quello del mouse Bluetooth. Il touchpad e le frecce lo spostano, la pressione della manopola
 * (o un tocco sul pad) è il clic, la rotazione scorre sotto il puntatore, Indietro è il passo indietro della Main. Solo dal
 * thread principale.
 *
 * [window] = la radice della finestra dell'auto; [covered] = le fasce coperte dall'auto (sinistra, sopra, destra, sotto).
 */
class KnobPointer(
    window: () -> View?,
    shown: () -> Boolean,
    private val covered: () -> List<Int> = { listOf(0, 0, 0, 0) },
    private val main: Handler = Handler(Looper.getMainLooper()),
) {
    private val target = MainBtTarget(window, shown)
    private var x = -1f
    private var y = -1f
    private var visible = false
    private var pressed = false

    private val hideLater = Runnable { if (!pressed) hide() }

    /**
     * Un tasto dell'auto; false = non è nostro e resta quello di sempre. Con uno schermo da toccare ([touchScreen]) frecce,
     * conferma e Indietro sono nostri solo con il puntatore già in vista (o sempre Indietro, se [backAlways]).
     */
    fun key(code: Int, down: Boolean, touchScreen: Boolean, backAlways: Boolean = false): Boolean = when (code) {
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_UP_LEFT, KeyEvent.KEYCODE_DPAD_DOWN_LEFT, KeyEvent.KEYCODE_DPAD_UP_RIGHT,
        KeyEvent.KEYCODE_DPAD_DOWN_RIGHT -> arrow(code, down, touchScreen)

        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> select(down, touchScreen)

        // La manopola come tasti invece che come rotazione
        KeyEvent.KEYCODE_NAVIGATE_PREVIOUS, KeyEvent.KEYCODE_NAVIGATE_NEXT -> {
            if (down) rotate(if (code == KeyEvent.KEYCODE_NAVIGATE_NEXT) 1 else -1)
            true
        }

        KeyEvent.KEYCODE_BACK -> (backAlways || visible) && target.isInFront() &&
            (!down || target.shortcut(BtInput.Shortcut.BACK))

        else -> false
    }

    fun rotate(delta: Int) {
        if (!show()) return
        target.wheel(x, y, 0f, -delta.toFloat())
    }

    fun gesture(gesture: CarPad.Gesture) {
        if (!show()) return
        when (gesture) {
            is CarPad.Gesture.Move -> {
                val width = target.size()?.get(0) ?: return
                move(gesture.dx * width, gesture.dy * width)
            }

            is CarPad.Gesture.Scroll -> target.wheel(x, y, gesture.horizontal, gesture.vertical)
            CarPad.Gesture.Tap -> {
                target.pointer(x, y, BtInputRouter.PointerAction.DOWN)
                target.pointer(x, y, BtInputRouter.PointerAction.UP)
            }
        }
    }

    fun hide() {
        main.removeCallbacks(hideLater)
        if (pressed) {
            pressed = false
            target.pointer(x, y, BtInputRouter.PointerAction.UP)
        }
        if (visible) {
            visible = false
            target.cursor(x, y, false)
        }
    }

    private fun arrow(code: Int, down: Boolean, touchScreen: Boolean): Boolean {
        if (touchScreen && !visible) return false
        if (!down) return true
        val wasVisible = visible
        if (!show() || !wasVisible) return true
        val step = (target.size()?.get(0) ?: return true) / 24f
        val dx = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP_LEFT, KeyEvent.KEYCODE_DPAD_DOWN_LEFT -> -step
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN_RIGHT -> step
            else -> 0f
        }
        val dy = when (code) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_UP_LEFT, KeyEvent.KEYCODE_DPAD_UP_RIGHT -> -step
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN_LEFT, KeyEvent.KEYCODE_DPAD_DOWN_RIGHT -> step
            else -> 0f
        }
        move(dx, dy)
        return true
    }

    // La pressione della manopola: clic nel punto del puntatore (tenuta = pressione prolungata)
    private fun select(down: Boolean, touchScreen: Boolean): Boolean {
        if (touchScreen && !visible) return false
        if (down) {
            // La prima pressione senza puntatore in vista lo mostra soltanto: non si clicca alla cieca
            val wasVisible = visible
            if (show() && wasVisible && !pressed) {
                pressed = true
                target.pointer(x, y, BtInputRouter.PointerAction.DOWN)
            }
        } else if (pressed) {
            pressed = false
            target.pointer(x, y, BtInputRouter.PointerAction.UP)
            show()
        }
        return true
    }

    private fun move(dx: Float, dy: Float) {
        val (width, height) = target.size() ?: return
        // Il puntatore resta nella parte che l'auto non copre con i suoi tasti
        val (left, top, right, bottom) = covered()
        x = (x + dx).coerceIn(left.toFloat(), (width - 1 - right).coerceAtLeast(left).toFloat())
        y = (y + dy).coerceIn(top.toFloat(), (height - 1 - bottom).coerceAtLeast(top).toFloat())
        if (pressed) target.pointer(x, y, BtInputRouter.PointerAction.MOVE)
        target.cursor(x, y, true)
    }

    private fun show(): Boolean {
        if (!target.isInFront()) return false
        val (width, height) = target.size() ?: return false
        if (x < 0f || x >= width || y >= height) {
            val centre = BtInput.centre(width, height)
            x = centre.x
            y = centre.y
        }
        visible = true
        target.cursor(x, y, true)
        main.removeCallbacks(hideLater)
        main.postDelayed(hideLater, BtInput.CURSOR_HIDE_MS)
        return true
    }
}
