package com.fcaronte.aabrowser.car

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.toColorInt
import androidx.core.widget.TextViewCompat
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.input.KeyboardCursor
import com.fcaronte.aabrowser.input.PassengerKeyboard

/**
 * Tastiera passeggero della Wide, disegnata sulla superficie dell'auto al posto della tastiera a schermo intero di
 * Android Auto (che in movimento si blocca): in basso, come nella Main, la riga col testo e sotto i tasti, con la
 * pagina ancora visibile sopra. Riceve i tocchi dalla Wide (onClick: solo tocchi singoli, niente pressione lunga) e i
 * tasti di una tastiera o di un tastierino Bluetooth ([handleKey]). Invio passa il testo a chi l'ha aperta, ✕ chiude
 * senza scrivere.
 */
class WidePassengerKeyboard(private val context: Context, strings: Context = context) {
    private val dp = context.resources.displayMetrics.density
    // Disposizione della lingua dell'app ([strings]: context con la lingua dell'app)
    private val keyboard = PassengerKeyboard.create(strings)
    private var typed = ""
    private var hint = ""
    private var onDone: ((String) -> Unit)? = null

    // I tasti sullo schermo riga per riga (la prima è ✕ e Cancella) con il centro di ognuno, per sceglierli con le frecce
    private var keyViews = emptyList<List<View>>()
    private var keyCentres = emptyList<List<Float>>()
    private var selected: KeyboardCursor.Position? = null

    /** Aperta o chiusa (la Wide ci lega il tasto Indietro dell'auto). */
    var onVisibilityChanged: ((Boolean) -> Unit)? = null

    /** Tutta la superficie: i tocchi fuori dai tasti si fermano qui. */
    val view: FrameLayout = FrameLayout(context).apply {
        visibility = View.GONE
        setBackgroundColor("#66000000".toColorInt())
        isClickable = true
    }

    private val panel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val pad = (6 * dp).toInt()
        setPadding(pad, pad, pad, pad)
        background = rounded(PANEL_COLOR, 16f)
    }

    private val textView = TextView(context).apply {
        maxLines = 1
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.START // si vede sempre la fine del testo
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(Color.WHITE)
        setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this, 14, 26, 1, TypedValue.COMPLEX_UNIT_SP)
    }

    private val keyRows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private val closeKey = key("✕", TOP_KEY_COLOR) { hide() }
    private val clearKey = key(strings.getString(R.string.passenger_keyboard_clear), TOP_KEY_COLOR) {
        typed = ""
        updateText()
    }

    val isVisible: Boolean
        get() = view.visibility == View.VISIBLE

    init {
        val topRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        topRow.addView(closeKey, LinearLayout.LayoutParams(0, -1, 1f).apply { rightMargin = gap() })
        topRow.addView(textView, LinearLayout.LayoutParams(0, -1, 6.5f).apply { rightMargin = gap() })
        topRow.addView(clearKey, LinearLayout.LayoutParams(0, -1, 2.5f))
        textView.background = rounded(TEXT_COLOR, 8f)

        // Riga del testo alta quanto una riga di tasti: 6 righe uguali
        panel.addView(topRow, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = gap() })
        panel.addView(keyRows, LinearLayout.LayoutParams(-1, 0, 5f))
        view.addView(panel, FrameLayout.LayoutParams(-1, -1))
    }

    fun show(initialText: String, hint: String, onDone: (String) -> Unit) {
        typed = initialText
        this.hint = hint
        this.onDone = onDone
        keyboard.reset()
        selected = null
        buildKeys()
        updateText()
        view.visibility = View.VISIBLE
        onVisibilityChanged?.invoke(true)
    }

    fun hide() {
        view.visibility = View.GONE
        onDone = null
        onVisibilityChanged?.invoke(false)
    }

    /**
     * In fondo all'area [area] libera dall'interfaccia di Android Auto, larga quanto lei. L'altezza segue quella
     * dell'area ([panelHeight]): si richiama a ogni cambio di dimensione dello schermo.
     */
    fun layout(area: Rect) {
        val margin = (8 * dp).toInt()
        val height = panelHeight(area.height(), dp).coerceAtMost((area.height() - 2 * margin).coerceAtLeast(0))
        val lp = panel.layoutParams as FrameLayout.LayoutParams
        lp.gravity = Gravity.TOP or Gravity.START
        lp.leftMargin = area.left + margin
        lp.topMargin = area.bottom - margin - height
        lp.width = (area.width() - 2 * margin).coerceAtLeast(0)
        lp.height = height
        panel.layoutParams = lp
    }

    /**
     * Un tasto di una tastiera o di un tastierino Bluetooth. Le frecce scelgono un tasto sullo schermo (la prima lo mostra
     * soltanto) e la conferma lo preme; le lettere si scrivono direttamente e, senza un tasto scelto, Invio conferma il
     * testo. false = il tasto non serve alla tastiera.
     */
    fun handleKey(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        val rtl = panel.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val direction = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> KeyboardCursor.Direction.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> KeyboardCursor.Direction.DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> if (rtl) KeyboardCursor.Direction.RIGHT else KeyboardCursor.Direction.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (rtl) KeyboardCursor.Direction.LEFT else KeyboardCursor.Direction.RIGHT
            else -> null
        }
        if (direction != null) {
            if (down) select(selected?.let { KeyboardCursor.move(keyCentres, it, direction) } ?: FIRST_KEY)
            return true
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER -> if (down) {
                if (selected == null) select(FIRST_KEY) else pressSelected()
            }

            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> if (down) {
                if (selected == null) submit() else pressSelected()
            }

            KeyEvent.KEYCODE_DEL -> if (down) {
                typed = PassengerKeyboard.deleteLast(typed)
                updateText()
            }

            else -> {
                val ch = event.unicodeChar
                if (event.isCtrlPressed || ch < 32 || ch == 127) return false
                if (down) {
                    select(null)
                    typed += String(Character.toChars(ch))
                    updateText()
                }
            }
        }
        return true
    }

    /** Un tocco sullo schermo: il segno del tasto scelto con le frecce sparisce. */
    fun clearSelection() = select(null)

    private fun select(position: KeyboardCursor.Position?) {
        selected?.let { keyViews.getOrNull(it.row)?.getOrNull(it.column)?.foreground = null }
        selected = position
        showSelection()
    }

    private fun showSelection() {
        val position = selected ?: return
        keyViews.getOrNull(position.row)?.getOrNull(position.column)?.foreground = GradientDrawable().apply {
            setStroke((3 * dp).toInt().coerceAtLeast(2), SELECTION_COLOR.toColorInt())
            cornerRadius = 8 * dp
        }
    }

    private fun pressSelected() {
        val position = selected ?: return
        keyViews.getOrNull(position.row)?.getOrNull(position.column)?.performClick()
    }

    private fun submit() {
        val done = onDone
        hide()
        done?.invoke(typed)
    }

    private fun onKey(key: PassengerKeyboard.Key) {
        val layout = keyboard.layout
        val page = keyboard.page
        val shift = keyboard.shift
        when (val action = keyboard.press(key)) {
            is PassengerKeyboard.Action.Type -> typed += action.text
            PassengerKeyboard.Action.Delete -> typed = PassengerKeyboard.deleteLast(typed)
            PassengerKeyboard.Action.Enter -> {
                submit()
                return
            }
            PassengerKeyboard.Action.None -> Unit
        }
        if (keyboard.layout != layout || keyboard.page != page || keyboard.shift != shift) buildKeys()
        updateText()
    }

    private fun updateText() {
        textView.text = if (typed.isEmpty()) {
            SpannableStringBuilder(hint).apply {
                setSpan(ForegroundColorSpan(HINT_COLOR.toColorInt()), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        } else {
            SpannableStringBuilder(typed).append("▏").apply {
                setSpan(ForegroundColorSpan(ACCENT_COLOR.toColorInt()), length - 1, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    private fun buildKeys() {
        keyRows.removeAllViews()
        val rows = keyboard.rows
        val views = mutableListOf(listOf<View>(closeKey, clearKey))
        val centres = mutableListOf(TOP_ROW_CENTRES)
        rows.forEachIndexed { index, row ->
            val rowView = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            // Le righe più corte restano al centro
            val side = (keyboard.rowWeight - row.sumOf { keyboard.weight(it, row).toDouble() }.toFloat()) / 2
            if (side > 0f) rowView.addView(View(context), LinearLayout.LayoutParams(0, -1, side))
            val rowKeys = mutableListOf<View>()
            row.forEachIndexed { i, key ->
                val color = if (keyboard.isHighlighted(key)) ACCENT_COLOR else KEY_COLOR
                val keyView = key(keyboard.label(key), color) { onKey(key) }
                rowKeys.add(keyView)
                rowView.addView(
                    keyView,
                    LinearLayout.LayoutParams(0, -1, keyboard.weight(key, row)).apply {
                        if (i < row.lastIndex) rightMargin = gap()
                    }
                )
            }
            if (side > 0f) rowView.addView(View(context), LinearLayout.LayoutParams(0, -1, side))
            views.add(rowKeys)
            centres.add(KeyboardCursor.centres(row.map { keyboard.weight(it, row) }, keyboard.rowWeight))
            keyRows.addView(rowView, LinearLayout.LayoutParams(-1, 0, 1f).apply {
                if (index < rows.lastIndex) bottomMargin = gap()
            })
        }
        // ✕ e Cancella restano le stesse viste: il segno va tolto prima di rimetterlo
        closeKey.foreground = null
        clearKey.foreground = null
        keyViews = views
        keyCentres = centres
        showSelection()
    }

    private fun key(label: String, color: String, onClick: () -> Unit): TextView = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        maxLines = 1
        setTextColor(Color.WHITE)
        background = rounded(color, 8f)
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this, 12, 28, 1, TypedValue.COMPLEX_UNIT_SP)
        isClickable = true
        setOnClickListener { v ->
            // Android Auto manda il tocco già finito: senza questo lampo non si vede che il tasto l'ha preso
            v.alpha = 0.5f
            v.postDelayed({ v.alpha = 1f }, KEY_FLASH_MS)
            onClick()
        }
    }

    private fun gap(): Int = (5 * dp).toInt()

    private fun rounded(color: String, radiusDp: Float) = GradientDrawable().apply {
        setColor(color.toColorInt())
        cornerRadius = radiusDp * dp
    }

    internal companion object {
        /**
         * Altezza del pannello in pixel per un'area alta [areaHeight]: sei righe uguali (testo e cinque di tasti), i tasti
         * al 60% dell'area come nella Main, mai sotto i 36 dp né oltre i 56.
         */
        fun panelHeight(areaHeight: Int, density: Float): Int {
            val row = (areaHeight * KEYS_SHARE / 5).coerceIn(MIN_ROW_DP * density, MAX_ROW_DP * density)
            // Spazi tra le righe (5 da 5 dp) e bordo del pannello (6 dp sopra e sotto)
            return (6 * row + 37 * density).toInt()
        }

        private const val KEYS_SHARE = 0.6f
        private const val MIN_ROW_DP = 36f
        private const val MAX_ROW_DP = 56f

        // La prima freccia sceglie la prima lettera: sopra ci sono ✕/Cancella e le cifre
        private val FIRST_KEY = KeyboardCursor.Position(2, 0)

        // ✕ largo 1 e Cancella 2,5 su 10, ai due capi della riga del testo
        private val TOP_ROW_CENTRES = listOf(0.05f, 0.875f)

        const val PANEL_COLOR = "#202124"
        const val TEXT_COLOR = "#303134"
        const val KEY_COLOR = "#3C4043"
        const val TOP_KEY_COLOR = "#5F6368"
        const val ACCENT_COLOR = "#3B82F6"
        const val HINT_COLOR = "#9AA0A6"
        // Il bordo del tasto scelto con le frecce: si distingue sia dai tasti grigi sia da quelli azzurri
        const val SELECTION_COLOR = "#FF9800"
        const val KEY_FLASH_MS = 120L
    }
}
