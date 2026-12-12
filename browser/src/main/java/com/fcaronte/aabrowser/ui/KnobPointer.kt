package com.fcaronte.aabrowser.ui

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import com.fcaronte.aabrowser.input.BtInput
import com.fcaronte.aabrowser.input.BtInputRouter
import com.fcaronte.aabrowser.input.CarPad
import com.fcaronte.aabrowser.input.KeyGlide

/**
 * Manopola e touchpad dell'auto (auto senza schermo da toccare, come l'MMI di Audi) sulla Main, in modalità diretta e in
 * Android Auto: un puntatore come quello del mouse Bluetooth. Il touchpad e le frecce lo spostano (tenute premute, di continuo:
 * [KeyGlide]), la pressione della manopola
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

    // La freccia tenuta premuta (0 = nessuna), da quando, e verso dove
    private var glideCode = 0
    private var glideSince = 0L
    private var glideX = 0
    private var glideY = 0
    // Quanto si è già mosso con questa pressione (in larghezze dello schermo), e se la pressione muove o mostra soltanto
    private var glided = 0f
    private var glideMoves = false
    private val glide = object : Runnable {
        override fun run() {
            val held = SystemClock.uptimeMillis() - glideSince
            val width = target.size()?.get(0)
            if (held > KeyGlide.MAX_MS || width == null || !show()) {
                stopGlide()
                return
            }
            glided += KeyGlide.step(held)
            val step = KeyGlide.step(held) * width
            move(glideX * step, glideY * step)
            main.postDelayed(this, KeyGlide.TICK_MS)
        }
    }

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
        stopGlide()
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
        if (!down) {
            if (code == glideCode) {
                // Un colpetto breve muove comunque di un minimo
                if (glideMoves && glided < KeyGlide.TAP_STEP) target.size()?.get(0)?.let { width ->
                    val rest = (KeyGlide.TAP_STEP - glided) * width
                    move(glideX * rest, glideY * rest)
                }
                stopGlide()
            }
            return true
        }
        // La ripetizione che manda l'auto mentre il tasto è ancora giù: ci pensa già il movimento continuo
        if (code == glideCode) return true
        stopGlide()
        val wasVisible = visible
        if (!show()) return true
        val dx = when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP_LEFT, KeyEvent.KEYCODE_DPAD_DOWN_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN_RIGHT -> 1
            else -> 0
        }
        val dy = when (code) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_UP_LEFT, KeyEvent.KEYCODE_DPAD_UP_RIGHT -> -1
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN_LEFT, KeyEvent.KEYCODE_DPAD_DOWN_RIGHT -> 1
            else -> 0
        }
        glideCode = code
        glideSince = SystemClock.uptimeMillis()
        glideX = dx
        glideY = dy
        glided = 0f
        glideMoves = wasVisible
        // La prima pressione senza puntatore in vista lo mostra soltanto: si muove se la si tiene giù
        main.postDelayed(glide, if (wasVisible) KeyGlide.TICK_MS else KeyGlide.DELAY_MS)
        return true
    }

    private fun stopGlide() {
        glideCode = 0
        main.removeCallbacks(glide)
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
