package com.fcaronte.aabrowser.input

import android.os.Build
import com.fcaronte.aabrowser.saver.SaverIdle
import com.fcaronte.aabrowser.saver.SaverScreen
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.fcaronte.aabrowser.settings.AppSettings

/**
 * Smista il mouse e la tastiera Bluetooth del telefono, e il suo schermo usato come trackpad ([PhoneTrackpad]), verso lo
 * schermo dell'auto che è davanti (la Main o la Wide).
 *
 * Chi riceve è `BtInputActivity`, sul telefono: finché è aperta cattura il puntatore (movimenti relativi, pulsanti,
 * rotellina) e i tasti, e li passa qui. Qui il puntatore ha una posizione sola, nelle coordinate dello schermo che lo riceve,
 * con la velocità scelta nelle Impostazioni; i pulsanti diventano premere e lasciare (il sinistro) o un comando (destro e
 * laterali: indietro e avanti), i tasti diventano tasti rapidi ([BtInput.shortcutFor]) o vanno alla pagina così come sono.
 * Gli schermi dell'auto si registrano ([register]) quando sono davanti all'utente e si tolgono quando non lo sono più.
 *
 * Solo dal thread principale. Nei log solo coordinate e nomi di tasti, mai indirizzi.
 */
object BtInputRouter {

    private const val TAG = "BtInput"

    // Le prime righe di log di ogni apertura bastano a capire cosa è arrivato e dove è andato
    private const val LOG_LIMIT = 40
    private const val SCROLL_LOG_LIMIT = 8

    // Quanto percorso del dito (in dp del telefono) attraversa lo schermo dell'auto, a velocità 100%
    private const val PAD_SPAN_DP = 360f
    private const val TAP_PRESS_MS = 40L

    enum class PointerAction { DOWN, MOVE, UP }

    /** Uno schermo dell'auto che riceve l'input. */
    interface Target {
        /** Il nome mostrato sul telefono ("CarWeb", "CarWebWide"). */
        val label: String

        /** Tra gli schermi davanti vince quello con la priorità più alta (la modalità diretta contiene la CarWeb di dentro). */
        val priority: Int get() = 0

        /** Larghezza e altezza in pixel della superficie su cui si muove il puntatore; null finché non c'è. */
        fun size(): IntArray?

        /** Davanti all'utente adesso e usabile (non coperto dall'avviso di guida): altrimenti non riceve niente. */
        fun isInFront(): Boolean

        /** Il puntatore va disegnato in ([x], [y]) se [visible], altrimenti nascosto. */
        fun cursor(x: Float, y: Float, visible: Boolean)

        /** Il pulsante sinistro: premuto, trascinato (con il pulsante premuto) e lasciato, nel punto indicato. */
        fun pointer(x: Float, y: Float, action: PointerAction)

        /** La rotellina in ([x], [y]): scatti orizzontali (positivi a destra) e verticali (positivi verso l'alto). */
        fun wheel(x: Float, y: Float, horizontal: Float, vertical: Float)

        /** Un tasto per la pagina o il campo che ha il focus; true se l'ha preso. */
        fun key(event: KeyEvent): Boolean

        /** Un comando di navigazione; false se qui non esiste (le schede nella Wide). */
        fun shortcut(shortcut: BtInput.Shortcut): Boolean
    }

    private val targets = ArrayList<Target>()
    private val handler = Handler(Looper.getMainLooper())
    private var current: Target? = null
    private var x = 0f
    private var y = 0f
    private var buttons = 0
    private var primaryDown = false

    // I tasti rapidi già eseguiti alla pressione: anche le ripetizioni e il rilascio restano fuori dalla pagina
    private val consumedKeys = HashSet<Int>()
    private var logged = 0

    // Il clic del trackpad: il pulsante si lascia un attimo dopo averlo premuto, come un mouse vero
    private var tapRelease: Runnable? = null

    private val hideCursor = Runnable {
        if (!primaryDown) current?.cursor(x, y, false)
    }

    private var screenOpen = false

    /**
     * La schermata del telefono è aperta e c'è una tastiera vera collegata: in auto si scrive con quella, e il riquadro e la
     * tastiera dei campi di testo non servono. Col solo trackpad (o un mouse) invece compaiono come sempre.
     */
    val capturing: Boolean
        get() = screenOpen && hasKeyboard()

    private fun hasKeyboard(): Boolean = InputDevice.getDeviceIds().any { id ->
        val device = InputDevice.getDevice(id)
        device != null && !device.isVirtual && (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || device.isExternal) &&
            device.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
    }

    // Il mouse e la tastiera del telefono contano come presenza per il salvaschermo delle due schermate
    private fun saverTouched() {
        val now = android.os.SystemClock.uptimeMillis()
        SaverScreen.entries.forEach { SaverIdle.touched(it, now) }
    }

    fun register(target: Target) {
        if (target !in targets) targets.add(target)
    }

    fun unregister(target: Target) {
        targets.remove(target)
        if (current === target) {
            cancelTap()
            handler.removeCallbacks(hideCursor)
            target.cursor(x, y, false)
            current = null
            primaryDown = false
            buttons = 0
        }
    }

    /** La schermata del telefono si apre o torna davanti. */
    fun startCapture() {
        screenOpen = true
        logged = 0
        scrollsLogged = 0
        Log.d(TAG, "Capture started")
    }

    /** La schermata del telefono si chiude o va dietro: un pulsante rimasto premuto si lascia, il puntatore sparisce. */
    fun stopCapture() {
        screenOpen = false
        flushTap()
        handler.removeCallbacks(hideCursor)
        val target = current
        if (target != null) {
            if (primaryDown) target.pointer(x, y, PointerAction.UP)
            target.cursor(x, y, false)
        }
        primaryDown = false
        buttons = 0
        consumedKeys.clear()
        Log.d(TAG, "Capture stopped")
    }

    /** Il nome dello schermo che riceverebbe adesso l'input, null se nessuno è davanti. */
    fun frontLabel(): String? = pick()?.label

    private fun pick(): Target? = targets.filter { it.isInFront() }.sortedBy { it.priority }.lastOrNull()

    private fun select(target: Target, size: IntArray): Boolean {
        if (size[0] <= 0 || size[1] <= 0) return false
        if (target !== current) {
            current?.cursor(x, y, false)
            current = target
            primaryDown = false
            buttons = 0
            val centre = BtInput.centre(size[0], size[1])
            x = centre.x
            y = centre.y
            Log.d(TAG, "Target ${target.label} ${size[0]}x${size[1]}")
        } else {
            x = x.coerceIn(0f, (size[0] - 1).toFloat())
            y = y.coerceIn(0f, (size[1] - 1).toFloat())
        }
        return true
    }

    /**
     * Un evento del mouse catturato (movimento relativo, pulsanti, rotellina). Restituisce true se è stato preso. Un
     * touchpad catturato dà posizioni assolute del pad, non spostamenti: da quello si prendono solo i pulsanti.
     */
    fun onPointer(event: MotionEvent): Boolean {
        saverTouched()
        val target = pick() ?: return false
        val size = target.size() ?: return false
        if (!select(target, size)) return false

        if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
            val horizontal = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
            val vertical = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (horizontal != 0f || vertical != 0f) {
                log("wheel h=$horizontal v=$vertical at ${x.toInt()},${y.toInt()}")
                target.wheel(x, y, horizontal, vertical)
                showCursor(target)
            }
            return true
        }

        val relative = (event.source and InputDevice.SOURCE_MOUSE_RELATIVE) == InputDevice.SOURCE_MOUSE_RELATIVE ||
            (event.source and InputDevice.SOURCE_TRACKBALL) == InputDevice.SOURCE_TRACKBALL
        if (relative) {
            // Gli spostamenti raggruppati in un evento solo: quelli vecchi sono nella storia
            var dx = event.x
            var dy = event.y
            for (i in 0 until event.historySize) {
                dx += event.getHistoricalX(i)
                dy += event.getHistoricalY(i)
            }
            if (dx != 0f || dy != 0f) {
                val point = BtInput.moved(x, y, dx, dy, AppSettings.btPointerSpeed.value, size[0], size[1])
                x = point.x
                y = point.y
                if (primaryDown) target.pointer(x, y, PointerAction.MOVE)
                showCursor(target)
            }
        }

        for (change in BtInput.changes(buttons, event.buttonState)) {
            log("button ${change.button} ${if (change.pressed) "down" else "up"} at ${x.toInt()},${y.toInt()}")
            when (change.button) {
                BtInput.Button.PRIMARY ->
                    if (change.pressed) {
                        primaryDown = true
                        target.pointer(x, y, PointerAction.DOWN)
                    } else if (primaryDown) {
                        primaryDown = false
                        target.pointer(x, y, PointerAction.UP)
                    }

                else -> if (change.pressed) BtInput.shortcutFor(change.button)?.let { target.shortcut(it) }
            }
            showCursor(target)
        }
        buttons = event.buttonState
        return true
    }

    /**
     * Un tasto della tastiera, dalla schermata del telefono. true = preso (tasto rapido o consegnato alla pagina), false =
     * resta al telefono (volume, indietro, tasti multimediali) o nessuno schermo dell'auto è davanti.
     */
    fun onKey(event: KeyEvent): Boolean {
        saverTouched()
        val code = event.keyCode
        if (!BtInput.forwardable(code)) return false
        if (event.action == KeyEvent.ACTION_UP && consumedKeys.remove(code)) return true
        if (event.action == KeyEvent.ACTION_DOWN && code in consumedKeys) return true
        val target = pick() ?: return false

        if (event.action == KeyEvent.ACTION_DOWN) {
            val shortcut = BtInput.shortcutFor(code, event.isCtrlPressed, event.isAltPressed, event.isShiftPressed)
            if (shortcut != null) {
                log("shortcut $shortcut")
                consumedKeys.add(code)
                target.shortcut(shortcut)
                return true
            }
        }
        val taken = target.key(event)
        log("key ${KeyEvent.keyCodeToString(code)} ${if (event.action == KeyEvent.ACTION_DOWN) "down" else "up"} -> $taken")
        return taken
    }

    // --- Il trackpad sullo schermo del telefono ---

    /** Il puntatore spostato col dito, in dp del telefono: [PAD_SPAN_DP] attraversano tutto lo schermo dell'auto. */
    fun padMove(dx: Float, dy: Float): Boolean = onTarget { target, size ->
        val scale = size[0] / PAD_SPAN_DP
        val point = BtInput.moved(x, y, dx * scale, dy * scale, AppSettings.btPointerSpeed.value, size[0], size[1])
        x = point.x
        y = point.y
        if (primaryDown) target.pointer(x, y, PointerAction.MOVE)
        showCursor(target)
    }

    fun padClick(): Boolean {
        flushTap()
        return onTarget { target, _ ->
            log("pad click at ${x.toInt()},${y.toInt()}")
            primaryDown = true
            target.pointer(x, y, PointerAction.DOWN)
            showCursor(target)
            val release = Runnable {
                tapRelease = null
                release(target)
            }
            tapRelease = release
            handler.postDelayed(release, TAP_PRESS_MS)
        }
    }

    fun padDragStart(): Boolean {
        flushTap()
        return onTarget { target, _ ->
            log("pad drag at ${x.toInt()},${y.toInt()}")
            primaryDown = true
            target.pointer(x, y, PointerAction.DOWN)
            showCursor(target)
        }
    }

    fun padDragEnd() {
        current?.let { release(it) }
    }

    fun padScroll(horizontal: Float, vertical: Float): Boolean = onTarget { target, _ ->
        // I primi scorrimenti con due dita finiscono nel registro: senza, non si capiva se il gesto fosse stato letto
        if (scrollsLogged < SCROLL_LOG_LIMIT) {
            scrollsLogged++
            log("pad scroll h=%.2f v=%.2f on %s".format(horizontal, vertical, target.label))
        }
        target.wheel(x, y, horizontal, vertical)
        showCursor(target)
    }

    fun padShortcut(shortcut: BtInput.Shortcut): Boolean {
        flushTap()
        val target = pick() ?: return false
        log("pad $shortcut")
        return target.shortcut(shortcut)
    }

    private fun onTarget(action: (Target, IntArray) -> Unit): Boolean {
        val target = pick() ?: return false
        val size = target.size() ?: return false
        if (!select(target, size)) return false
        action(target, size)
        return true
    }

    private fun release(target: Target) {
        if (!primaryDown) return
        primaryDown = false
        target.pointer(x, y, PointerAction.UP)
    }

    private fun flushTap() {
        val release = tapRelease ?: return
        handler.removeCallbacks(release)
        release.run()
    }

    private fun cancelTap() {
        tapRelease?.let { handler.removeCallbacks(it) }
        tapRelease = null
    }

    private fun showCursor(target: Target) {
        target.cursor(x, y, true)
        handler.removeCallbacks(hideCursor)
        handler.postDelayed(hideCursor, BtInput.CURSOR_HIDE_MS)
    }

    private var scrollsLogged = 0

    private fun log(text: String) {
        if (logged >= LOG_LIMIT) return
        logged++
        Log.d(TAG, text)
    }
}
