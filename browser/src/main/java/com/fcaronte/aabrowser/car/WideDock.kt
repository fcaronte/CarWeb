package com.fcaronte.aabrowser.car
import com.fcaronte.aabrowser.car.WideScreen.Companion.DOCK_DISABLED_ALPHA
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.car.app.CarToast
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.lifecycleScope
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.model.FavoriteSite
import com.fcaronte.aabrowser.model.FavoritesRepository
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.settings.SidebarAction
import com.fcaronte.aabrowser.settings.SidebarHost
import com.fcaronte.aabrowser.adblock.AdBlockHost
import com.fcaronte.aabrowser.web.DesktopModeSites
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.utils.DiagnosticLog
import com.fcaronte.aabrowser.utils.QRCodeUtils
import kotlinx.coroutines.flow.drop
import com.fcaronte.aabrowser.web.UrlUtils
import com.fcaronte.aabrowser.web.WebViewScriptRouter
import kotlinx.coroutines.launch
import java.util.UUID

/** The Wide's dock (sidebar): buttons, their actions, states, the share code and the per-site desktop choice. */

/** Mostra o nasconde il dock e, insieme, la barra dell'app del telefono se ce n'è una aperta: la pagina si riadatta. */
internal fun WideScreen.toggleDock() {
    if (saver.userActed()) return
    dockVisible = !dockVisible
    AppSettings.setWideDockVisible(carContext, dockVisible)
    closeDockOverflow()
    navCardListener?.invoke() // la scheda della svolta si allinea alle tessere, con o senza sidebar
    virtualApp.setSidebarVisible(dockVisible)
    otherApp.setSidebarVisible(dockVisible)
    // Se la barra di un'app restasse in vista, il registro dice in che stato era
    DiagnosticLog.i("WideDock", "dock visible=$dockVisible mode=$dockMode app=${virtualApp.isShown} split=${virtualApp.isSplit}")
    applyVisibleArea()
}

/** Disattiva la modalità sidebar: nasconde la barra e fa aprire al tasto rotondo il menu completo a ventaglio. */
internal fun WideScreen.disableDockMode() {
    if (saver.userActed()) return
    dockMode = false
    dockVisible = false
    AppSettings.setWideDockMode(carContext, false)
    AppSettings.setWideDockVisible(carContext, false)
    closeDockOverflow()
    navCardListener?.invoke()
    virtualApp.setSidebarVisible(false)
    otherApp.setSidebarVisible(false)
    DiagnosticLog.i("WideDock", "dock mode off (fan menu)")
    applyVisibleArea()
    wakeWideFab()
}

/** Riattiva la modalità sidebar dal menu a ventaglio e la mostra subito. */
internal fun WideScreen.enableDockMode() {
    dockMode = true
    dockVisible = true
    AppSettings.setWideDockMode(carContext, true)
    AppSettings.setWideDockVisible(carContext, true)
    closeWideFabMenu(animate = false)
    navCardListener?.invoke()
    virtualApp.setSidebarVisible(true)
    otherApp.setSidebarVisible(true)
    DiagnosticLog.i("WideDock", "dock mode on")
    applyVisibleArea()
    wakeWideFab()
}

/** Tasto fisso in fondo al dock: disattiva la sidebar e passa al menu completo a ventaglio (come nella Main). */
internal fun WideScreen.buildDockHideButton(ctx: android.content.Context): ImageButton = ImageButton(ctx).apply {
    background = null
    scaleType = ImageView.ScaleType.FIT_CENTER
    setImageBitmap(WideDockIcons.hideSidebar())
    contentDescription = strings.getString(R.string.dock_turn_off)
    setOnClickListener { disableDockMode() }
}

/** I tasti da mostrare: quelli scelti dall'utente che la Wide sa fare (niente schede: ha una pagina sola). */
internal fun WideScreen.dockActions(): List<SidebarAction> =
    SidebarAction.inDock(SidebarAction.forHost(AppSettings.sidebarActions.value, SidebarHost.WIDE), pairMode)

/** Mette nel dock i tasti scelti dall'utente, al posto di quelli che c'erano. */
internal fun WideScreen.fillDock(sb: LinearLayout) {
    val ctx = sb.context
    closeDockOverflow()
    sb.removeAllViews()
    dockOverflowReference?.let { panel ->
        for (c in 0 until panel.childCount) (panel.getChildAt(c) as LinearLayout).removeAllViews()
        panel.removeAllViews()
    }
    dockButtons.clear()
    for (action in dockActions()) {
        val button = ImageButton(ctx).apply {
            background = null
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(WideDockIcons.bitmap(action))
            contentDescription = strings.getString(action.labelRes)
            setOnClickListener { performDockAction(action) }
        }
        dockButtons[action] = button
        sb.addView(button)
    }
    applySidebarColors()
    refreshDockStates()
}

/** Cambiata la scelta dei tasti (Impostazioni): il dock si ricostruisce e la pagina si riadatta. */
internal fun WideScreen.rebuildDock() {
    val sb = sidebarContainerReference ?: return
    fillDock(sb)
    applyVisibleArea()
}

internal fun WideScreen.watchDockActions() {
    lifecycleScope.launch {
        snapshotFlow { AppSettings.sidebarActions.value }.drop(1).collect { rebuildDock() }
    }
}

// La dimensione del dock cambia dalla pagina delle impostazioni: il dock e la pagina si riadattano
internal fun WideScreen.watchSidebarSize() {
    lifecycleScope.launch {
        snapshotFlow { AppSettings.wideSidebarSize.value }.drop(1).collect { applyVisibleArea() }
    }
}

internal fun WideScreen.watchFabVisibility() {
    lifecycleScope.launch {
        snapshotFlow { AppSettings.wideHideFabWhenSidebar.value }.drop(1).collect { layoutWideFab() }
    }
}

// I preferiti cambiati altrove (Impostazioni, ripristino, la stella): desktop e zoom si rileggono, e la home aperta si aggiorna
internal fun WideScreen.watchFavorites() {
    lifecycleScope.launch {
        snapshotFlow { FavoritesRepository.externalChanges.value }.drop(1).collect {
            favoritesCache = null
            webView?.takeIf { it.url?.startsWith(HomePage.BASE_URL) == true }
                ?.evaluateJavascript("window.aabRefresh && window.aabRefresh();", null)
        }
    }
}

internal fun WideScreen.watchVirtualSplit() {
    lifecycleScope.launch {
        snapshotFlow {
            Triple(AppSettings.virtualSplitEnabled.value, AppSettings.virtualSplitFraction.value, AppSettings.virtualSplitSide.value)
        }.drop(1).collect { refreshSplit() }
    }
}

/**
 * Lo stato dei tasti che dipendono dalla pagina: scudo e desktop del sito, preferiti e condividi solo su una pagina
 * web (non sulla home e su CarWeb Media). Si chiama a ogni pagina finita e quando qualcosa cambia.
 */
internal fun WideScreen.refreshDockStates() {
    val url = webView?.url ?: lastUrl
    val site = currentAdBlockSite()
    val webPage = site != null
    dockButtons[SidebarAction.ADBLOCK]?.let { button ->
        button.setImageBitmap(WideDockIcons.bitmap(SidebarAction.ADBLOCK, site != null && AdBlockHost.isWhitelisted(site)))
        setDockEnabled(button, webPage)
    }
    dockButtons[SidebarAction.DESKTOP]?.let { button ->
        val enabled = desktopModeEnabled(url)
        val toggleEnabled = desktopModeToggleEnabled(url)
        button.setImageBitmap(WideDockIcons.bitmap(SidebarAction.DESKTOP, enabled))
        button.contentDescription = strings.getString(desktopModeActionLabel(enabled, toggleEnabled))
        // Resta toccabile anche quando non si può cambiare: il tocco spiega perché (siti che vogliono il desktop)
        button.alpha = if (toggleEnabled) 1f else DOCK_DISABLED_ALPHA
    }
    dockButtons[SidebarAction.FAVORITE]?.let { setDockEnabled(it, webPage) }
    dockButtons[SidebarAction.SHARE]?.let { setDockEnabled(it, webPage) }
}

internal fun WideScreen.setDockEnabled(button: ImageButton, enabled: Boolean) {
    button.isEnabled = enabled
    button.alpha = if (enabled) 1f else DOCK_DISABLED_ALPHA
}

internal fun WideScreen.performDockAction(action: SidebarAction) {
    when (action) {
        SidebarAction.HOME -> goHome()
        SidebarAction.BACK -> goBack()
        SidebarAction.FORWARD -> goForward()
        SidebarAction.RELOAD -> webView?.reload()
        SidebarAction.SEARCH -> openSearch()
        SidebarAction.FAVORITE -> addCurrentPageToFavorites()
        SidebarAction.ADBLOCK -> toggleAdBlockForSite()
        SidebarAction.DESKTOP -> toggleDesktopModeForSite()
        SidebarAction.VOICE -> toggleVoiceCommand()
        SidebarAction.SHARE -> showShareCode()
        SidebarAction.SETTINGS -> loadUrl(LocalPlayer.SETTINGS_URL)
        SidebarAction.EXIT -> closeApp()
        SidebarAction.PAIR -> togglePair()
        SidebarAction.SWAP -> swapPages()
        SidebarAction.MOVE_FAB -> enterMoveMode()
        // Le schede sono solo della Main: la Wide ha una pagina sola
        SidebarAction.TABS -> Unit
    }
}

internal fun WideScreen.enterMoveMode() {
    AppSettings.setWideFabMoveMode(carContext, true)
    layoutWideFab()
    wakeWideFab()
    CarToast.makeText(carContext, strings.getString(R.string.move_fab_hint), CarToast.LENGTH_SHORT).show()
    val btn = wideFabButton ?: return
    btn.animate().cancel()
    btn.alpha = 1f
    btn.animate().alpha(0.3f).setDuration(100L).withEndAction {
        btn.animate().alpha(1f).setDuration(100L).start()
    }.start()
}

/** La pagina aperta tra i preferiti (come la stella del tasto a ventaglio della Main), se non c'è già. */
internal fun WideScreen.addCurrentPageToFavorites() {
    val view = webView ?: return
    val url = view.url?.takeIf { UrlUtils.isWebUrl(it) } ?: return
    // Le pagine di CarWeb hanno già il loro posto nella home: la stella non le aggiunge
    if (FavoritesRepository.isOwnPage(url)) {
        CarToast.makeText(carContext, strings.getString(R.string.favorite_not_allowed), CarToast.LENGTH_SHORT).show()
        return
    }
    val repository = FavoritesRepository(carContext)
    val list = repository.loadFavorites().toMutableList()
    val known = FavoritesRepository.normalizeUrl(url)
    if (list.none { FavoritesRepository.normalizeUrl(it.url) == known }) {
        val name = view.title?.trim()?.takeIf { it.isNotEmpty() } ?: siteHost(url) ?: url
        list.add(FavoriteSite(id = UUID.randomUUID().toString(), name = name, url = url))
        repository.saveFavorites(list)
        favoritesCache = null
        // La Main tiene la sua lista in memoria: si rilegge (prima la stella della Wide le restava invisibile)
        FavoritesRepository.notifyExternalChange()
        Snapshot.sendApplyNotifications()
    }
    CarToast.makeText(carContext, strings.getString(R.string.favorite_added), CarToast.LENGTH_SHORT).show()
}

/** Il codice QR della pagina aperta, da leggere con il telefono: una scheda al centro, un tocco la chiude. */
internal fun WideScreen.showShareCode() {
    val url = webView?.url?.takeIf { UrlUtils.isWebUrl(it) } ?: return
    val overlay = qrOverlayReference ?: return
    val bitmap = QRCodeUtils.generateQRCode(url, 512) ?: return
    val side = (minOf(surfaceWidth, surfaceHeight) * 0.55f).toInt().coerceAtLeast(160)
    qrImageReference?.apply {
        setImageBitmap(bitmap)
        layoutParams = (layoutParams as? LinearLayout.LayoutParams)?.also {
            it.width = side
            it.height = side
        } ?: LinearLayout.LayoutParams(side, side)
    }
    qrUrlReference?.text = url
    overlay.visibility = View.VISIBLE
    closeQrOnBack.isEnabled = true
}

internal fun WideScreen.hideShareCode() {
    qrOverlayReference?.visibility = View.GONE
    closeQrOnBack.isEnabled = false
}

internal fun WideScreen.desktopModeEnabled(url: String?): Boolean =
    !url.isNullOrBlank() && !url.startsWith(HomePage.BASE_URL) && needsDesktopForUrl(url)

internal fun WideScreen.desktopModeToggleEnabled(url: String?): Boolean =
    url != null && !url.startsWith(HomePage.BASE_URL) &&
            !WebViewScriptRouter.isDesktopRequired(url) &&
            !(daznDesktopForced && isDazn(url))

internal fun WideScreen.desktopModeActionLabel(enabled: Boolean, toggleEnabled: Boolean): Int = when {
    !toggleEnabled -> R.string.desktop_mode_this_site
    enabled -> R.string.desktop_mode_switch_to_mobile
    else -> R.string.desktop_mode_switch_to_desktop
}

internal fun WideScreen.toggleDesktopModeForSite() {
    val site = currentAdBlockSite() ?: return
    val url = webView?.url ?: lastUrl
    if (url != null && (WebViewScriptRouter.isDesktopRequired(url) || (daznDesktopForced && isDazn(url)))) {
        CarToast.makeText(
            carContext,
            strings.getString(R.string.desktop_mode_required_notice),
            CarToast.LENGTH_SHORT
        ).show()
        return
    }
    if (!desktopModeToggleEnabled(url)) return
    val enabled = !desktopModeEnabled(url)
    // Senza scelta per il sito vale il preferito, altrimenti mobile
    DesktopModeSites.setOverride(
        carContext, site, enabled,
        baseline = favoriteFor(url)?.isDesktopMode ?: false
    )
    CarToast.makeText(
        carContext,
        strings.getString(
            if (enabled) R.string.desktop_mode_site_on else R.string.desktop_mode_site_off,
            site
        ),
        CarToast.LENGTH_SHORT
    ).show()

    webView?.let { view ->
        val currentUrl = view.url ?: url
        applyUserAgent(view, currentUrl)
        if (WebViewScriptRouter.isYouTubeUrl(currentUrl)) {
            val targetUrl = if (enabled) {
                WebViewScriptRouter.convertYouTubeToDesktopUrl(currentUrl ?: "")
            } else {
                WebViewScriptRouter.convertYouTubeToMobileUrl(currentUrl ?: "")
            }
            if (targetUrl != currentUrl) {
                view.loadUrl(targetUrl)
            } else if (!currentUrl.isNullOrBlank()) {
                view.loadUrl(currentUrl)
            } else {
                view.reload()
            }
        } else if (!currentUrl.isNullOrBlank()) {
            view.loadUrl(currentUrl)
        } else {
            view.reload()
        }
    }
    refreshDockStates()
}

internal fun WideScreen.watchDesktopModeSites() {
    lifecycleScope.launch {
        snapshotFlow { DesktopModeSites.version.value }.drop(1).collect {
            val view = webView
            val url = view?.url
            if (view != null && !url.isNullOrBlank() && UrlUtils.isWebUrl(url) &&
                needsDesktopForUrl(url) != WebViewScriptRouter.hasDesktopUserAgent(view)
            ) {
                applyUserAgent(view, url)
                val needsDesktop = needsDesktopForUrl(url)
                if (WebViewScriptRouter.isYouTubeUrl(url)) {
                    val targetUrl = if (needsDesktop) {
                        WebViewScriptRouter.convertYouTubeToDesktopUrl(url)
                    } else {
                        WebViewScriptRouter.convertYouTubeToMobileUrl(url)
                    }
                    if (targetUrl != url) {
                        view.loadUrl(targetUrl)
                    } else {
                        view.loadUrl(url)
                    }
                } else {
                    view.loadUrl(url)
                }
            }
            refreshDockStates()
        }
    }
}
