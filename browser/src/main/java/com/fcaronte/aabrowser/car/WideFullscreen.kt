package com.fcaronte.aabrowser.car
import com.fcaronte.aabrowser.car.WideScreen.Companion.TAG
import com.fcaronte.aabrowser.car.WideScreen.Companion.BUTTON_BAND_MAX_HEIGHT
import com.fcaronte.aabrowser.car.WideScreen.Companion.BUTTON_BAND_MAX_WIDTH
import android.graphics.Color
import android.graphics.Rect
import android.util.Log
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
        if (isRtl) margins[2] = maxOf(margins[2], pageLp?.rightMargin ?: 0)
        else margins[0] = maxOf(margins[0], pageLp?.leftMargin ?: 0)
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
    Log.d(TAG, "Fullscreen video margins l=${lp.leftMargin} t=${lp.topMargin} r=${lp.rightMargin} b=${lp.bottomMargin}")
}

/**
 * Video a schermo intero (CarWeb Media e tutti i siti): va sotto le fasce dei tasti di Android Auto ed è centrato
 * sullo schermo (utente, 10/11/2026: la fascia del tasto in alto a destra lo spingeva in basso). I comandi dei siti
 * negli angoli possono finire sotto quei tasti: dallo schermo intero si esce anche con Indietro (goBack). Il menu
 * fisso lo decide layoutCustomView. Restano fuori i pannelli (split) e quello che Android Auto toglie in più del
 * solito in questa disposizione, come la chiamata in corso. [sinistra, alto, destra, basso]
 */
internal fun WideScreen.fullscreenMargins(area: Rect): IntArray {
    val key = usualAreaKey(area)
    val sideBand = surfaceWidth * BUTTON_BAND_MAX_WIDTH
    val edgeBand = surfaceHeight * BUTTON_BAND_MAX_HEIGHT
    val left = area.left.coerceAtLeast(0)
    val right = (surfaceWidth - area.right).coerceAtLeast(0)
    val top = area.top.coerceAtLeast(0)
    val bottom = (surfaceHeight - area.bottom).coerceAtLeast(0)
    val usualTop = usualAreaTop[key] ?: area.top
    val usualBottom = usualAreaBottom[key] ?: area.bottom
    return intArrayOf(
        if (left <= sideBand) 0 else left,
        if (top <= edgeBand && area.top <= usualTop) 0 else top,
        if (right <= sideBand) 0 else right,
        if (bottom <= edgeBand && area.bottom >= usualBottom) 0 else bottom,
    )
}

internal fun WideScreen.usualAreaKey(area: Rect): String = "${surfaceWidth}x$surfaceHeight ${area.left}-${area.right}"

// Solo aree assestate (dopo l'animazione dei tasti), così un passaggio intermedio non conta come il solito
internal fun WideScreen.noteUsualArea() {
    val area = visibleArea?.takeUnless { it.isEmpty } ?: return
    val key = usualAreaKey(area)
    usualAreaTop[key] = minOf(usualAreaTop[key] ?: area.top, area.top)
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
