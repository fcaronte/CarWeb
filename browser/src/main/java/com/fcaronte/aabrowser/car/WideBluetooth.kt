package com.fcaronte.aabrowser.car
import com.fcaronte.aabrowser.car.WideScreen.Companion.TAG
import com.fcaronte.aabrowser.car.WideScreen.Companion.SPLIT_TAP_LOG_LIMIT
import com.fcaronte.aabrowser.car.WideScreen.Companion.BT_CLICK_SLOP_DP
import com.fcaronte.aabrowser.web.InputScripts
import android.app.Presentation
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import androidx.core.view.isVisible
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.input.BtInput
import com.fcaronte.aabrowser.input.BtInputRouter

/** Bluetooth mouse and keyboard on the Wide: pointer, search card, keys and shortcuts. */

internal fun WideScreen.dispatchTouch(action: Int, x: Float, y: Float) {
    handler.post {
        // Con un video a schermo intero i tocchi vanno ai suoi controlli
        val target: View = customView ?: webView ?: return@post
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downTime = now

        // Coordinate locali alla view: sottraggo la sua posizione reale (margini inclusi),
        // così il tocco resta corretto con sidebar, RTL e inset a destra/sinistra.
        val lx = x - target.left
        val ly = y - target.top

        val event = MotionEvent.obtain(downTime, now, action, lx, ly, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        target.dispatchTouchEvent(event)
        event.recycle()
    }
}

/**
 * Il pulsante sinistro del mouse Bluetooth: premuto ricorda il punto, trascinato oltre BT_CLICK_SLOP_DP scorre la pagina
 * (o l'app del telefono) come un dito, lasciato senza spostamento fa un tocco nel punto in cui era stato premuto.
 */
internal fun WideScreen.btPointer(x: Float, y: Float, action: BtInputRouter.PointerAction) {
    when (action) {
        BtInputRouter.PointerAction.DOWN -> {
            btDownX = x
            btDownY = y
            btLastX = x
            btLastY = y
            btDragging = false
        }

        BtInputRouter.PointerAction.MOVE -> {
            if (!btDragging && !BtInput.isClick(btDownX, btDownY, x, y, BT_CLICK_SLOP_DP * surfaceDensity / 160f)) {
                btDragging = true
            }
            if (btDragging) onScroll(btLastX - x, btLastY - y)
            btLastX = x
            btLastY = y
        }

        BtInputRouter.PointerAction.UP -> if (!btDragging) {
            mouseClicking = true
            onClick(btDownX, btDownY)
            mouseClicking = false
        }
    }
}

internal fun WideScreen.showBtSearch(title: String, onSubmit: (String) -> Unit) {
    btSearchText.setLength(0)
    btSearchSubmit = onSubmit
    btSearchTitleView?.text = title + "\n" + strings.getString(R.string.bt_search_hint)
    updateBtSearch()
    btSearchCard?.visibility = View.VISIBLE
}

internal fun WideScreen.hideBtSearch() {
    btSearchSubmit = null
    btSearchCard?.visibility = View.GONE
}

internal fun WideScreen.updateBtSearch() {
    btSearchLineView?.text = btSearchText.toString() + "|"
}

/** Un tasto con la ricerca aperta: scrive nella scheda, Backspace toglie, Invio cerca. */
internal fun WideScreen.btSearchKey(event: KeyEvent): Boolean {
    if (event.action != KeyEvent.ACTION_DOWN) return true
    when (event.keyCode) {
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
            val query = btSearchText.toString().trim()
            val submit = btSearchSubmit
            hideBtSearch()
            if (query.isNotEmpty()) submit?.invoke(query)
            return true
        }

        KeyEvent.KEYCODE_DEL -> if (btSearchText.isNotEmpty()) {
            btSearchText.setLength(btSearchText.offsetByCodePoints(btSearchText.length, -1))
        }

        else -> {
            val ch = event.unicodeChar
            if (!event.isCtrlPressed && ch >= 32 && ch != 127) btSearchText.appendCodePoint(ch)
        }
    }
    updateBtSearch()
    return true
}

/**
 * Un tasto della tastiera Bluetooth. Alla WebView di una Presentation i tasti veri non arrivano (prova dell'utente del
 * 15/11/2026: il mouse funziona, la tastiera no), quindi si scrive con JavaScript nel campo con il focus: la strada che già
 * funziona per la tastiera di Android Auto ([InputScripts.getBtKeyScript]). I tasti si eseguono alla pressione,
 * ripetizioni comprese; il rilascio non fa niente.
 */
internal fun WideScreen.btKey(event: KeyEvent): Boolean {
    if (saver.userActed()) return true
    // La tastiera passeggero copre la pagina e i tasti sono suoi
    if (!isDriveLocked() && qrOverlayReference?.isVisible != true) {
        passengerKeyboard?.takeIf { it.isVisible }?.let { return it.handleKey(event) }
    }
    if (isPageCovered()) return false
    val wv = webView ?: return false
    if (isBtSearchOpen) return btSearchKey(event)
    if (event.action != KeyEvent.ACTION_DOWN) return true
    val ctrl = event.isCtrlPressed
    val named = when (event.keyCode) {
        KeyEvent.KEYCODE_DEL -> "backspace"
        KeyEvent.KEYCODE_FORWARD_DEL -> "delete"
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "enter"
        KeyEvent.KEYCODE_DPAD_LEFT -> "left"
        KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
        KeyEvent.KEYCODE_DPAD_UP -> "up"
        KeyEvent.KEYCODE_DPAD_DOWN -> "down"
        KeyEvent.KEYCODE_MOVE_HOME -> "home"
        KeyEvent.KEYCODE_MOVE_END -> "end"
        KeyEvent.KEYCODE_PAGE_UP -> "pageup"
        KeyEvent.KEYCODE_PAGE_DOWN -> "pagedown"
        KeyEvent.KEYCODE_TAB -> if (event.isShiftPressed) "shifttab" else "tab"
        KeyEvent.KEYCODE_A -> if (ctrl) "selectall" else null
        KeyEvent.KEYCODE_C -> if (ctrl) "copy" else null
        KeyEvent.KEYCODE_X -> if (ctrl) "cut" else null
        KeyEvent.KEYCODE_Z -> if (ctrl) (if (event.isShiftPressed) "redo" else "undo") else null
        KeyEvent.KEYCODE_Y -> if (ctrl) "redo" else null
        else -> null
    }
    var text = ""
    val action = named ?: run {
        // Un carattere: quello che il tasto dà con i modificatori premuti (maiuscole, AltGr, lettere accentate della
        // tastiera). Nessun carattere (Maiusc, Ctrl, F1...) = niente; i tasti "morti" degli accenti non si compongono
        val ch = event.unicodeChar
        if (ctrl || ch < 32 || ch == 127) return false
        text = String(Character.toChars(ch))
        "text"
    }
    wv.evaluateJavascript(InputScripts.getBtKeyScript(action, text)) { result ->
        if (btKeysLogged < SPLIT_TAP_LOG_LIMIT) {
            btKeysLogged++
            Log.d(TAG, "bt key $action -> $result")
        }
    }
    return true
}

/** Un tasto rapido o un pulsante del mouse: Indietro chiude prima quello che sta sopra (codice QR, tastiera, popup). */
internal fun WideScreen.btShortcut(shortcut: BtInput.Shortcut): Boolean {
    // Con la ricerca aperta l'unico comando è Esc, che la chiude
    if (isBtSearchOpen) {
        if (shortcut == BtInput.Shortcut.BACK) hideBtSearch()
        return true
    }
    when (shortcut) {
        BtInput.Shortcut.BACK -> when {
            closeQrOnBack.isEnabled -> closeQrOnBack.handleOnBackPressed()
            closeKeyboardOnBack.isEnabled -> closeKeyboardOnBack.handleOnBackPressed()
            closeWideFabOnBack.isEnabled -> closeWideFabOnBack.handleOnBackPressed()
            isInputPopupVisible -> hidePopupRunnable.run()
            else -> goBack()
        }

        BtInput.Shortcut.FORWARD -> goForward()
        BtInput.Shortcut.RELOAD -> if (!isHome()) webView?.reload()
        BtInput.Shortcut.HOME -> goHome()
        BtInput.Shortcut.SEARCH -> openSearch()
        // La Wide ha una pagina sola: niente schede
        BtInput.Shortcut.NEXT_TAB, BtInput.Shortcut.PREVIOUS_TAB,
        BtInput.Shortcut.CLOSE_TAB, BtInput.Shortcut.NEW_TAB -> Unit
    }
    return true
}

/** Tocco a una scheda sopra la pagina (popup, tastiera passeggero), che copre tutta la superficie. */
internal fun WideScreen.dispatchTouchToOverlay(overlay: View?, action: Int, x: Float, y: Float) {
    handler.post {
        if (overlay == null) return@post
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) downTime = now

        val event = MotionEvent.obtain(downTime, now, action, x, y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        overlay.dispatchTouchEvent(event)
        event.recycle()
    }
}
