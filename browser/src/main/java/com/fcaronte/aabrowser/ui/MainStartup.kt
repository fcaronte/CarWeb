package com.fcaronte.aabrowser.ui
import android.content.Context
import com.fcaronte.aabrowser.BuildConfig
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.fcaronte.aabrowser.model.FavoritesViewModel
import com.fcaronte.aabrowser.model.TabManager
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.smartphone.VirtualApps
import com.fcaronte.aabrowser.utils.AppLog
import com.fcaronte.aabrowser.settings.AutoOpenFavorite
import com.fcaronte.aabrowser.player.MediaVoice
import com.fcaronte.aabrowser.voice.VoiceCommandRouter
import com.fcaronte.aabrowser.voice.VoiceCommands
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** What the start-up choice of the first screen reads and sets. */
internal class MainStartupHost(
    val favoritesViewModel: FavoritesViewModel,
    private val readCommandOpenedPage: () -> Boolean,
    private val writeScreen: (Screen) -> Unit,
    val inCar: Boolean = false,
) {
    val commandOpenedPage: Boolean get() = readCommandOpenedPage()
    var currentScreen: Screen
        get() = Screen.Splash
        set(value) = writeScreen(value)
}

/**
 * Which screen the Main opens first: the start page (a favorite or a phone app with a star), the tabs already open, or the
 * dashboard; preloading the favorites; and «reopen the last page» (the media that played when the car was disconnected).
 */
internal suspend fun runMainStartup(context: Context, host: MainStartupHost) {
    val favoritesViewModel = host.favoritesViewModel
    // Aspetta che i preferiti siano caricati dal repository
    var attempts = 0
    while (favoritesViewModel.favorites.isEmpty() && attempts < 20) {
        delay(100.milliseconds)
        attempts++
    }

    val autoOpenId = AppSettings.autoOpenFavoriteId.value
    val isPreloadEnabled = AppSettings.preloadFavorites.value
    val preloadLimit = AppSettings.preloadFavoritesCount.value

    // 1. Se il precaricamento è attivo e non ci sono tab, precarichiamo i preferiti
    var preloadedNow = false
    if (TabManager.tabs.isEmpty() && isPreloadEnabled && favoritesViewModel.favorites.isNotEmpty()) {
        preloadedNow = true
        TabManager.preloadFavorites(favoritesViewModel.favorites, preloadLimit)
    }

    // 2. Se è impostato un preferito come pagina iniziale, ci assicuriamo che sia aperto e attivo. Può essere anche
    // un'app del telefono con la stella (indirizzo app://pacchetto): la sua scheda si apre come dalla home
    val autoOpenApp = AutoOpenFavorite.appToOpenAtStart(context, autoOpenId)
    if (autoOpenId != null && !host.commandOpenedPage && (favoritesViewModel.favorites.isNotEmpty() || autoOpenApp != null)) {
        val favorite = favoritesViewModel.favorites.find { it.id == autoOpenId }
        if (autoOpenApp != null) {
            if (VirtualApps.isAvailable(context, autoOpenApp)) {
                TabManager.openOrSwitchTo(
                    url = VirtualApps.urlFor(autoOpenApp),
                    title = VirtualApps.label(context, autoOpenApp)
                )
                host.currentScreen = Screen.Browser
            } else {
                // Disinstallata dopo la scelta: come un preferito che non c'è più
                host.currentScreen = if (TabManager.activeTab != null) Screen.Browser else Screen.Dashboard
            }
        } else if (favorite != null) {
            val targetIndex = TabManager.findTabIndexByUrlOrHost(favorite.url)
            if (targetIndex != -1) {
                if (preloadedNow) TabManager.showStartFavorite(targetIndex, favorite)
                TabManager.switchTab(targetIndex)
            } else {
                // Se non era tra i precaricati, lo aggiungiamo e lo attiviamo
                TabManager.addTab(
                    url = favorite.url,
                    title = favorite.name,
                    faviconUrl = favorite.faviconUrl,
                    desktopModeOverride = favorite.isDesktopMode,
                    mobileZoomOverride = favorite.mobileZoom,
                    desktopZoomOverride = favorite.desktopZoom
                )
                TabManager.switchTab(TabManager.tabs.lastIndex)
            }
            host.currentScreen = Screen.Browser
        } else {
            host.currentScreen = if (TabManager.activeTab != null) Screen.Browser else Screen.Dashboard
        }
    } else if (TabManager.tabs.isNotEmpty()) {
        host.currentScreen = if (TabManager.activeTab != null) Screen.Browser else Screen.Dashboard
    } else {
        host.currentScreen = Screen.Dashboard
    }

    // 3. Schermo diviso all'avvio sull'auto: l'app scelta (per esempio il navigatore) si apre accanto al browser
    if (host.inCar && !host.commandOpenedPage) {
        com.fcaronte.aabrowser.settings.AutoOpenFavorite.splitAppToStart(context)?.let { pkg ->
            android.util.Log.i("SplitStart", "Main: opening the chosen app in split view")
            AppSettings.setVirtualSplitEnabled(context, true)
            TabManager.openOrSwitchTo(url = VirtualApps.urlFor(pkg), title = VirtualApps.label(context, pkg))
            host.currentScreen = Screen.Browser
        }
    }

    // 4. Android Auto a schermo intero: solo in auto (MainScreen, con la modalità diretta). Sul telefono non si apre da sola per questa
    // opzione (utente, 12/12/2026): l'avvio automatico di una scheda è un'altra impostazione.

    runMainResume(context, host)
}

/**
 * La ripresa automatica della Main: l'app del telefono che suonava sull'auto, o la pagina che suonava (YouTube dal punto, Spotify,
 * CarWeb Media, un altro sito). Parte all'avvio e, con la Main del telefono già aperta, quando [MainResume] la richiede (la Main
 * rimandata dietro alla riconnessione con Android Auto).
 */
internal fun runMainResume(context: Context, host: MainStartupHost) {
    // Con la Wide che suona la Main apre la pagina ma non le toglie l'audio: niente play, lo decide l'utente
    val wideKeepsAudio = com.fcaronte.aabrowser.mediaservice.MediaSessionManager.wideIsPlaying()

    // Questa Main non si vede: la finestra nascosta della ripresa, o quella del telefono mandata dietro
    val background = if (host.inCar) {
        com.fcaronte.aabrowser.mediaservice.ResumeHost.isRunning && !com.fcaronte.aabrowser.mediaservice.ResumeHost.handOverPending
    } else true

    // Sul telefono, con la Main in auto che suona, non c'è niente da riprendere: toglierebbe l'audio all'auto
    if (!host.inCar && com.fcaronte.aabrowser.mediaservice.MediaSessionManager.carPageIsPlaying()) return
    // La ripresa è per quando si torna in auto: aprendo a mano l'app sul telefono, lontano dall'auto, non riparte niente (e la
    // ripresa resta per l'auto). La schermata che la ripresa apre da sola, per poi mandarla dietro, non è questo caso
    if (!host.inCar && !MainResume.phoneForResumeOnly.value && !com.fcaronte.aabrowser.voice.ResumeGate.carConnected) {
        com.fcaronte.aabrowser.utils.DiagnosticLog.i(
            "ResumePoint",
            "start on the phone, not in the car: nothing is resumed (saved=${AppSettings.mainResumeUrl.value.isNotEmpty() || AppSettings.wideResumeUrl.value.isNotEmpty()})"
        )
        return
    }

    // 2b. L'app del telefono che suonava sullo schermo dell'auto (con Shizuku): si riapre e si prova a premere play
    if (host.inCar && !host.commandOpenedPage && !wideKeepsAudio && com.fcaronte.aabrowser.voice.ResumeGate.mayResume(true)) {
        com.fcaronte.aabrowser.smartphone.VirtualAppResume.toOpenAtStart(context)?.takeIf { com.fcaronte.aabrowser.voice.ResumeGate.claim() }?.let { pkg ->
            com.fcaronte.aabrowser.smartphone.VirtualAppResume.pendingPlay = pkg
            TabManager.openOrSwitchTo(
                url = com.fcaronte.aabrowser.smartphone.VirtualApps.urlFor(pkg),
                title = com.fcaronte.aabrowser.smartphone.VirtualApps.label(context, pkg)
            )
            host.currentScreen = Screen.Browser
            return
        }
    }

    // 3. "Riapri ultima pagina": il video di YouTube che suonava quando l'auto si è staccata riparte dal punto in cui era
    // (la Main ricorda la sua pagina; se suonava la Wide, la pagina della Wide: la Main del telefono, rimandata dietro alla
    // riconnessione, la riprende in sottofondo e in auto resta il player di Android Auto)
    val resumeUrl = AppSettings.mainResumeUrl.value.ifEmpty { AppSettings.wideResumeUrl.value }
    com.fcaronte.aabrowser.utils.DiagnosticLog.i("ResumePoint", "start: option=${AppSettings.autoplayMedia.value}, saved=${resumeUrl.isNotEmpty()}, commandOpened=${host.commandOpenedPage}")
    if (AppSettings.autoplayMedia.value && resumeUrl.isNotEmpty() && !host.commandOpenedPage &&
        VoiceCommandRouter.isResumableSite(resumeUrl) &&
        // Una sola schermata per collegamento, e sul telefono mai mentre l'auto ha la sessione diretta
        // Con la Wide che suona non è una ripresa: si apre il suo specchio anche se la ripresa l'ha già fatta lei
        com.fcaronte.aabrowser.voice.ResumeGate.mayResume(host.inCar) &&
        (wideKeepsAudio || com.fcaronte.aabrowser.voice.ResumeGate.claim())
    ) {
        // La Wide sta già suonando: una Main che non si vede non ha niente da fare
        if (wideKeepsAudio && background) return
        // Il punto è della Wide e lo riprende una schermata che non si vede: se la Wide si apre, lo riprende lei
        if (!wideKeepsAudio && background && AppSettings.mainResumeUrl.value.isEmpty()) {
            com.fcaronte.aabrowser.mediaservice.MediaSessionManager.resumingForWide(resumeUrl)
        }
        if (wideKeepsAudio) {
            android.util.Log.i("ResumePoint", "the Wide is playing: the page opens without starting")
        } else {
            val mediaSection = VoiceCommands.mediaSectionOf(resumeUrl)
            if (mediaSection != null) {
                // Radio, TV, Podcast, Media: la pagina chiede all'app "riprendi" (come "metti la radio") e riparte da sola
                MediaVoice.submit(VoiceCommands.Plan.Media(mediaSection, play = true), VoiceCommandRouter.Target.MAIN)
            } else if (VoiceCommands.isYouTubeUrl(resumeUrl)) {
                VoiceCommandRouter.requestAutoplay(VoiceCommandRouter.Target.MAIN)
            }
            VoiceCommandRouter.requestResume(VoiceCommandRouter.Target.MAIN, resumeUrl)
        }
        // Le schede restano in memoria finché il processo vive: quella già aperta sullo stesso sito si sostituisce.
        // Non è l'utente che la chiude: il punto di ripresa resta
        val old = TabManager.findTabIndexByUrlOrHost(resumeUrl)
        // Passaggio al volo dalla finestra nascosta: la scheda resta (la sua pagina suona ancora lì), la pagina vera la carica da sé;
        // la nascosta si chiude quando questa suona. YouTube riparte dal punto in cui è la nascosta, non da quello di allora
        if (old != -1 && com.fcaronte.aabrowser.mediaservice.ResumeHost.handOverPending) {
            TabManager.switchTab(old)
            host.currentScreen = Screen.Browser
            return
        }
        val resumeTitle = android.net.Uri.parse(resumeUrl).host ?: ""
        if (old != -1) {
            // Sostituisce la pagina della scheda che c'è già invece di chiuderla e riaprirne una (replaceTabContent):
            // chiudere la scheda appena aperta dal passo 2 (per esempio la pagina iniziale, se è dello stesso sito di
            // resumeUrl) PRIMA che disegni il primo fotogramma bloccava la ripresa nella finestra nascosta di ResumeHost
            detachResumePoint(TabManager.tabs[old].id)
            TabManager.replaceTabContent(TabManager.tabs[old].id, resumeUrl, resumeTitle)
            TabManager.switchTab(old)
        } else {
            TabManager.addTab(url = resumeUrl, title = resumeTitle)
        }
        if (wideKeepsAudio) WideMirror.link(TabManager.activeTab?.id, resumeUrl)
        host.currentScreen = Screen.Browser
    }
}
