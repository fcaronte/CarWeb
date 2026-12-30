package com.fcaronte.aabrowser.car
import com.fcaronte.aabrowser.car.WideScreen.ButtonsReserve
import com.fcaronte.aabrowser.car.WideScreen.Companion.APP_HOST_BAND_MAX_HEIGHT
import com.fcaronte.aabrowser.car.WideScreen.Companion.SIDEBAR_MIN_EDGE_PX
import com.fcaronte.aabrowser.car.WideScreen.Companion.SIDEBAR_MIN_GAP_PX
import com.fcaronte.aabrowser.car.WideScreen.Companion.TAG
import com.fcaronte.aabrowser.car.WideScreen.Companion.SIDEBAR_WIDTH_DP
import com.fcaronte.aabrowser.car.WideScreen.Companion.SIDEBAR_ICON_DP
import com.fcaronte.aabrowser.car.WideScreen.Companion.SIDEBAR_GAP_DP
import com.fcaronte.aabrowser.car.WideScreen.Companion.BUTTON_BAND_MAX_WIDTH
import android.content.Context
import android.graphics.Rect
import android.util.Log
import android.view.Gravity
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.fcaronte.aabrowser.settings.DockOverflow
import kotlinx.coroutines.flow.first

/** Sidebar size and position, the host's button bands that the layout learns. */

internal fun WideScreen.sidebarWidthPx(): Int = (SIDEBAR_WIDTH_DP * sidebarSizeScale() * surfaceScale()).toInt()

/**
 * Larghezza del menu fisso ([width]) più lo spazio tra il bordo dello schermo e l'area libera ([edgeInset], dove può
 * esserci un pannello dell'host): anche quello è colorato come il menu. Sotto un pannello non si vede, senza pannello
 * (il margine dell'host accanto alla sua barra, un pannello più stretto dell'area riservata) resterebbe un vuoto tra
 * il menu e il bordo. I tasti stanno al centro dello schermo, mai dentro le fasce dell'host; su schermi bassi si stringono, mai fuori.
 */
internal fun WideScreen.layoutSidebar(
    sb: LinearLayout, width: Int, edgeInset: Int, rtl: Boolean, buttonOnLeft: Boolean = false, hostButtonBottom: Int = 0
) {
    // [hostButtonBottom] > 0: la sidebar sta sotto il tasto dell'host, della sua larghezza e basta (fino a [edgeInset] c'è la
    // barra di Android Auto, che galleggia sul colore della pagina)
    val underHostButton = hostButtonBottom > 0
    // Con un pannello in basso (layout verticale) i TASTI stanno sopra di lui, dentro l'altezza che resta (sotto);
    // lo SFONDO scuro invece copre sempre tutto lo schermo, pannello compreso (utente, 05/12/2026, foto a confronto:
    // si fermava a metà schermo lasciando la pagina bianca sotto - i tasti devono solo restare centrati nella parte
    // libera, non deve restringersi anche lo sfondo)
    val panel = bottomPanelPx()
    val availableHeight = surfaceHeight - panel
    val painted = if (underHostButton) 0 else edgeInset
    sb.layoutParams = FrameLayout.LayoutParams(
        painted + width, surfaceHeight.coerceAtLeast(1)
    ).apply {
        gravity = Gravity.TOP or (if (rtl) Gravity.RIGHT else Gravity.LEFT)
        if (underHostButton) { if (rtl) rightMargin = edgeInset else leftMargin = edgeInset }
    }
    if (rtl) sb.setPadding(0, 0, painted, 0) else sb.setPadding(painted, 0, 0, 0)

    val scale = sidebarSizeScale() * surfaceScale()
    // Simmetrica rispetto al centro dello SCHERMO: la fascia in alto dell'host (dove sta il tasto in alto a destra, più alta
    // di quella in basso: nei log 96 px contro 13) non conta, la sidebar sta sul bordo sinistro e non c'è niente da evitare
    // (utente, 15/11/2026, nello schermo diviso: «non devi considerarlo»). Il margine è quello in basso, uguale sopra
    val bottom = stableArea?.bottom ?: surfaceHeight
    val edge = if (panel > 0) SIDEBAR_MIN_EDGE_PX else (surfaceHeight - bottom).coerceAtLeast(SIDEBAR_MIN_EDGE_PX)
    val height = (availableHeight - 2 * edge).coerceAtLeast(1)
    val total = dockButtons.size
    if (total == 0) return
    // Quando il tasto obbligatorio è a sinistra (DPI bassi), abbassiamo i bottoni per evitare sovrapposizione
    var icon = minOf((SIDEBAR_ICON_DP * scale).toInt(), width)
    var gap = (SIDEBAR_GAP_DP * scale).toInt()
    // Il tasto obbligatorio dell'host a sinistra può stare in alto o in basso (dipende dai DPI e dall'auto): la sidebar gli
    // resta sotto, ma la colonna si abbassa o si alza solo se serve per non coprirlo, da una parte e dall'altra
    val buttonOffset = when {
        underHostButton -> (hostButtonBottom - edge).coerceAtLeast(0)
        buttonOnLeft && !rtl -> icon + 24
        // Sidebar a destra (guida a destra): il tasto in alto a destra le sta sopra, i tasti partono sotto la sua fascia
        // (utente, 16/12/2026)
        rtl -> (hostTopStripPx() - edge).coerceAtLeast(0)
        else -> 0
    }
    // Solo a sinistra la colonna resta centrata (stesso spazio anche in basso): a destra si toglie solo quello in alto
    val bottomOffset = if (underHostButton || rtl) 0 else buttonOffset
    // I tasti restano della loro misura (si stringe solo lo spazio, fino a un quarto): quelli che non ci stanno vanno
    // nella seconda colonna del ⋯. Uno slot resta sempre riservato al tasto «Nascondi la barra» in fondo al dock.
    val tightGap = (gap / 4).coerceAtLeast(SIDEBAR_MIN_GAP_PX)
    val capacity = DockOverflow.capacity((height - buttonOffset - bottomOffset).toFloat(), icon.toFloat(), tightGap.toFloat())
    val actionCapacity = (capacity - if (dockHideButton != null) 1 else 0).coerceAtLeast(1)
    splitDockButtons(sb, DockOverflow.inBar(total, actionCapacity), capacity)
    val count = sb.childCount
    val columnIcon = icon
    // Lo spazio per i tasti è quello sotto il tasto dell'host, se sta a sinistra: contarlo qui evita che la colonna, riempito
    // tutto lo schermo, finisca sotto di lui (segnalato dall'utente, 09/12/2026: a DPI bassi il tasto fisso copriva Home)
    val usable = (height - buttonOffset - bottomOffset).coerceAtLeast(1)
    if (count * icon + (count - 1) * gap > usable) {
        // Solo su uno schermo troppo basso anche per due tasti si rimpiccioliscono
        gap = ((usable - count * icon) / (count - 1).coerceAtLeast(1)).coerceAtLeast(SIDEBAR_MIN_GAP_PX)
        icon = minOf(icon, (usable - (count - 1) * gap) / count).coerceAtLeast(1)
    }
    val used = count * icon + (count - 1) * gap
    val adjustedFirstTop = DockOverflow.firstTop(availableHeight, edge, used, buttonOffset, bottomOffset)
    Log.d(
        TAG,
        "dock count=$total inBar=$count icon=$icon gap=$gap total=$used first=$adjustedFirstTop edge=$edge surfaceHeight=$surfaceHeight buttonOffset=$buttonOffset bottomOffset=$bottomOffset"
    )
    val iconPadding = icon / 10
    for (i in 0 until count) {
        val button = sb.getChildAt(i)
        button.setPadding(iconPadding, iconPadding, iconPadding, iconPadding)
        button.layoutParams = LinearLayout.LayoutParams(icon, icon).apply {
            topMargin = if (i == 0) adjustedFirstTop else 0
            bottomMargin = if (i == count - 1) 0 else gap
            gravity = Gravity.CENTER_HORIZONTAL
        }
    }
    val moreBottom = if (dockHideButton?.parent === sb) {
        adjustedFirstTop + used - icon - gap
    } else {
        adjustedFirstTop + used
    }
    layoutDockOverflow(width, edgeInset, rtl, columnIcon, tightGap, moreBottom)
}

/**
 * L'host può riservare una fascia ai suoi tasti (action strip e tasti mappa):
 * - visible area = area libera in questo momento (si restringe quando i tasti compaiono);
 * - stable area  = area libera ANCHE a tasti visibili: è identica con tasti nascosti o visibili.
 * Quindi: inset reale = inset della stable area - fascia dei tasti, così i tasti (che si sovrappongono
 * alla pagina) non cambiano la dimensione della WebView, mentre il player o il menu in split sì.
 *
 * La fascia si impara quando i tasti sono nascosti (visible più grande della stable in alto) e vale solo per
 * quella disposizione dell'host (stable area): a schermo intero può esserci, in split col player o col menu
 * no. Prima valeva per tutte e partiva da 76 px: in split la pagina finiva 76 px sotto il player.
 * Disposizione mai vista: nessuna fascia, la pagina non va mai sotto la UI dell'host.
 */
/** La fascia alta dell'host, dove sta il tasto obbligatorio in alto a destra; 0 se non c'è (o è un pannello, non una fascia). */
internal fun WideScreen.hostTopStripPx(): Int {
    val top = (stableArea ?: visibleArea)?.takeUnless { it.isEmpty }?.top ?: return 0
    return if (top <= surfaceHeight * APP_HOST_BAND_MAX_HEIGHT) top.coerceAtLeast(0) else 0
}

internal fun WideScreen.learnButtonsReserve() {
    val v = visibleArea ?: return
    val st = stableArea ?: return
    if (v.top < st.top) {
        val reserve = ButtonsReserve(
            left = (st.left - v.left).coerceAtLeast(0),
            right = (v.right - st.right).coerceAtLeast(0)
        )
        learnedReserves[Rect(st)] = reserve
        rememberBand(reserve)
    }
}

internal fun WideScreen.buttonsReserve(): ButtonsReserve =
    stableArea?.let { learnedReserves[it] } ?: fallbackReserve()

internal fun WideScreen.bandPrefs() = carContext.getSharedPreferences("wide_layout", Context.MODE_PRIVATE)

// Solo fasce credibili (una vera fascia dei tasti, non un pannello): al massimo BUTTON_BAND_MAX_WIDTH della larghezza
internal fun WideScreen.rememberBand(reserve: ButtonsReserve) {
    if (surfaceWidth <= 0) return
    val l = reserve.left.toFloat() / surfaceWidth
    val r = reserve.right.toFloat() / surfaceWidth
    if (l > BUTTON_BAND_MAX_WIDTH || r > BUTTON_BAND_MAX_WIDTH || (l <= 0f && r <= 0f)) return
    if (l == bandFractionLeft && r == bandFractionRight) return
    bandFractionLeft = l
    bandFractionRight = r
    bandPrefs().edit().putFloat("band_left", l).putFloat("band_right", r).apply()
}

/** Disposizione mai vista: la fascia imparata altrove, in proporzione alla larghezza. Niente di imparato = nessuna fascia. */
internal fun WideScreen.fallbackReserve(): ButtonsReserve {
    if (bandFractionLeft < 0f) {
        val prefs = bandPrefs()
        bandFractionLeft = prefs.getFloat("band_left", 0f)
        bandFractionRight = prefs.getFloat("band_right", 0f)
    }
    return ButtonsReserve((bandFractionLeft * surfaceWidth).toInt(), (bandFractionRight * surfaceWidth).toInt())
}

internal fun WideScreen.buttonsReserveRight(): Int = buttonsReserve().right

internal fun WideScreen.buttonsReserveLeft(): Int = buttonsReserve().left

/** Inset sinistro reale (player a sinistra incluso), senza la fascia dei tasti. */
internal fun WideScreen.leftInsetPx(): Int {
    val st = stableArea ?: return (visibleArea?.left ?: 0).coerceAtLeast(0)
    return (st.left - buttonsReserveLeft()).coerceAtLeast(0)
}

/** Inset destro grezzo della visible area (solo per il log e come ripiego). */
internal fun WideScreen.rawRightInsetPx(): Int {
    val area = visibleArea ?: return 0
    return if (area.right in 1 until surfaceWidth) surfaceWidth - area.right else 0
}

/** Inset destro reale (player a destra incluso), senza la fascia dei tasti. */
internal fun WideScreen.rightInsetPx(): Int {
    val st = stableArea ?: return rawRightInsetPx()
    val fromStable = if (st.right in 1 until surfaceWidth) surfaceWidth - st.right else 0
    return (fromStable - buttonsReserveRight()).coerceAtLeast(0)
}
