package com.fcaronte.aabrowser.ui
import android.content.Context
import androidx.lifecycle.LifecycleOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.mediaservice.CarMediaService
import com.fcaronte.aabrowser.mediaservice.MediaFocusManager
import com.fcaronte.aabrowser.model.FavoritesViewModel
import com.fcaronte.aabrowser.model.TabManager
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.smartphone.ShizukuManager
import com.fcaronte.aabrowser.smartphone.VirtualApps
import com.fcaronte.aabrowser.utils.AppLog
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.player.MediaVoice
import com.fcaronte.aabrowser.web.UrlUtils
import com.fcaronte.aabrowser.voice.VoiceCommandRouter
import com.fcaronte.aabrowser.voice.VoiceCommands

/**
 * What a voice command may touch on the Main: the screen, the page-opened flag, the feedback card, the reload of the active page.
 * The composable's state is reached through the functions passed in.
 */
internal class MainVoiceHost(
    val context: Context,
    val localizedContext: Context,
    val lifecycleOwner: LifecycleOwner,
    val favoritesViewModel: FavoritesViewModel,
    val bringToFront: (() -> Unit)?,
    val isAutomotive: Boolean,
    val goBack: () -> Unit,
    val onInteraction: () -> Unit,
    private val readScreen: () -> Screen,
    private val writeScreen: (Screen) -> Unit,
    private val writeFeedback: (String?) -> Unit,
    private val markPageOpened: () -> Unit,
    val reloadPage: () -> Unit,
) {
    var currentScreen: Screen
        get() = readScreen()
        set(value) = writeScreen(value)
    var feedbackMessage: String?
        get() = null
        set(value) = writeFeedback(value)
    var commandOpenedPage: Boolean
        get() = false
        set(value) { if (value) markPageOpened() }
}

/**
 * Comandi vocali: tasto microfono (barra delle schede e menu) e "Ok Google, metti … su AABrowser".
 * Il comando diventa un piano (VoiceCommands, uguale per la Wide) e qui si esegue con le schede.
 */
internal fun runMainVoiceCommand(command: VoiceCommands.Command, host: MainVoiceHost) = with(host) {
    val currentUrl = TabManager.activeTab?.url?.takeIf { currentScreen == Screen.Browser }
    val searchBase = localizedContext.getString(AppSettings.effectiveSearchEngine.baseUrlRes)
    val planned = VoiceCommands.plan(
        command,
        currentUrl,
        favoritesViewModel.favorites.toList(),
        webSearchUrl = { query -> UrlUtils.normalizeInput(query, searchBase) },
        playerOwned = MediaFocusManager.getActiveSource() != null
    )
    // Un'app del telefono («apri …», «chiedi a …»): se non c'è o manca Shizuku si fa il ripiego
    var app: com.fcaronte.aabrowser.voice.VoiceApps.Match? = null
    val plan = if (planned is VoiceCommands.Plan.App) {
        app = com.fcaronte.aabrowser.voice.VoiceApps.resolve(context, planned)
        if (app != null) planned else planned.fallback ?: VoiceCommands.Plan.Home
    } else planned
    AppLog.d(VoiceCommandRouter.DEBUG_TAG, "Main executes $command -> ${plan::class.simpleName}")
    android.util.Log.i("VoiceCommand", "Main runs ${command::class.simpleName} -> ${plan::class.simpleName}, state=${lifecycleOwner.lifecycle.currentState}")
    // Con la Main dietro (tasto 🎤 del player, doppio tocco su ⏮, assistente) l'interfaccia è ferma e la pagina
    // non si carica finché non torna davanti: Android Auto la riporta in primo piano. I comandi del player vanno
    // anche così
    if (plan !is VoiceCommands.Plan.Player && !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
        AppLog.d("MainScreen", "Voice command with the Main behind: bringing it to front")
        bringToFront?.invoke()
    }
    when (plan) {
        is VoiceCommands.Plan.Load -> {
            commandOpenedPage = true
            val favorite = plan.favorite
            when {
                favorite != null -> TabManager.openOrSwitchTo(
                    url = favorite.url,
                    title = favorite.name,
                    faviconUrl = favorite.faviconUrl,
                    desktopModeOverride = favorite.isDesktopMode,
                    mobileZoomOverride = favorite.mobileZoom,
                    desktopZoomOverride = favorite.desktopZoom
                )

                // YouTube e YouTube Music (anche un video condiviso dal telefono): nella scheda che c'è già, così
                // non se ne aprono di nuove a ogni comando
                plan.kind == VoiceCommands.LoadKind.YOUTUBE || plan.kind == VoiceCommands.LoadKind.YOUTUBE_MUSIC ||
                        (plan.kind == VoiceCommands.LoadKind.LINK && VoiceCommands.isYouTubeUrl(plan.url)) ||
                        // Spotify: la ricerca nella scheda di Spotify che c'è già (non una nuova a ogni comando)
                        VoiceCommands.needsSearchFill(plan.url) -> {
                    val index = TabManager.findTabIndexByUrlOrHost(plan.url)
                    if (index == -1) {
                        TabManager.addTab(url = plan.url, title = plan.label, setActive = true)
                    } else {
                        val tab = TabManager.tabs[index]
                        TabManager.switchTab(index)
                        if (tab.url == plan.url) reloadPage() else TabManager.updateTabUrl(tab.id, plan.url)
                    }
                }

                else -> TabManager.addTab(url = plan.url, title = plan.label, setActive = true)
            }
            if (plan.playFirst) VoiceCommandRouter.requestPlayFirstResult(VoiceCommandRouter.Target.MAIN)
            if (VoiceCommands.needsSearchFill(plan.url)) VoiceCommandRouter.requestSearchFill(VoiceCommandRouter.Target.MAIN, plan.label, plan.spotifyPlay)
            if (plan.autoplay) VoiceCommandRouter.requestAutoplay(VoiceCommandRouter.Target.MAIN)
            currentScreen = Screen.Browser
            feedbackMessage = when (plan.kind) {
                VoiceCommands.LoadKind.YOUTUBE -> localizedContext.getString(R.string.voice_command_youtube, plan.label)
                VoiceCommands.LoadKind.YOUTUBE_MUSIC ->
                    localizedContext.getString(R.string.voice_command_youtube_music, plan.label)
                VoiceCommands.LoadKind.SEARCH -> localizedContext.getString(R.string.voice_command_search, plan.label)
                VoiceCommands.LoadKind.SITE ->
                    localizedContext.getString(R.string.voice_command_site, plan.siteName.orEmpty(), plan.label)
                VoiceCommands.LoadKind.PAGE -> localizedContext.getString(R.string.voice_command_open, plan.label)
                // Sul telefono si vede da sé cosa si è aperto
                VoiceCommands.LoadKind.LINK ->
                    if (isAutomotive) localizedContext.getString(R.string.share_to_car_opened, plan.label) else null
            }
        }

        // In auto con Shizuku: la guida dell'app Maps (o Waze, se chiesto) del telefono. Altrimenti le indicazioni di
        // Google Maps nel browser (la Main non può avviare il navigatore di Android Auto)
        is VoiceCommands.Plan.Navigate -> {
            val (destination, askedWaze) = VoiceCommands.splitNavigationApp(plan.destination)
            if (!(isAutomotive && openNavigationApp(context, destination, askedWaze))) {
                TabManager.addTab(
                    url = VoiceCommands.mapsDirectionsUrl(destination),
                    title = destination,
                    setActive = true
                )
            }
            currentScreen = Screen.Browser
            feedbackMessage = localizedContext.getString(R.string.voice_command_navigate, destination)
        }

        // Telefono e messaggi: risponde a voce e, per rispondere a un messaggio, apre la pagina con la bozza
        is VoiceCommands.Plan.Phone -> com.fcaronte.aabrowser.phone.PhoneVoice.run(context, plan.action, plan.who) {
            TabManager.openOrSwitchTo(
                url = LocalPlayer.BASE_URL + "messages",
                title = localizedContext.getString(R.string.phone_messages)
            )
            currentScreen = Screen.Browser
        }

        VoiceCommands.Plan.Back ->
            if (currentScreen == Screen.Browser) goBack()
            else if (TabManager.activeTab != null) currentScreen = Screen.Browser

        // Media, TV e Radio: la scheda di quella pagina; la richiesta la prende la pagina (MediaVoice, BrowserScreen)
        is VoiceCommands.Plan.Media -> {
            MediaVoice.submit(plan, VoiceCommandRouter.Target.MAIN)
            TabManager.openOrSwitchTo(
                url = VoiceCommands.mediaSectionUrl(plan.section),
                title = MediaVoice.title(localizedContext, plan.section)
            )
            currentScreen = Screen.Browser
            MediaVoice.message(localizedContext, plan)?.let { feedbackMessage = it }
        }

        is VoiceCommands.Plan.Volume -> feedbackMessage = com.fcaronte.aabrowser.voice.VoiceExtras.volume(context, plan.up)
        is VoiceCommands.Plan.Saver -> com.fcaronte.aabrowser.saver.SaverTest.start(com.fcaronte.aabrowser.saver.SaverScreen.MAIN)
        is VoiceCommands.Plan.Say -> com.fcaronte.aabrowser.voice.VoiceExtras.say(context, plan.what) { feedbackMessage = it }
        is VoiceCommands.Plan.App -> app?.let { match ->
            openPhoneApp(context, match)
            currentScreen = Screen.Browser
            feedbackMessage = localizedContext.getString(
                if (match.text == null) R.string.voice_app_opened else R.string.voice_app_asked, match.label
            )
        }

        VoiceCommands.Plan.Reload -> if (currentScreen == Screen.Browser) reloadPage()
        VoiceCommands.Plan.Home -> currentScreen = Screen.Dashboard
        is VoiceCommands.Plan.Player -> CarMediaService.sendPlayerCommand(plan.action)
    }
    onInteraction()
}

/** Un'app del telefono in una scheda, sul display virtuale; con una domanda la prova a passare all'app (ricerca o testo condiviso). */
private fun openPhoneApp(context: Context, match: com.fcaronte.aabrowser.voice.VoiceApps.Match) {
    val url = VirtualApps.urlFor(match.packageName)
    val index = TabManager.findTabIndexByUrlOrHost(url)
    val session = if (index == -1) null else VirtualApps.sessionOf(TabManager.tabs[index].id)
    val link = match.text?.let { VirtualApps.askLink(it) }
    if (link != null) {
        if (session == null) VirtualApps.setPendingLink(match.packageName, link) else session.pendingLink = link
    }
    if (index == -1) TabManager.addTab(url = url, title = match.label, setActive = true) else TabManager.switchTab(index)
    if (link != null) session?.bringToFront()
}

/** Apre l'app di navigazione in una scheda, sul display virtuale, con la destinazione. False senza Shizuku o senza l'app. */
private fun openNavigationApp(context: Context, destination: String, askedWaze: Boolean): Boolean {
    if (ShizukuManager.status(context) != ShizukuManager.Status.READY) return false
    val waze = askedWaze && VirtualApps.isAvailable(context, VirtualApps.WAZE_PACKAGE)
    val app = if (waze) VirtualApps.WAZE_PACKAGE else VirtualApps.MAPS_PACKAGE
    if (!VirtualApps.isAvailable(context, app)) return false
    val link = VoiceCommands.navigationAppLink(destination, waze)
    val url = VirtualApps.urlFor(app)
    val index = TabManager.findTabIndexByUrlOrHost(url)
    val session = if (index == -1) null else VirtualApps.sessionOf(TabManager.tabs[index].id)
    if (session == null) VirtualApps.setPendingLink(app, link) else session.pendingLink = link
    if (index == -1) TabManager.addTab(url = url, title = VirtualApps.label(context, app), setActive = true)
    else TabManager.switchTab(index)
    // App già aperta: il suo display c'è, l'indirizzo parte subito (senza display parte quando nasce)
    session?.bringToFront()
    return true
}
