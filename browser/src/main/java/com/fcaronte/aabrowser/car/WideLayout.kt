package com.fcaronte.aabrowser.car
import com.fcaronte.aabrowser.utils.DiagnosticLog
import com.fcaronte.aabrowser.car.WideScreen.Companion.LEFT_BUTTON_MAX_WIDTH
import com.fcaronte.aabrowser.car.WideScreen.Companion.REAL_BOTTOM_PANEL_FRACTION
import com.fcaronte.aabrowser.car.WideScreen.Companion.REAL_BOTTOM_PANEL_FRACTION_PORTRAIT
import com.fcaronte.aabrowser.car.WideScreen.Companion.APP_HOST_BAND_MAX_HEIGHT
import com.fcaronte.aabrowser.car.WideScreen.Companion.TAG
import com.fcaronte.aabrowser.car.WideScreen.Companion.LEFT_BUTTON_MIN_WIDTH
import com.fcaronte.aabrowser.car.WideScreen.Companion.HOST_COLUMN_MIN_DP
import com.fcaronte.aabrowser.car.WideScreen.Companion.HOST_RAIL_DP
import com.fcaronte.aabrowser.car.WideScreen.Companion.HOST_BUTTON_CENTER
import com.fcaronte.aabrowser.car.WideScreen.Companion.HOST_BUTTON_BOTTOM
import com.fcaronte.aabrowser.car.WideScreen.Companion.BUTTON_BAND_MAX_WIDTH
import com.fcaronte.aabrowser.car.WideScreen.Companion.HOST_BUTTON_ZONE_PX
import com.fcaronte.aabrowser.car.WideScreen.Companion.LONE_BUTTON_BOTTOM
import com.fcaronte.aabrowser.car.WideScreen.Companion.LONE_BUTTON_RIGHT
import com.fcaronte.aabrowser.car.WideScreen.Companion.SIDEBAR_ICON_DP
import android.graphics.Rect
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.car.app.CarToast
import androidx.core.view.isVisible
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.smartphone.VirtualSplit
import com.fcaronte.aabrowser.input.DrivingState
import kotlinx.coroutines.flow.first

/** Placing the page(s), the split with the phone app, the popup, the drive lock and the focus mark inside the visible area. */

/** Il tasto «Affianca»: la pagina aperta resta a sinistra e a destra si apre la home per scegliere il secondo sito; di nuovo = si chiude. */
internal fun WideScreen.togglePair() {
    if (pairMode) {
        closePair()
        return
    }
    // Con un'app del telefono davanti si affiancano due app (WideAppPair); col mirroring non si può: prima si chiude l'app
    if (virtualApp.isShown) {
        if (toggleAppPair()) return
        CarToast.makeText(carContext, strings.getString(R.string.pair_needs_no_app), CarToast.LENGTH_LONG).show()
        return
    }
    hideCustomView()
    val second = pageB ?: createSecondPage?.invoke() ?: return
    pageB = second
    pairMode = true
    second.visibility = View.VISIBLE
    focusPage(second)
    // Il dock prende il tasto «Inverti» e la pagina si riadatta
    rebuildDock()
    loadUrl(HomePage.BASE_URL)
    Log.d(TAG, "pair: opened")
}

internal fun WideScreen.closePair() {
    if (!pairMode && pageB == null) return
    pairMode = false
    val first = pageA
    val second = pageB
    pageB = null
    if (first != null) focusPage(first)
    if (second != null) {
        hideCustomView()
        (second.parent as? ViewGroup)?.removeView(second)
        try {
            second.stopLoading()
            second.destroy()
        } catch (_: Exception) {
        }
    }
    mediaSessionManagerB.disconnect()
    pairSwapped = false
    rebuildDock()
    Log.d(TAG, "pair: closed")
}

/** Le due pagine affiancate si scambiano di posto, senza ricaricarsi. */
internal fun WideScreen.swapPages() {
    if (!pairMode) return
    pairSwapped = !pairSwapped
    applyVisibleArea()
    Log.d(TAG, "pair: swapped")
}

/** La pagina attiva diventa [page]: da ora dock, Indietro, scorrimento e tastiera agiscono su di lei. */
internal fun WideScreen.focusPage(page: WebView) {
    if (webView === page) return
    webView = page
    updateFocusMark()
    refreshDockStates()
    Log.d(TAG, "pair: focus on ${if (page === pageA) "first" else "second"}")
}

/**
 * Schermo alto (Android Auto con il layout verticale): i due pannelli dello schermo diviso stanno uno sopra l'altro, non
 * affiancati (utente, 27/11/2026). Dipende dalla superficie, come l'host sceglie il layout.
 */
internal fun WideScreen.splitStacked(): Boolean = surfaceHeight > surfaceWidth

/** La pagina sotto il punto ([x], [y]) nello schermo a due pagine, o null (sidebar, fuori). */
internal fun WideScreen.pagePanelAt(x: Float, y: Float): WebView? {
    if (!pairMode) return null
    return listOfNotNull(pageA, pageB).firstOrNull {
        it.visibility == View.VISIBLE && x >= it.left && x < it.right && y >= it.top && y < it.bottom
    }
}

/** Le due pagine si dividono la regione libera ([baseLeft], [baseRight], [baseTop], [baseBottom]: i margini che avrebbe una pagina sola). */
internal fun WideScreen.layoutPair(baseLeft: Int, baseRight: Int, baseTop: Int = 0, baseBottom: Int = 0) {
    val first = pageA ?: return
    val second = pageB ?: return
    val stacked = splitStacked()
    // Schermo largo: affiancate (la seconda come l'app, percentuale e lato delle Impostazioni). Schermo alto: una sopra l'altra, 50/50
    val panels = if (stacked) {
        VirtualSplit.stackedPanels(
            (surfaceHeight - baseTop - baseBottom).coerceAtLeast(0),
            AppSettings.virtualSplitFractionStacked.value, AppSettings.virtualSplitSide.value
        )
    } else {
        VirtualSplit.panels(
            (surfaceWidth - baseLeft - baseRight).coerceAtLeast(0),
            AppSettings.virtualSplitFraction.value, AppSettings.virtualSplitSide.value
        )
    }
    fun params(view: WebView, start: Int, length: Int) {
        val lp = (view.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        lp.width = ViewGroup.LayoutParams.MATCH_PARENT
        lp.height = ViewGroup.LayoutParams.MATCH_PARENT
        if (stacked) {
            lp.leftMargin = baseLeft
            lp.rightMargin = baseRight
            lp.topMargin = baseTop + start
            lp.bottomMargin = surfaceHeight - (baseTop + start + length)
        } else {
            lp.leftMargin = baseLeft + start
            lp.rightMargin = surfaceWidth - (baseLeft + start + length)
            lp.topMargin = baseTop
            lp.bottomMargin = baseBottom
        }
        view.layoutParams = lp
        view.requestLayout()
    }
    params(if (pairSwapped) second else first, panels.browserStart, panels.browserWidth)
    params(if (pairSwapped) first else second, panels.appStart, panels.appWidth)
}

internal fun WideScreen.applyPageFlags(force: Boolean = false) {
    val wv = webView ?: return
    val area = (stableArea ?: visibleArea)?.takeUnless { it.isEmpty }
    val small = area != null && surfaceWidth > 0 && area.width() < surfaceWidth / 2
    val clear = hostButtonOnLeft || virtualApp.isSplit && surfaceWidth - splitBrowserX[1] >= HOST_BUTTON_ZONE_PX
    val flags = "$small/$clear"
    if (!force && flags == pageFlags) return
    pageFlags = flags
    wv.evaluateJavascript(
        "(function(r){r.classList.toggle('wide-small',$small);" +
            (if (clear) "r.style.setProperty('--host-end','12px');" else "r.style.removeProperty('--host-end');") +
            "})(document.documentElement)",
        null
    )
}

/**
 * Quanto sta sotto, preso dall'host: nel layout verticale di Android Auto (schermo alto) i pulsanti del meteo e della musica
 * e il resto occupano la parte bassa, e la Wide, a schermo normale, ne ha solo una parte (visibile fino a 587 px su 1207,
 * nel log). Prima la pagina restava alta quanto tutta la superficie e finiva tagliata sotto. Una fascia bassa piccola (i 13 px
 * di margine del layout orizzontale) non conta: solo un pannello vero, oltre il 5% dell'altezza.
 */
internal fun WideScreen.bottomPanelPx(): Int {
    val bottom = (stableArea ?: visibleArea)?.takeUnless { it.isEmpty }?.bottom ?: return 0
    val inset = (surfaceHeight - bottom).coerceAtLeast(0)
    // In verticale (grafica nuova di Android Auto) il widget in basso è sempre un pannello vero, anche stretto: la pagina non
    // gli va sotto (utente, 15/12/2026). Il margine minuscolo del layout orizzontale resta ignorato
    val fraction = if (surfaceHeight > surfaceWidth) REAL_BOTTOM_PANEL_FRACTION_PORTRAIT else REAL_BOTTOM_PANEL_FRACTION
    return if (inset > surfaceHeight * fraction) inset else 0
}

/**
 * Da dove partono pagina, app e video a schermo intero con la sidebar nascosta, su uno schermo orizzontale con un margine di
 * Android Auto dal lato del guidatore. Se è la colonna larga (barra più tasto obbligatorio) si parte dove finisce la barra e si passa sotto
 * il solo tasto: da 0 si finiva sotto la barra (utente, 16/12/2026, DPI 100), dal bordo della colonna il tasto faceva da
 * confine (stesso giorno). La barra è larga 96 dp a ogni DPI (registri: 60 px a 100, 84 a 140, 96 a 160, 121 a 201), la
 * colonna col tasto circa 181. Se il margine è solo la barra si parte dal suo bordo.
 */
internal fun WideScreen.hostEdgePx(inset: Int): Int = when {
    isOldLayoutButtonColumn(inset) -> 0
    isHostColumn(inset) -> (HOST_RAIL_DP * surfaceScale()).toInt()
    else -> inset
}

/**
 * Il margine a fianco è la colonna del solo tasto del layout vecchio di Android Auto (la sua barra è fuori dalla superficie)?
 * La sidebar ci sta dentro sotto il tasto, e a sidebar nascosta ci si passa sotto. Sul layout nuovo è sempre falso.
 */
internal fun WideScreen.isOldLayoutButtonColumn(inset: Int): Boolean {
    if (surfaceWidth < surfaceHeight) return false
    if (inset < surfaceWidth * LEFT_BUTTON_MIN_WIDTH || inset > surfaceWidth * LEFT_BUTTON_MAX_WIDTH) return false
    val area = (stableArea ?: visibleArea)?.takeUnless { it.isEmpty } ?: return false
    val scale = surfaceScale()
    return isOldLayoutFrame((surfaceWidth - area.right) / scale, (surfaceHeight - area.bottom) / scale) &&
        isLoneButtonColumn(inset / scale, area.top / scale)
}

/**
 * La cornice che Android Auto lascia a destra e in basso dice quale layout è (registri di un utente, 16/12/2026): nel nuovo è
 * di 7-9 dp a ogni DPI, nel vecchio di 11-20 dp. Si prende la più piccola delle due: l'altra può essere un pannello.
 */
internal fun isOldLayoutFrame(rightDp: Float, bottomDp: Float): Boolean = minOf(rightDp, bottomDp) in 10.5f..24f

/**
 * Nel layout vecchio: oltre 40 dp in alto c'è la fascia del tasto (il tasto è lì e a fianco c'è solo la cornice); altrimenti il
 * margine a fianco, fino a 150 dp (101-120 nei registri), è la colonna del tasto.
 */
internal fun isLoneButtonColumn(widthDp: Float, topDp: Float): Boolean = topDp < 40f && widthDp < 150f

/** Il margine è la colonna larga di Android Auto: barra più tasto obbligatorio. */
internal fun WideScreen.isHostColumn(inset: Int): Boolean =
    inset >= HOST_COLUMN_MIN_DP * surfaceScale() && inset <= surfaceWidth * LEFT_BUTTON_MAX_WIDTH

/** Dichiara alla pagina aperta il layout di ora: va ripetuto a ogni documento nuovo (onPageFinished). */
internal fun WideScreen.publishPageLayout() {
    webView?.evaluateJavascript(pageLayoutScript(pageButtonOnLeft, dockVisible, hostButtonCoverPx)) { values ->
        // Solo quando il tasto copre la pagina e solo quando cambia: con che scala è stato calcolato lo spazio
        val line = "page layout: cover=$hostButtonCoverPx page=$values"
        if (hostButtonCoverPx > 0 && line != lastPageLayoutLine) {
            lastPageLayoutLine = line
            DiagnosticLog.i(TAG, line)
        }
    }
}

/**
 * Lo script di [publishPageLayout]. [coverPx] sono i pixel della pagina, da sinistra, sotto il tasto di Android Auto: le pagine
 * di CarWeb li ricevono in `--host-start` (pixel CSS) con la classe `host-start`, e le loro barre in alto partono da lì.
 */
internal fun pageLayoutScript(buttonOnLeft: Boolean, sidebarVisible: Boolean, coverPx: Int): String =
    // Prima che la pagina abbia il suo elemento radice non c'è niente da fare (dava «Cannot read properties of null»)
    "(function(){var r=document.documentElement;if(!r)return;" +
        "r.classList.toggle('button-on-left',$buttonOnLeft);" +
        "r.classList.toggle('sidebar-visible',$sidebarVisible);" +
        "r.classList.toggle('host-start',${coverPx > 0});" +
        // La scala di una pagina appena aperta può non essere ancora quella definitiva: si rifà a ogni ridimensionamento
        "window.__aabCover=$coverPx;" +
        "var f=function(){var v=window.visualViewport,s=window.devicePixelRatio*(v?v.scale:1);" +
        "r.style.setProperty('--host-start',Math.ceil(window.__aabCover/(s||1))+'px');};" +
        "f();" +
        "if(!window.__aabCoverWatch){window.__aabCoverWatch=true;window.addEventListener('resize',f);" +
        "if(window.visualViewport)window.visualViewport.addEventListener('resize',f);}" +
        "return window.devicePixelRatio+'/'+(window.visualViewport?window.visualViewport.scale:1)+'/'+window.innerWidth;" +
        "})()"

internal fun WideScreen.layoutVisibleArea() {
    val wv = webView ?: return
    val sb = sidebarContainerReference ?: return

    // Impara la fascia dei tasti Google (a tasti nascosti), poi calcola gli inset reali
    learnButtonsReserve()

    val leftAreaM = leftInsetPx()
    val rightAreaM = rightInsetPx()
    val sidebarWidthPx = sidebarWidthPx()

    // Il dock in vista: la pagina parte dal suo bordo; nascosto, la pagina prende tutta l'area libera
    val fixed = dockVisible
    val rtl = sidebarOnRight
    // Il margine dal lato del guidatore (quello di barra e tasto di Android Auto, e della sidebar) e quello dall'altro lato
    val nearAreaM = if (rtl) rightAreaM else leftAreaM

    // Debug DPI: con DPI bassi su Android Auto, il tasto obbligatorio può finire a sinistra
    // (leftAreaM > rightAreaM) anche se la lingua non è RTL. Ma la sidebar NON si sposta:
    // resta a sinistra per LTR (guida a sinistra), a destra per RTL (guida a destra).
    // Il tasto, se appare a sinistra, SOVRAPPONE sidebar e WebView (z-order), non le sposta.
    // Solo una fascia stretta è il tasto: un pannello vero dell'host (impostazioni di Android Auto, player, menu) è più largo
    // della fascia dei tasti e la Wide va accanto a lui, senza i trucchi del tasto (sidebar a 0, pagina e app sotto il pannello)
    // Solo sugli schermi verticali: su quelli orizzontali il margine a sinistra è la barra di Android Auto che galleggia sopra
    // la superficie (grafica nuova di Android Auto, utente, 12/12/2026), e la Wide deve partire accanto a lei, non sotto
    val portrait = surfaceHeight > surfaceWidth
    // In orizzontale con il layout vecchio di Android Auto (la sua barra fuori dalla superficie) a sinistra resta a volte la
    // colonna del solo tasto, più stretta della barra flottante (utente, 16/12/2026): a sidebar nascosta vale come in verticale
    // Layout vecchio di Android Auto: la colonna del solo tasto (più sotto le misure per la sidebar)
    val loneColumn = isOldLayoutButtonColumn(nearAreaM)
    val loneButton = loneColumn && !fixed || !portrait && !fixed && !isHostBar(leftAreaM) &&
        leftAreaM >= surfaceWidth * LEFT_BUTTON_MIN_WIDTH && leftAreaM <= surfaceWidth * LEFT_BUTTON_MAX_WIDTH
    val buttonOnLeft = !rtl && (loneButton || portrait && (
        // La fascia dei tasti (imparata o ricordata) sta a sinistra...
        buttonsReserveLeft() > buttonsReserveRight() ||
            // ...oppure un inset sinistro stretto (3-15% della larghezza) è il tasto, qualunque cosa ci sia a destra: nel log di
            // 26/11/2026 (1494x704, DPI estremi) l'inset era 68 px sia a tutto schermo sia accanto al player di Android Auto
            // (514 px a destra): la regola «sinistra maggiore di destra» non scattava accanto al player e restava un bordo nero
            (leftAreaM >= surfaceWidth * LEFT_BUTTON_MIN_WIDTH && leftAreaM <= surfaceWidth * LEFT_BUTTON_MAX_WIDTH)
        ))
    // sidebarEdge = margine dove inizia la sidebar (sinistra per LTR, destra per RTL)
    // Quando buttonOnLeft=true, il sidebar inizia a 0 per coprire l'area del tasto
    // Con il tasto a sinistra e senza un pannello vero a fianco (solo la fascia stretta) tutto parte da 0: il tasto sta sopra
    // la UI. Con un pannello (la Wide accanto al player di Android Auto) si parte dal suo bordo
    val nearBase = if (buttonOnLeft && leftAreaM <= surfaceWidth * LEFT_BUTTON_MAX_WIDTH) 0 else nearAreaM
    // Barra flottante e tasto di Android Auto nello stesso margine: la sidebar, della sua misura, sta sotto il tasto
    val underColumn = !portrait && isHostColumn(nearAreaM)
    val underHostButton = fixed && (underColumn || loneColumn)
    // A sinistra: in verticale come sopra; in orizzontale nella colonna della barra flottante, anche a dock nascosto
    hostButtonOnLeft = buttonOnLeft || (!rtl && (underColumn || loneColumn))
    // Il tasto di Android Auto non fa mai da barra (utente, 16/12/2026): nel layout vecchio la sidebar sta attaccata alla barra di
    // Android Auto (bordo della superficie) e la pagina alla sidebar, il tasto sta sopra a entrambe; si spostano solo i comandi
    val buttonBottom = if (loneColumn) LONE_BUTTON_BOTTOM else HOST_BUTTON_BOTTOM
    val hostButtonBottom = if (underHostButton) (nearAreaM * buttonBottom).toInt() else 0
    val sidebarEdge = when {
        underHostButton && loneColumn -> 0
        underHostButton -> ((nearAreaM * HOST_BUTTON_CENTER).toInt() - sidebarWidthPx / 2).coerceAtLeast(0)
        else -> nearBase
    }

    val layoutLine = "layout raw=$visibleArea surface=${surfaceWidth}x$surfaceHeight " +
            "stable=$stableArea rawRight=${rawRightInsetPx()} reserveL=${buttonsReserveLeft()} reserveR=${buttonsReserveRight()} -> left=$leftAreaM right=$rightAreaM " +
            "fixed=$fixed rtl=$rtl buttonOnLeft=$buttonOnLeft underHostButton=$underHostButton sidebarEdge=$sidebarEdge dpi=$surfaceDensity"
    // Nel registro condiviso solo quando cambia: sono le misure che servono per capire dove l'host mette le sue barre
    if (layoutLine != lastLayoutLine) {
        lastLayoutLine = layoutLine
        DiagnosticLog.i(TAG, layoutLine)
    }

    if (fixed) {
        sb.visibility = View.VISIBLE
        sb.alpha = 1f
        // Sidebar position basata SOLO su RTL (guida a sinistra = sinistra, guida a destra = destra)
        // buttonOnLeft è solo per debug: il tasto a sinistra per DPI bassi sovrappone (z-order)
        layoutSidebar(sb, sidebarWidthPx, sidebarEdge, rtl, buttonOnLeft, hostButtonBottom)
    } else {
        sb.visibility = View.GONE
    }
    layoutWideFab()

    val lp = (wv.layoutParams as? FrameLayout.LayoutParams)
        ?: FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    lp.width = ViewGroup.LayoutParams.MATCH_PARENT
    lp.height = ViewGroup.LayoutParams.MATCH_PARENT
    if (fixed) {
        // Sidebar position basata SOLO su RTL. Il tasto sovrappone (z-order), non cambia layout.
        if (rtl) {
            // Guida a destra (RTL): sidebar a destra, WebView a sinistra
            lp.leftMargin = leftAreaM
            lp.rightMargin = sidebarEdge + sidebarWidthPx
        } else {
            // Guida a sinistra (LTR) normale: sidebar a sinistra, WebView a destra
            lp.leftMargin = sidebarEdge + sidebarWidthPx
            lp.rightMargin = rightAreaM
        }
    } else {
        // Sidebar nascosta: con la colonna di Android Auto la pagina passa sotto il solo tasto (hostEdgePx); in verticale con il
        // tasto a sinistra parte da 0, per non lasciare il bordo nero
        val nearMargin = if (underColumn || loneColumn) hostEdgePx(nearAreaM) else nearBase
        lp.leftMargin = if (rtl) leftAreaM else nearMargin
        lp.rightMargin = if (rtl) nearMargin else rightAreaM
    }
    lp.topMargin = 0
    // La parte bassa che l'host usa per altro (layout verticale di Android Auto): la pagina finisce dove inizia
    lp.bottomMargin = bottomPanelPx()
    navCardArea.set(
        lp.leftMargin,
        lp.topMargin,
        (surfaceWidth - lp.rightMargin).coerceAtLeast(lp.leftMargin),
        (surfaceHeight - lp.bottomMargin).coerceAtLeast(lp.topMargin)
    )
    wv.layoutParams = lp
    wv.requestLayout()
    // La pagina sa quanto il tasto di Android Auto le copre a sinistra e si scosta (utente, 16/12/2026)
    // Con la sidebar in vista conta solo nel layout vecchio: lì il tasto sporge sulla pagina accanto alla sidebar
    val buttonEnd = if (loneColumn && fixed) (nearAreaM * LONE_BUTTON_RIGHT).toInt() else nearAreaM
    hostButtonCoverPx = if (!rtl && hostButtonOnLeft && (!fixed || loneColumn)) (buttonEnd - lp.leftMargin).coerceAtLeast(0) else 0
    pageButtonOnLeft = buttonOnLeft
    publishPageLayout()
    if (pairMode) layoutPair(lp.leftMargin, lp.rightMargin, lp.topMargin, lp.bottomMargin)
    // L'app del telefono usa tutto lo schermo: il tasto obbligatorio di Android Auto le sta sopra e non le toglie spazio, a
    // qualunque DPI e da qualunque lato (utente, 25/11/2026: bordi a sinistra e in alto che comparivano a certi DPI). Restano
    // fuori solo i pannelli veri dell'host (inset senza la fascia dei tasti), il dock della Wide e le fasce molto più larghe
    // di quella dei tasti (una chiamata in corso), come per il video a schermo intero
    val rawMargins = visibleArea?.takeUnless { it.isEmpty }?.let { fullscreenMargins(it) } ?: IntArray(4)
    val bigBandV = surfaceHeight * APP_HOST_BAND_MAX_HEIGHT
    val nearApp = if (underHostButton) sidebarEdge else if (!fixed && (underColumn || loneColumn)) hostEdgePx(nearAreaM) else nearBase
    val appMargins = intArrayOf(
        if (rtl) leftAreaM else nearApp,
        if (rawMargins[1] > bigBandV) rawMargins[1] else 0,
        if (rtl) nearApp else rightAreaM,
        if (rawMargins[3] > bigBandV || isHostBar(rawMargins[3])) rawMargins[3] else 0,
    )
    // Il salvaschermo copre l'area di CarWeb (sidebar compresa), mai i pannelli di Android Auto a fianco o sotto
    saver.setMargins(appMargins[0], appMargins[1], appMargins[2], maxOf(appMargins[3], bottomPanelPx()))
    if (fixed) {
        if (rtl) appMargins[2] = maxOf(appMargins[2], lp.rightMargin)
        else appMargins[0] = maxOf(appMargins[0], lp.leftMargin)
    }
    // Schermo diviso (VirtualSplit): la regione dell'app (senza la sidebar) si divide in due, 65/35 di serie: l'app ha il suo
    // pannello e la pagina l'altro, visibile e toccabile. Il confine è lo stesso per tutti e due
    virtualApp.stacked = splitStacked()
    otherApp.stacked = splitStacked()
    // Con due app la seconda prende il pannello del browser (la pagina è nascosta)
    val pair = twoApps
    var otherMargins: IntArray? = null
    if (virtualApp.isSplit) {
        if (splitStacked()) {
            // Schermo alto: il browser sopra e l'app sotto (o al contrario, dal lato scelto), 50/50 di serie, a tutta larghezza
            val regionTop = appMargins[1]
            val regionHeight = (surfaceHeight - appMargins[1] - appMargins[3]).coerceAtLeast(0)
            val panels = VirtualSplit.stackedPanels(
                regionHeight, AppSettings.virtualSplitFractionStacked.value, AppSettings.virtualSplitSide.value
            )
            lp.topMargin = maxOf(lp.topMargin, regionTop + panels.browserStart)
            lp.bottomMargin = maxOf(lp.bottomMargin, surfaceHeight - (regionTop + panels.browserStart + panels.browserWidth))
            wv.layoutParams = lp
            wv.requestLayout()
            if (pair) otherMargins = intArrayOf(
                appMargins[0], regionTop + panels.browserStart,
                appMargins[2], surfaceHeight - (regionTop + panels.browserStart + panels.browserWidth)
            )
            appMargins[1] = regionTop + panels.appStart
            appMargins[3] = surfaceHeight - (regionTop + panels.appStart + panels.appWidth)
            splitBrowserY = intArrayOf(regionTop + panels.browserStart, regionTop + panels.browserStart + panels.browserWidth)
            splitAppY = intArrayOf(regionTop + panels.appStart, regionTop + panels.appStart + panels.appWidth)
            splitBrowserX = intArrayOf(appMargins[0], surfaceWidth - appMargins[2])
            splitAppX = splitBrowserX
            splitTopY = appMargins[1]
        } else {
            val regionLeft = appMargins[0]
            val regionWidth = (surfaceWidth - appMargins[0] - appMargins[2]).coerceAtLeast(0)
            // Mai un pannello troppo stretto per il dito: la barra dell'app più 240 dp dell'auto (VirtualSplit.MIN_DISPLAY_DP)
            val minAppPanel = (VirtualSplit.MIN_DISPLAY_DP * surfaceDensity / 160f).toInt() + (if (dockVisible) sidebarWidthPx() else 0)
            val panels = VirtualSplit.panels(
                regionWidth, AppSettings.virtualSplitFraction.value, AppSettings.virtualSplitSide.value, minAppPanel
            )
            lp.leftMargin = maxOf(lp.leftMargin, regionLeft + panels.browserStart)
            lp.rightMargin = maxOf(lp.rightMargin, surfaceWidth - (regionLeft + panels.browserStart + panels.browserWidth))
            wv.layoutParams = lp
            wv.requestLayout()
            if (pair) otherMargins = intArrayOf(
                regionLeft + panels.browserStart, appMargins[1],
                surfaceWidth - (regionLeft + panels.browserStart + panels.browserWidth), appMargins[3]
            )
            appMargins[0] = regionLeft + panels.appStart
            appMargins[2] = surfaceWidth - (regionLeft + panels.appStart + panels.appWidth)
            splitBrowserX = intArrayOf(regionLeft + panels.browserStart, regionLeft + panels.browserStart + panels.browserWidth)
            splitAppX = intArrayOf(regionLeft + panels.appStart, regionLeft + panels.appStart + panels.appWidth)
            splitBrowserY = intArrayOf(0, surfaceHeight)
            splitAppY = splitBrowserY
            splitTopY = appMargins[1]
        }
    }
    // Tasto dell'host a sinistra e barra dell'app sul suo bordo (non lontana, come in split con l'app a destra): i tasti scendono
    // come quelli del dock, che si abbassano di un'icona più 24 px
    val barIcon = minOf((SIDEBAR_ICON_DP * sidebarSizeScale() * surfaceScale()).toInt(), sidebarWidthPx)
    fun place(app: WideVirtualApp, margins: IntArray) {
        val barUnderHostButton = buttonOnLeft && !rtl && margins[0] < surfaceWidth * BUTTON_BAND_MAX_WIDTH ||
            underHostButton && margins[if (rtl) 2 else 0] < nearAreaM
        // Guida a destra, barra dell'app sul bordo destro (dock nascosto): parte sotto il tasto in alto a destra
        val barUnderTopButton = rtl && !underHostButton && margins[2] <= nearAreaM
        app.setTopOffset(
            when {
                barUnderTopButton -> (hostTopStripPx() - margins[1]).coerceAtLeast(0)
                !barUnderHostButton -> 0
                underHostButton -> hostButtonBottom
                else -> barIcon + 24
            }
        )
        app.layout(leftPx = margins[0], topPx = margins[1], rightPx = margins[2], bottomPx = margins[3])
    }
    virtualApp.fillsPane = false
    otherApp.fillsPane = true
    virtualApp.setSwapVisible(pair)
    otherApp.setSwapVisible(pair)
    place(virtualApp, appMargins)
    otherMargins?.let { place(otherApp, it) }
    wv.post {
        Log.d(
            TAG,
            "WEBVIEW real left=${wv.left} right=${wv.right} width=${wv.width} " +
                    "backdropWidth=${backdrop?.width} marginL=${lp.leftMargin} marginR=${lp.rightMargin} " +
                    "top=${wv.top} bottom=${wv.bottom} height=${wv.height} backdropHeight=${backdrop?.height} marginT=${lp.topMargin} marginB=${lp.bottomMargin}"
        )
    }
    // Un video a schermo intero riempie solo il pannello della pagina attiva (con due pagine: la sua metà)
    customView?.let { layoutCustomView(it, (wv.layoutParams as? FrameLayout.LayoutParams) ?: lp) }
    updateFocusMark()

    updatePopupPosition()
    updateVoiceCardPosition()
    passengerKeyboard?.layout(overlayArea())
    layoutDriveLock()
}

/**
 * Popup tastiera/microfono al centro dell'area libera dall'interfaccia di Android Auto, tutto dentro.
 * La scheda si misura subito: alla prima apertura era GONE e la sua larghezza valeva 0, quindi finiva
 * spostata di mezza scheda, e su schermi grandi in parte sotto i tasti dell'host (non toccabile).
 */
internal fun WideScreen.updatePopupPosition() {
    val overlay = popupOverlayReference ?: return
    val card = overlay.getChildAt(0) as? LinearLayout ?: return
    val lp = card.layoutParams as? FrameLayout.LayoutParams ?: return
    val r = visibleArea?.takeUnless { it.isEmpty } ?: Rect(0, 0, surfaceWidth, surfaceHeight)

    card.measure(
        View.MeasureSpec.makeMeasureSpec(r.width(), View.MeasureSpec.AT_MOST),
        View.MeasureSpec.makeMeasureSpec(r.height(), View.MeasureSpec.AT_MOST)
    )
    val w = card.measuredWidth
    val h = card.measuredHeight
    lp.gravity = Gravity.TOP or Gravity.START
    lp.leftMargin = (r.centerX() - w / 2).coerceIn(r.left, maxOf(r.left, r.right - w))
    lp.topMargin = (r.centerY() - h / 2).coerceIn(r.top, maxOf(r.top, r.bottom - h))
    card.layoutParams = lp
}

/**
 * Quale pannello riceve scorrimenti e Indietro (l'host non dà la posizione del dito: è l'ultimo toccato): un bordo azzurro che
 * compare e sfuma quando il pannello attivo cambia e all'inizio di uno scorrimento ([scrolling]). Fisso sembrava un difetto
 * grafico (utente, 15/11/2026), senza niente non si capiva chi si sarebbe mosso (utente, 13/12/2026). Non prende tocchi.
 */
internal fun WideScreen.updateFocusMark(scrolling: Boolean = false) {
    val mark = focusMarkReference ?: return
    // Dopo il prossimo giro di impaginazione: le misure dei pannelli possono essere appena cambiate
    mark.post {
        val target: Any? = when {
            twoApps -> if (otherFocused) otherApp else virtualApp
            virtualApp.isShown && virtualApp.isSplit -> if (virtualApp.focusedOnApp) virtualApp else webView
            pairMode && pageB != null -> webView
            else -> null
        }
        val changed = target !== focusMarkTarget
        focusMarkTarget = target
        val bounds = when (target) {
            is WideVirtualApp -> target.bounds
            is View -> Rect(target.left, target.top, target.right, target.bottom)
            else -> null
        }
        if (bounds == null || bounds.isEmpty) {
            mark.animate().cancel()
            mark.visibility = View.GONE
        } else if (changed || scrolling) {
            mark.layoutParams = FrameLayout.LayoutParams(bounds.width(), bounds.height(), Gravity.TOP or Gravity.START).apply {
                leftMargin = bounds.left
                topMargin = bounds.top
            }
            mark.animate().cancel()
            mark.alpha = 1f
            mark.visibility = View.VISIBLE
            mark.animate().alpha(0f).setStartDelay(FOCUS_MARK_HOLD_MS).setDuration(FOCUS_MARK_FADE_MS)
                .withEndAction { mark.visibility = View.GONE }
        }
    }
}

private const val FOCUS_MARK_HOLD_MS = 600L
private const val FOCUS_MARK_FADE_MS = 500L

/** Il punto (coordinate della superficie) sta sul pannello della pagina, che nello schermo diviso è la sua WebView. */
internal fun WideScreen.inBrowserPanel(x: Float, y: Float): Boolean {
    val wv = webView ?: return false
    return wv.visibility == View.VISIBLE && x >= wv.left && x < wv.right && y >= wv.top && y < wv.bottom
}

/**
 * Area della tastiera passeggero e dell'avviso in movimento: quella libera anche coi tasti di Android Auto
 * visibili (stable area), così la tastiera non si sposta sotto il dito quando i tasti compaiono o spariscono.
 */
internal fun WideScreen.overlayArea(): Rect =
    (stableArea ?: visibleArea)?.takeUnless { it.isEmpty } ?: Rect(0, 0, surfaceWidth, surfaceHeight)

/**
 * Auto in movimento (lo dice Android Auto) e Modalità passeggero spenta: la pagina resta coperta da un avviso che
 * spiega come sbloccarla e i tocchi si fermano. Audio, player di Android Auto e comandi vocali vanno avanti.
 */
internal fun WideScreen.applyDriveLock() {
    val overlay = driveLockReference ?: return
    val locked = DrivingState.isLocked
    if (locked == overlay.isVisible) return
    if (locked) {
        handler.removeCallbacks(hidePopupRunnable)
        popupOverlayReference?.visibility = View.GONE
        isInputPopupVisible = false
    }
    overlay.isVisible = locked
    layoutDriveLock()
    Log.d(TAG, "Drive lock ${if (locked) "on" else "off"}")
}

// Avviso al centro dell'area libera, largo al massimo quanto lei
internal fun WideScreen.layoutDriveLock() {
    val card = driveLockCardReference ?: return
    val lp = card.layoutParams as? FrameLayout.LayoutParams ?: return
    val r = overlayArea()
    val margin = (24 * card.resources.displayMetrics.density).toInt()
    card.measure(
        View.MeasureSpec.makeMeasureSpec((r.width() - 2 * margin).coerceAtLeast(0), View.MeasureSpec.AT_MOST),
        View.MeasureSpec.makeMeasureSpec(r.height(), View.MeasureSpec.AT_MOST)
    )
    lp.gravity = Gravity.TOP or Gravity.START
    lp.width = card.measuredWidth
    lp.leftMargin = (r.centerX() - card.measuredWidth / 2).coerceAtLeast(r.left)
    lp.topMargin = (r.centerY() - card.measuredHeight / 2).coerceAtLeast(r.top)
    card.layoutParams = lp
}
