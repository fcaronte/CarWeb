package com.fcaronte.aabrowser.ui

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.compose.runtime.MutableState
import androidx.compose.ui.geometry.Offset
import com.fcaronte.aabrowser.input.BtInput
import com.fcaronte.aabrowser.input.BtInputRouter
import com.fcaronte.aabrowser.input.DrivingState
import kotlin.math.hypot

/**
 * La Main in auto come destinazione del mouse e della tastiera Bluetooth del telefono ([BtInputRouter]). Il pulsante sinistro
 * diventa un dito sulla finestra dell'auto (gli stessi tocchi che manda l'auto: premere, trascinare, lasciare), anche la
 * rotellina e le due dita del trackpad (un dito che trascina) e i tasti vanno a quello che ha il focus nella finestra (la pagina o un campo di testo). Gli
 * eventi entrano dalla radice della finestra come quelli veri, quindi li ricevono anche le schede delle app del telefono
 * sullo schermo virtuale. Il puntatore si disegna in [BtCursorOverlay]; i tasti rapidi li esegue `MainScreen`.
 *
 * [decor] = la radice della finestra dell'auto, [isResumed] = la Main è davanti sull'auto.
 */
open class MainBtTarget(
    private val decor: () -> View?,
    private val isResumed: () -> Boolean,
    private val cursorState: MutableState<Offset?> = BtCursor.position,
) : BtInputRouter.Target {

    override val label = "CarWeb"

    private var downTime = 0L
    private val main = Handler(Looper.getMainLooper())
    private var dragX = 0f
    private var dragY = 0f
    private var pendingX = 0f
    private var pendingY = 0f
    private var dragging = false
    private val lift = Runnable { endScroll() }

    override fun size(): IntArray? = decor()?.takeIf { it.width > 0 && it.height > 0 }?.let { intArrayOf(it.width, it.height) }

    // In movimento, senza la Modalità passeggero, la Main è coperta: il mouse e la tastiera non passano sotto la copertura
    override fun isInFront(): Boolean = isResumed() && !DrivingState.isLocked

    override fun cursor(x: Float, y: Float, visible: Boolean) {
        cursorState.value = if (visible) Offset(x, y) else null
    }

    override fun pointer(x: Float, y: Float, action: BtInputRouter.PointerAction) {
        endScroll()
        touch(x, y, action)
    }

    private fun touch(x: Float, y: Float, action: BtInputRouter.PointerAction) {
        val view = decor() ?: return
        val now = SystemClock.uptimeMillis()
        val motion = when (action) {
            BtInputRouter.PointerAction.DOWN -> {
                downTime = now
                MotionEvent.ACTION_DOWN
            }

            BtInputRouter.PointerAction.MOVE -> MotionEvent.ACTION_MOVE
            BtInputRouter.PointerAction.UP -> MotionEvent.ACTION_UP
        }
        // Un dito vero sul touchscreen, come i tocchi dell'auto: pagine, schede di Compose e viste delle app li prendono tutti
        val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 1f })
        val event = MotionEvent.obtain(
            downTime, now, motion, 1, properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
        )
        try {
            view.dispatchTouchEvent(event)
        } catch (e: Exception) {
            Log.w(TAG, "pointer $action: ${e.javaClass.simpleName}")
        } finally {
            event.recycle()
        }
    }

    // La rotellina e le due dita diventano un dito che trascina: l'evento di rotellina non faceva scorrere la Main in auto
    // (segnalazione dell'12/12/2026: con due dita niente, con tocco e trascinamento sì)
    override fun wheel(x: Float, y: Float, horizontal: Float, vertical: Float) {
        val density = decor()?.resources?.displayMetrics?.density ?: return
        val moveX = -horizontal * BtInput.WHEEL_STEP_DP * density
        val moveY = vertical * BtInput.WHEEL_STEP_DP * density
        main.removeCallbacks(lift)
        if (!dragging) {
            pendingX += moveX
            pendingY += moveY
            // Il dito scende solo quando lo spostamento è già da trascinamento: uno più corto sarebbe un tocco (un clic)
            if (hypot(pendingX, pendingY) >= SCROLL_START_DP * density) {
                dragging = true
                dragX = x
                dragY = y
                touch(dragX, dragY, BtInputRouter.PointerAction.DOWN)
                dragX += pendingX
                dragY += pendingY
                touch(dragX, dragY, BtInputRouter.PointerAction.MOVE)
            }
        } else {
            dragX += moveX
            dragY += moveY
            touch(dragX, dragY, BtInputRouter.PointerAction.MOVE)
        }
        main.postDelayed(lift, LIFT_MS)
    }

    private fun endScroll() {
        main.removeCallbacks(lift)
        pendingX = 0f
        pendingY = 0f
        if (!dragging) return
        dragging = false
        touch(dragX, dragY, BtInputRouter.PointerAction.UP)
    }

    override fun key(event: KeyEvent): Boolean {
        val view = decor() ?: return false
        return try {
            // Senza nessuna vista con il focus i tasti non andrebbero da nessuna parte: si dà il focus alla prima che lo prende
            // (di solito la schermata di Compose, e Tab, frecce e Invio muovono e usano i suoi tasti). Una pagina ha il suo
            // dopo un clic
            if (event.action == KeyEvent.ACTION_DOWN && view.findFocus() == null) view.requestFocus()
            view.dispatchKeyEvent(event)
        } catch (e: Exception) {
            Log.w(TAG, "key: ${e.javaClass.simpleName}")
            false
        }
    }

    override fun shortcut(shortcut: BtInput.Shortcut): Boolean = BtShortcuts.send(shortcut)

    /** La Main si ferma: il puntatore non resta disegnato. */
    fun release() {
        cursorState.value = null
    }

    private companion object {
        const val TAG = "BtInput"
        const val SCROLL_START_DP = 16f
        const val LIFT_MS = 150L
    }
}
