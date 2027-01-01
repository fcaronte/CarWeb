package com.fcaronte.aabrowser.car
import com.fcaronte.aabrowser.car.WideScreen.Companion.TAG
import com.fcaronte.aabrowser.car.WideScreen.Companion.APP_HOST_BAND_MAX_HEIGHT
import com.fcaronte.aabrowser.car.WideScreen.Companion.BUTTON_BAND_MAX_HEIGHT
import com.fcaronte.aabrowser.car.WideScreen.Companion.BUTTON_BAND_MAX_WIDTH
import com.fcaronte.aabrowser.car.WideScreen.Companion.REAL_BOTTOM_PANEL_FRACTION_PORTRAIT
import android.graphics.Color
import android.graphics.Rect
import com.fcaronte.aabrowser.utils.DiagnosticLog
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.widget.FrameLayout

/** Fullscreen video of the Wide: layout under the host's buttons, the custom view, its margins. */

/**
 * Video a schermo intero: margini laterali della pagina (sidebar, colonne dell'host) e anche quelli in alto e in
 * basso dell'area visibile, che la pagina invece ignora (es. una chiamata di Android Auto: il video restava sotto).
 * Prima entrava sempre a tutta superficie, anche sotto la UI dell'host, fino al cambio d'area successivo.
 */
internal fun WideScreen.layoutCustomView(view: View, pageLp: FrameLayout.LayoutParams?) {
    val area = visibleArea?.takeUnless { it.isEmpty }
    val lp = (view.layoutParams as? FrameLayout.LayoutParams)
        ?: FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    val margins = area?.let { fullscreenMargins(it) } ?: IntArray(4)
    // Dock in vista: il video si ferma al suo bordo (utente, 10/11/2026: con Allunga finiva sotto); per dargli tutta l'area si
    // toglie il dock con il tasto in alto a destra. La scelta «Sidebar al tocco» (il video sotto il dock) è stata tolta il
    // 15/11/2026: utente, «non ha più senso»
    if (dockVisible) {
        if (sidebarOnRight) margins[2] = maxOf(margins[2], pageLp?.rightMargin ?: 0)
        else margins[0] = maxOf(margins[0], pageLp?.leftMargin ?: 0)
    }
    // Barra di Android Auto a fianco (orizzontale): il video non le va mai sotto (utente, 15/12/2026). Dal lato del guidatore, a
    // dock nascosto, si ferma dove si ferma la pagina (hostEdgePx): sotto il solo tasto (utente, 16/12/2026)
    if (surfaceWidth >= surfaceHeight) {
        for (right in listOf(false, true)) {
            val inset = if (right) rightInsetPx() else leftInsetPx()
            val driverSide = right == sidebarOnRight
            if (!isHostBar(inset) && !(driverSide && isOldLayoutButtonColumn(inset)) || driverSide && dockVisible) continue
            val index = if (right) 2 else 0
            margins[index] = maxOf(margins[index], if (driverSide) hostEdgePx(inset) else inset)
        }
    }
    // Schermo diviso: il video riempie il pannello del browser e non copre l'app, che resta dov'è e si usa (utente,
    // 15/11/2026: «non deve coprire la split view»)
    if (virtualApp.isSplit) {
        margins[0] = maxOf(margins[0], splitBrowserX[0])
        margins[2] = maxOf(margins[2], surfaceWidth - splitBrowserX[1])
        if (splitStacked()) {
            margins[1] = maxOf(margins[1], splitBrowserY[0])
            margins[3] = maxOf(margins[3], surfaceHeight - splitBrowserY[1])
        }
    }
    lp.leftMargin = margins[0]
    lp.topMargin = margins[1]
    lp.rightMargin = margins[2]
    lp.bottomMargin = margins[3]
    view.layoutParams = lp
    // Nel registro di CarWeb (solo misure): alcuni telefoni non conservano le righe di dettaglio, e senza queste un
    // bordo nero non si capisce. Solo quando cambia
    val line = "fullscreen video: margins l=${lp.leftMargin} t=${lp.topMargin} r=${lp.rightMargin} b=${lp.bottomMargin} " +
        "surface=${surfaceWidth}x$surfaceHeight visible=${visibleArea?.toShortString()} stable=${stableArea?.toShortString()} " +
        "dock=$dockVisible split=${virtualApp.isSplit}"
    if (line != lastFullscreenLine) {
        lastFullscreenLine = line
        DiagnosticLog.i(TAG, line)
    }
}

/**
 * Video a schermo intero (CarWeb Media e tutti i siti): va sotto le fasce dei tasti di Android Auto ed è centrato
 * sullo schermo (utente, 10/11/2026: la fascia del tasto in alto a destra lo spingeva in basso). I comandi dei siti
 * negli angoli possono finire sotto quei tasti: dallo schermo intero si esce anche con Indietro (goBack). Il menu
 * fisso lo decide layoutCustomView. Restano fuori i pannelli (split) e, in basso, quello che Android Auto toglie in più
 * del solito in questa disposizione. [sinistra, alto, destra, basso]
 *
 * In alto conta solo la misura: una fascia fino a [APP_HOST_BAND_MAX_HEIGHT] è quella dei tasti e il video le va sotto,
 * come le app del telefono. Prima si confrontava con la fascia più piccola vista (16 px a tasto nascosto, 84 col tasto in
 * vista): ricomparso il tasto, gli 84 px sembravano «qualcosa in più» e restava il bordo nero.
 */
internal fun WideScreen.fullscreenMargins(area: Rect): IntArray {
    val key = usualAreaKey(area)
    val sideBand = surfaceWidth * BUTTON_BAND_MAX_WIDTH
    val edgeBand = surfaceHeight * BUTTON_BAND_MAX_HEIGHT
    val left = area.left.coerceAtLeast(0)
    val right = (surfaceWidth - area.right).coerceAtLeast(0)
    val top = area.top.coerceAtLeast(0)
    val bottom = (surfaceHeight - area.bottom).coerceAtLeast(0)
    val usualBottom = usualAreaBottom[key] ?: area.bottom
    return intArrayOf(
        if (left <= sideBand) 0 else left,
        if (top <= surfaceHeight * APP_HOST_BAND_MAX_HEIGHT) 0 else top,
        if (right <= sideBand) 0 else right,
        if (bottom <= edgeBand && !isHostBar(bottom) && area.bottom >= usualBottom && !(surfaceHeight > surfaceWidth && bottom > surfaceHeight * REAL_BOTTOM_PANEL_FRACTION_PORTRAIT)) 0 else bottom,
    )
}

/**
 * La barra di Android Auto in basso (schermi quasi quadrati: 96 dp, come quella a sinistra): video e app si fermano lì,
 * non è una fascia dei tasti (utente, 16/12/2026, 720x720). Il margine di 4 dp assorbe gli arrotondamenti ai vari DPI.
 */
internal fun WideScreen.isHostBar(px: Int): Boolean = px >= (WideScreen.HOST_RAIL_DP - 4) * surfaceScale()

internal fun WideScreen.usualAreaKey(area: Rect): String = "${surfaceWidth}x$surfaceHeight ${area.left}-${area.right}"

// Solo aree assestate (dopo l'animazione dei tasti), così un passaggio intermedio non conta come il solito
internal fun WideScreen.noteUsualArea() {
    val area = visibleArea?.takeUnless { it.isEmpty } ?: return
    val key = usualAreaKey(area)
    usualAreaBottom[key] = maxOf(usualAreaBottom[key] ?: area.bottom, area.bottom)
}

internal fun WideScreen.showCustomView(view: View, callback: WebChromeClient.CustomViewCallback) {
    val frame = backdrop
    if (frame == null || customView != null) {
        callback.onCustomViewHidden()
        return
    }
    (view.parent as? ViewGroup)?.removeView(view)
    view.setBackgroundColor(Color.BLACK)
    frame.addView(
        view,
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    )
    layoutCustomView(view, webView?.layoutParams as? FrameLayout.LayoutParams)
    // Il dock (il video di CarWeb Media ci va sotto), il codice QR, popup, tastiera passeggero, copertura in movimento
    // e ascolto restano sopra il video
    if (dockVisible) sidebarContainerReference?.bringToFront()
    dockOverflowReference?.bringToFront()
    qrOverlayReference?.bringToFront()
    popupOverlayReference?.bringToFront()
    passengerKeyboard?.view?.bringToFront()
    driveLockReference?.bringToFront()
    // Il tasto FAB resta sopra il video anche a schermo intero (utente)
    wideFabOverlay?.bringToFront()
    // La svolta di Maps/Waze resta visibile anche con un video a schermo intero (utente, 23/12/2026)
    navCardReference?.bringToFront()
    voiceCardReference?.bringToFront()
    customView = view
    customViewCallback = callback
    closeVideoOnBack.isEnabled = true
    updateFocusMark()
}

internal fun WideScreen.hideCustomView() {
    val view = customView ?: return
    (view.parent as? ViewGroup)?.removeView(view)
    customView = null
    closeVideoOnBack.isEnabled = false
    updateFocusMark()
    try {
        customViewCallback?.onCustomViewHidden()
    } catch (_: Exception) {
    }
    customViewCallback = null
}
