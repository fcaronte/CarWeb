package com.fcaronte.aabrowser.settings

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit
import androidx.core.os.LocaleListCompat
import com.fcaronte.aabrowser.CarService
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.model.FavoritesRepository
import com.fcaronte.aabrowser.phone.NavCard
import com.fcaronte.aabrowser.smartphone.VirtualSplit
import com.fcaronte.aabrowser.utils.AppLog
import com.fcaronte.aabrowser.input.BtInput
import com.fcaronte.aabrowser.utils.CarShareTarget
import com.fcaronte.aabrowser.input.DrivingState
import com.fcaronte.aabrowser.web.SponsorBlock

enum class ThemeMode {
    LIGHT, DARK, AMOLED
}

enum class FABLocation {
    BOTTOM_RIGHT, BOTTOM_LEFT, TOP_RIGHT, TOP_LEFT
}

enum class FABBehavior {
    OPEN_MENU, JUMP_TO_URL
}

enum class TabBarMode {
    OFF, ALWAYS_ON
}

enum class SearchEngine(val baseUrlRes: Int, val homeUrlRes: Int) {
    GOOGLE(R.string.google_base_url, R.string.google_home_url),
    DUCKDUCKGO(R.string.duckduckgo_base_url, R.string.duckduckgo_home_url),
    BING(R.string.bing_base_url, R.string.bing_home_url),
    YAHOO(R.string.yahoo_base_url, R.string.yahoo_home_url)
}

object AppSettings {
    private const val PREFS_NAME = "aa_browser_settings"
    /** Auto della modalità diretta (indirizzi Bluetooth): solo di questo telefono, fuori da ogni backup. */
    private const val CARS_PREFS = "direct_cars"

    // Se false segue il sistema, se true forza la modalità manuale (ThemeMode)
    private val _forceTheme = mutableStateOf(false)
    val forceTheme: State<Boolean> = _forceTheme

    private val _themeMode = mutableStateOf(ThemeMode.AMOLED)
    val themeMode: State<ThemeMode> = _themeMode

    private val _dynamicColor = mutableStateOf(true)
    val dynamicColor: State<Boolean> = _dynamicColor

    private val _darkPages = mutableStateOf(false)
    val darkPages: State<Boolean> = _darkPages

    // Autoplay media all'avvio
    private val _autoplayMedia = mutableStateOf(false)
    val autoplayMedia: State<Boolean> = _autoplayMedia
    // Schermo intero automatico dei video: off, web, media (player.local), both
    // Motore dei canali TV: "auto" (WebView, poi ExoPlayer se il canale non parte), "webview" o "exoplayer"
    private val _iptvEngine = mutableStateOf("auto")
    val iptvEngine: State<String> = _iptvEngine
    // Ritardo dell'audio in ExoPlayer (ms): sistema l'audio che arriva prima dell'immagine
    private val _youtubeExoplayer = mutableStateOf(false)
    val youtubeExoplayer: State<Boolean> = _youtubeExoplayer
    private val _iptvAvSyncMs = mutableIntStateOf(0)
    val iptvAvSyncMs: State<Int> = _iptvAvSyncMs
    private val _autoFullscreenEnabled = mutableStateOf(false)
    val autoFullscreenEnabled: State<Boolean> = _autoFullscreenEnabled
    // Dove vale lo schermo intero automatico: "all", "wide" o "main"
    private val _autoFullscreenScope = mutableStateOf("all")
    val autoFullscreenScope: State<String> = _autoFullscreenScope

    private val _audioBoostDb = mutableFloatStateOf(0f)
    val audioBoostDb: State<Float> = _audioBoostDb

    private val _forceMaxYouTubeQuality = mutableStateOf(false)
    val forceMaxYouTubeQuality: State<Boolean> = _forceMaxYouTubeQuality

    // SponsorBlock su YouTube (acceso) e quanto saltare (SponsorBlock.LEVEL_…)
    private val _sponsorBlock = mutableStateOf(true)
    val sponsorBlock: State<Boolean> = _sponsorBlock
    private val _sponsorBlockLevel = mutableStateOf(SponsorBlock.LEVEL_DEFAULT)
    val sponsorBlockLevel: State<String> = _sponsorBlockLevel

    // Qualità massima di YouTube con forceMaxYouTubeQuality attiva: livello del player (hd1080, hd1440, ...)
    const val DEFAULT_YOUTUBE_QUALITY = "hd1440"
    val IPTV_ENGINES = setOf("auto", "webview", "exoplayer")
    const val MAX_AV_SYNC_MS = 1000
    val AUTO_FULLSCREEN_SCOPES = setOf("all", "wide", "main")
    private val _youtubeQuality = mutableStateOf(DEFAULT_YOUTUBE_QUALITY)
    val youtubeQuality: State<String> = _youtubeQuality

    // Livelli offerti nelle impostazioni, con l'etichetta mostrata (uguale in tutte le lingue)
    val youtubeQualityOptions = listOf(
        "large" to "480p",
        "hd720" to "720p",
        "hd1080" to "1080p",
        "hd1440" to "1440p",
        "hd2160" to "2160p (4K)"
    )

    // Precaricamento schede preferiti all'avvio
    private val _preloadFavorites = mutableStateOf(false)
    val preloadFavorites: State<Boolean> = _preloadFavorites

    private val _preloadFavoritesCount = mutableIntStateOf(4)
    val preloadFavoritesCount: State<Int> = _preloadFavoritesCount

    /** Video di YouTube che suonava nella Main quando l'auto si è staccata (vuoto = niente da riprendere). */
    private val _mainResumeUrl = mutableStateOf("")
    val mainResumeUrl: State<String> = _mainResumeUrl

    private val _wideReopenLastPage = mutableStateOf(false)
    val wideReopenLastPage: State<Boolean> = _wideReopenLastPage

    private val _wideDockMode = mutableStateOf(true)
    val wideDockMode: State<Boolean> = _wideDockMode
    private val _wideDockVisible = mutableStateOf(true)
    val wideDockVisible: State<Boolean> = _wideDockVisible
    private val _wideHideFabWhenSidebar = mutableStateOf(false)
    val wideHideFabWhenSidebar: State<Boolean> = _wideHideFabWhenSidebar

    // Dimensione del menu fisso della Wide, in percentuale: con schermi piccoli occupa troppo spazio
    val wideSidebarSizes = listOf(60, 70, 80, 90, 100, 115, 130)
    private val _wideSidebarSize = mutableStateOf(100)
    val wideSidebarSize: State<Int> = _wideSidebarSize

    // Colore della sidebar della Wide: di serie segue il tema chiaro o scuro di Android Auto; forzato, chiaro o scuro a scelta
    private val _wideSidebarForceColor = mutableStateOf(false)
    val wideSidebarForceColor: State<Boolean> = _wideSidebarForceColor
    private val _wideSidebarDark = mutableStateOf(true)
    val wideSidebarDark: State<Boolean> = _wideSidebarDark

    // I tasti della sidebar (Wide, e Main se la vuole): quali e in che ordine; Home c'è sempre (SidebarAction)
    private val _sidebarActions = mutableStateOf(SidebarAction.DEFAULT)
    val sidebarActions: State<List<SidebarAction>> = _sidebarActions

    // Il dock anche nella Main: il tasto rotondo lo apre e lo chiude, al posto del menu a ventaglio (spento di serie)
    private val _mainDock = mutableStateOf(false)
    val mainDock: State<Boolean> = _mainDock

    // Dove l'utente ha lasciato il tasto di navigazione: «larghezza|altezza|angolo|x|y» (vale solo con la stessa misura dello schermo)
    private val _fabPosition = mutableStateOf("")
    val fabPosition: State<String> = _fabPosition
    private val _fabLocation = mutableStateOf(FABLocation.BOTTOM_RIGHT)
    val fabLocation: State<FABLocation> = _fabLocation

    // Stato FAB Wide: posizione, modalità spostamento e offset
    private val _wideFabPosition = mutableStateOf("")
    val wideFabPosition: State<String> = _wideFabPosition
    private val _wideFabMoveMode = mutableStateOf(false)
    val wideFabMoveMode: State<Boolean> = _wideFabMoveMode
    private val _wideFabOffsetX = mutableFloatStateOf(0f)
    val wideFabOffsetX: State<Float> = _wideFabOffsetX
    private val _wideFabOffsetY = mutableFloatStateOf(0f)
    val wideFabOffsetY: State<Float> = _wideFabOffsetY
    // Timestamp d'ingresso, solo in memoria, per non interpretare il tap d'attivazione come OK del D-pad.
    private val _wideFabMoveModeEnteredAt = mutableFloatStateOf(0f)
    val wideFabMoveModeEnteredAt: State<Float> = _wideFabMoveModeEnteredAt

    private val _displayScale = mutableFloatStateOf(1.0f)
    val displayScale: State<Float> = _displayScale

    private val _desktopScale = mutableFloatStateOf(1.0f)
    val desktopScale: State<Float> = _desktopScale

    private val _lastUrl = mutableStateOf("")
    val lastUrl: State<String> = _lastUrl

    private val _wideLastWasHome = mutableStateOf(false)
    val wideLastWasHome: State<Boolean> = _wideLastWasHome
    private val _resumeApp = mutableStateOf("")
    val resumeApp: State<String> = _resumeApp
    private val _wideResumeUrl = mutableStateOf("")
    val wideResumeUrl: State<String> = _wideResumeUrl
    private val _wideLastUrl = mutableStateOf("")
    val wideLastUrl: State<String> = _wideLastUrl

    private val _dashboardThreeColumns = mutableStateOf(false)
    val dashboardThreeColumns: State<Boolean> = _dashboardThreeColumns

    private val _tvGuide = mutableStateOf(true)
    val tvGuide: State<Boolean> = _tvGuide

    private val _openDashboardOnNewTab = mutableStateOf(false)
    val openDashboardOnNewTab: State<Boolean> = _openDashboardOnNewTab

    private val _forceEnglish = mutableStateOf(false)
    val forceEnglish: State<Boolean> = _forceEnglish

    // Se false usa Google di default, se true usa il provider personalizzato scelto in searchEngine
    private val _customSearchEngine = mutableStateOf(false)
    val customSearchEngine: State<Boolean> = _customSearchEngine

    private val _searchEngine = mutableStateOf(SearchEngine.GOOGLE)
    val searchEngine: State<SearchEngine> = _searchEngine

    val effectiveSearchEngine: SearchEngine
        get() = if (_customSearchEngine.value) _searchEngine.value else SearchEngine.GOOGLE

    private val _uiScale = mutableFloatStateOf(1.0f)
    val uiScale: State<Float> = _uiScale

    private val _splitStartApp = mutableStateOf("")
    val splitStartApp: State<String> = _splitStartApp
    // "direct" = solo in modalità diretta, "both" = anche con Android Auto classico (richiesta dell'utente, 29/11/2026:
    // la funzione nasce pensata per la modalità diretta, ma si può volere anche con Android Auto)
    /** La barra della musica nella home: «direct» (solo in modalità diretta), «device» (anche sullo schermo di smartphone e stereo Android) o «off». */
    private val _nowPlayingBar = mutableStateOf("direct")
    val nowPlayingBar: State<String> = _nowPlayingBar
    private val _splitStartScope = mutableStateOf("direct")
    val splitStartScope: State<String> = _splitStartScope
    private val _autoOpenFavoriteId = mutableStateOf<String?>(null)
    val autoOpenFavoriteId: State<String?> = _autoOpenFavoriteId
    /** La pagina iniziale della Wide: una scelta sua, indipendente da quella della Main. */
    private val _wideAutoOpenFavoriteId = mutableStateOf<String?>(null)
    val wideAutoOpenFavoriteId: State<String?> = _wideAutoOpenFavoriteId

    private val _persistentNavigation = mutableStateOf(false)
    val persistentNavigation: State<Boolean> = _persistentNavigation

    private val _tabBarMode = mutableStateOf(TabBarMode.OFF)
    val tabBarMode: State<TabBarMode> = _tabBarMode

    // I tasti a destra della barra delle schede: quali, in che ordine e quanti se ne vedono insieme (gli altri si scorrono)
    private val _tabBarActions = mutableStateOf(TabBarAction.DEFAULT)
    val tabBarActions: State<List<TabBarAction>> = _tabBarActions
    private val _tabBarVisibleCount = mutableIntStateOf(TabBarAction.MAX_VISIBLE)
    val tabBarVisibleCount: State<Int> = _tabBarVisibleCount

    // App del telefono sullo schermo virtuale (Altre App): schermata di attesa sul telefono
    // Modalità diretta (CarWeb al posto di Android Auto sul telefono, sperimentale): spenta di serie
    private val _directMode = mutableStateOf(false)
    val directMode: State<Boolean> = _directMode
    // Pagina Telefono e messaggi: con questa acceso sullo schermo dell'auto non compare il testo dei messaggi, solo chi scrive
    private val _phoneVoiceConfirm = mutableStateOf(true)
    val phoneVoiceConfirm: State<Boolean> = _phoneVoiceConfirm
    private val _phoneAutoRead = mutableStateOf(false)
    val phoneAutoRead: State<Boolean> = _phoneAutoRead
    private val _phoneHideText = mutableStateOf(false)
    val phoneHideText: State<Boolean> = _phoneHideText
    // Avvisi sullo schermo con Android Auto (CarAlerts): spenti di serie
    private val _phoneAlerts = mutableStateOf(false)
    val phoneAlerts: State<Boolean> = _phoneAlerts
    private val _phoneAlertsCalls = mutableStateOf(true)
    val phoneAlertsCalls: State<Boolean> = _phoneAlertsCalls
    private val _phoneAlertsSkipNative = mutableStateOf(false)
    val phoneAlertsSkipNative: State<Boolean> = _phoneAlertsSkipNative
    // Come avvisare: la notifica di Android Auto (CarMessageNotification) invece del riquadro di CarWeb
    private val _phoneAlertsAsNotification = mutableStateOf(true)
    val phoneAlertsAsNotification: State<Boolean> = _phoneAlertsAsNotification
    private val _phoneAlertsSound = mutableStateOf(true)
    val phoneAlertsSound: State<Boolean> = _phoneAlertsSound
    private val _directWirelessDevice = mutableStateOf("")
    val directWirelessDevice: State<String> = _directWirelessDevice
    private val _directWirelessLearn = mutableStateOf(true)
    val directWirelessLearn: State<Boolean> = _directWirelessLearn
    private val _directKnownCars = mutableStateOf("")
    val directKnownCars: State<String> = _directKnownCars
    private val _directIgnoredCars = mutableStateOf("")
    val directIgnoredCars: State<String> = _directIgnoredCars
    private val _directHandshake = mutableStateOf("auto")
    val directHandshake: State<String> = _directHandshake
    private val _directWirelessReleaseBt = mutableStateOf(false)
    val directWirelessReleaseBt: State<Boolean> = _directWirelessReleaseBt
    private val _directWirelessReleaseBtCar = mutableStateOf("")
    val directWirelessReleaseBtCar: State<String> = _directWirelessReleaseBtCar
    private val _directCertAuto = mutableStateOf(false)
    val directCertAuto: State<Boolean> = _directCertAuto
    private val _directKeepAwake = mutableStateOf(false)
    val directKeepAwake: State<Boolean> = _directKeepAwake

    private val _directAndroidAutoTemporary = mutableStateOf(false)
    val directAndroidAutoTemporary: State<Boolean> = _directAndroidAutoTemporary
    private val _directCarMic = mutableStateOf(true)
    val directCarMic: State<Boolean> = _directCarMic
    // Cercare da soli le versioni nuove su GitHub (spento: chi si trova bene con la sua non vede più avvisi)
    private val _checkUpdates = mutableStateOf(true)
    val checkUpdates: State<Boolean> = _checkUpdates

    private val _homeClock = mutableStateOf(false)
    val homeClock: State<Boolean> = _homeClock
    // La scheda con la prossima svolta: "auto" (vicino alla svolta in modalità diretta, spenta con Android Auto), "off", "near", "always"
    private val _navCard = mutableStateOf("near")
    val navCard: State<String> = _navCard
    // Dove: "default" (Wide e modalità diretta), "everywhere" (anche la Main con Android Auto), "wide" (solo la Wide)
    private val _navCardWhere = mutableStateOf("default")
    val navCardWhere: State<String> = _navCardWhere
    private val _navCardPosition = mutableStateOf(NavCard.Position.TOP_CENTER.value)
    val navCardPosition: State<String> = _navCardPosition
    private val _directClock = mutableStateOf("top_end")
    val directClock: State<String> = _directClock

    // Risoluzione del video verso l'autoradio: "auto" (quella che preferisce l'autoradio), "highest", "lowest" o "1280x720"
    private val _directCodec = mutableStateOf("h264")
    val directCodec: State<String> = _directCodec
    private val _phoneInAndroidAuto = mutableStateOf(false)
    val phoneInAndroidAuto: State<Boolean> = _phoneInAndroidAuto

    /** Telefono e Messaggi si mostrano con la modalità diretta o, scelta dell'utente, anche con Android Auto (senza popup). */
    fun phoneAvailable(): Boolean = _directMode.value || _phoneInAndroidAuto.value

    private val _directFpsLimit = mutableStateOf("auto")
    val directFpsLimit: State<String> = _directFpsLimit
    private val _directResolution = mutableStateOf("auto")
    val directResolution: State<String> = _directResolution

    // Densità (DPI) del display della modalità diretta, in % di quella che dà l'autoradio: più alta = tutto più grande. Solo diretta
    // Android Auto dentro CarWeb (HeadUnitSession): lo schermo che gli dichiariamo
    private val _headUnitDpi = mutableIntStateOf(com.fcaronte.aabrowser.direct.HeadUnitScreen.DEFAULT_DPI)
    val headUnitDpi: State<Int> = _headUnitDpi
    private val _headUnitResolution = mutableStateOf(com.fcaronte.aabrowser.direct.HeadUnitScreen.DEFAULT_RESOLUTION)
    val headUnitResolution: State<String> = _headUnitResolution
    private val _headUnitEnabled = mutableStateOf(false)
    val headUnitEnabled: State<Boolean> = _headUnitEnabled

    private val _headUnitAutostart = mutableStateOf(false)
    val headUnitAutostart: State<Boolean> = _headUnitAutostart

    private val _headUnitAudio = mutableStateOf("alarm")
    val headUnitAudio: State<String> = _headUnitAudio
    private val _directDpiPercent = mutableIntStateOf(100)
    val directDpiPercent: State<Int> = _directDpiPercent
    // Volume del telefono mentre l'audio va all'auto senza Shizuku (la condivisione dello schermo non lo zittisce da sola):
    // scende a questa percentuale del volume di prima e torna quando ci si disconnette. 100 = non tocca niente
    private val _directPhoneVolumePercent = mutableIntStateOf(0)
    val directPhoneVolumePercent: State<Int> = _directPhoneVolumePercent
    private val _directAvOffsetMs = mutableIntStateOf(0)
    val directAvOffsetMs: State<Int> = _directAvOffsetMs
    private val _directTestPage = mutableStateOf(false)
    val directTestPage: State<Boolean> = _directTestPage
    private val _directDevLoopback = mutableStateOf(false)
    val directDevLoopback: State<Boolean> = _directDevLoopback
    private val _directDevServer = mutableStateOf(false)
    val directDevServer: State<Boolean> = _directDevServer
    private val _virtualSystemApps = mutableStateOf(false)

    /** Mostra anche le app di sistema nella pagina Altre App (di serie no: restano quelle installate dall'utente e i preferiti). */
    val virtualSystemApps: State<Boolean> = _virtualSystemApps
    private val _virtualStandby = mutableStateOf(true)
    val virtualStandby: State<Boolean> = _virtualStandby

    // Schermata di attesa tutta nera e alla luminosità minima, senza scritte: il telefono sembra spento
    private val _virtualStandbyDark = mutableStateOf(false)
    val virtualStandbyDark: State<Boolean> = _virtualStandbyDark

    // Altre App (Shizuku) acceso: spento sparisce la pagina, le sue app dai preferiti e i controlli di Shizuku
    private val _virtualAppsEnabled = mutableStateOf(true)
    val virtualAppsEnabled: State<Boolean> = _virtualAppsEnabled

    // La dimensione delle app sullo schermo virtuale in percentuale (la densità del display: più alta = app più grandi)
    private val _virtualAppScaleSplit = mutableIntStateOf(100)
    val virtualAppScaleSplit: State<Int> = _virtualAppScaleSplit
    // Margine in basso della Main sullo schermo dell'auto (dp): alcune auto (Renault verticali) disegnano la propria barra sopra la
    // superficie senza dichiararla (22/12/2026)
    private val _carBottomMargin = mutableIntStateOf(85)
    private val _carBottomMarginOn = mutableStateOf(false)
    val carBottomMarginOn: State<Boolean> = _carBottomMarginOn
    /** Il margine che vale adesso: 0 con l'interruttore spento (il valore scelto resta salvato). */
    val carBottomMarginEffective: Int get() = if (_carBottomMarginOn.value) _carBottomMargin.intValue else 0
    val carBottomMargin: State<Int> = _carBottomMargin
    private val _virtualAppScale = mutableIntStateOf(100)
    val virtualAppScale: State<Int> = _virtualAppScale

    // Schermo diviso: il browser e l'app del telefono uno accanto all'altra (VirtualSplit). Il primo tasto della barra dell'app lo
    // accende e lo spegne; la larghezza dell'app (20-50%, di serie 30) e il lato si scelgono qui, mai trascinando
    private val _virtualAppAudioFocus = mutableStateOf(true)
    val virtualAppAudioFocus: State<Boolean> = _virtualAppAudioFocus
    private val _virtualSplitEnabled = mutableStateOf(false)
    val virtualSplitEnabled: State<Boolean> = _virtualSplitEnabled
    private val _virtualSplitFraction = mutableIntStateOf(VirtualSplit.DEFAULT_PERCENT)
    val virtualSplitFraction: State<Int> = _virtualSplitFraction
    private val _virtualSplitFractionStacked = mutableIntStateOf(VirtualSplit.STACKED_DEFAULT_PERCENT)
    val virtualSplitFractionStacked: State<Int> = _virtualSplitFractionStacked
    private val _virtualSplitSide = mutableStateOf(VirtualSplit.Side.RIGHT)
    val virtualSplitSide: State<VirtualSplit.Side> = _virtualSplitSide

    // Mouse e tastiera Bluetooth del telefono che comandano gli schermi dell'auto: la velocità del puntatore, in percentuale
    private val _btPointerSpeed = mutableIntStateOf(BtInput.DEFAULT_SPEED)
    val btPointerSpeed: State<Int> = _btPointerSpeed

    private val _weatherWidgetEnabled = mutableStateOf(false)
    val weatherWidgetEnabled: State<Boolean> = _weatherWidgetEnabled

    private val _mediaPlayerEnabled = mutableStateOf(true)
    val mediaPlayerEnabled: State<Boolean> = _mediaPlayerEnabled

    // Tocco sulla scheda del player di Android Auto: apre la Main invece della Wide (WideSession)
    private val _playerCardOpensMain = mutableStateOf(false)
    val playerCardOpensMain: State<Boolean> = _playerCardOpensMain

    // Video singolo di YouTube sul player di Android Auto: false = -10/+10 s, true = video precedente/successivo
    private val _youtubeVideoSkip = mutableStateOf(false)
    val youtubeVideoSkip: State<Boolean> = _youtubeVideoSkip

    // "Condividi su CarWeb": la voce nel menu Condividi del telefono (CarShareTarget), di serie solo con l'auto collegata
    private val _shareToCarWeb = mutableStateOf(true)
    val shareToCarWeb: State<Boolean> = _shareToCarWeb
    private val _shareAlways = mutableStateOf(false)
    val shareAlways: State<Boolean> = _shareAlways

    private val _multiWindow = mutableStateOf(false)
    val multiWindow: State<Boolean> = _multiWindow

    private val _onboardingCompleted = mutableStateOf(false)
    val onboardingCompleted: State<Boolean> = _onboardingCompleted

    // Microfono, posizione e file del telefono a ogni sito senza chiedere (come prima della 2.5); spento: ogni sito
    // chiede e la scelta resta per quel sito (SitePermissions)
    private val _autoSitePermissions = mutableStateOf(false)
    val autoSitePermissions: State<Boolean> = _autoSitePermissions

    // Sullo schermo dell'auto in movimento l'app va solo con questa accesa (se l'auto si muove lo dice Android Auto,
    // DrivingState): pensata per chi viaggia accanto a chi guida
    private val _passengerMode = mutableStateOf(false)
    val passengerMode: State<Boolean> = _passengerMode

    // Tastiera QWERTY dell'app al posto di quella di Android Auto, che in movimento si blocca
    private val _passengerKeyboard = mutableStateOf(false)
    val passengerKeyboard: State<Boolean> = _passengerKeyboard

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _forceTheme.value = prefs.getBoolean("force_theme", false)
        _themeMode.value = ThemeMode.valueOf(
            prefs.getString("theme_mode", ThemeMode.AMOLED.name) ?: ThemeMode.AMOLED.name
        )
        _dynamicColor.value = prefs.getBoolean("dynamic_color", true)
        _darkPages.value = prefs.getBoolean("dark_pages", false)
        _autoplayMedia.value = prefs.getBoolean("autoplay_media", false)
        // Prima era una scelta unica (off, web, media, both): chi l'aveva acceso lo ritrova acceso su tutto
        _iptvEngine.value = prefs.getString("iptv_engine", "auto")?.takeIf { it in IPTV_ENGINES } ?: "auto"
        _youtubeExoplayer.value = prefs.getBoolean("youtube_exoplayer", false)
        _iptvAvSyncMs.intValue = prefs.getInt("iptv_av_sync_ms", 0).coerceIn(-MAX_AV_SYNC_MS, MAX_AV_SYNC_MS)
        _autoFullscreenEnabled.value = prefs.getBoolean(
            "auto_fullscreen_enabled", (prefs.getString("auto_fullscreen_video", "off") ?: "off") != "off"
        )
        _autoFullscreenScope.value = prefs.getString("auto_fullscreen_scope", "all")
            ?.takeIf { it in AUTO_FULLSCREEN_SCOPES } ?: "all"
        _audioBoostDb.floatValue = prefs.getFloat("audio_boost_db", 0f).coerceIn(0f, 15f)
        _forceMaxYouTubeQuality.value = prefs.getBoolean("force_max_youtube_quality", false)
        _sponsorBlock.value = prefs.getBoolean("sponsorblock", true)
        _sponsorBlockLevel.value = prefs.getString("sponsorblock_level", null)
            ?.takeIf { it in SponsorBlock.LEVELS } ?: SponsorBlock.LEVEL_DEFAULT
        _youtubeQuality.value = prefs.getString("youtube_quality", DEFAULT_YOUTUBE_QUALITY)
            ?.takeIf { level -> youtubeQualityOptions.any { it.first == level } }
            ?: DEFAULT_YOUTUBE_QUALITY
        _preloadFavorites.value = prefs.getBoolean("preload_favorites", false)
        _preloadFavoritesCount.intValue = prefs.getInt("preload_favorites_count", 4)
        _wideReopenLastPage.value = prefs.getBoolean("reopen_last_page", false)
        _wideDockMode.value = prefs.getBoolean("wide_dock_mode", true)
        _wideDockVisible.value = prefs.getBoolean("wide_dock_visible", true)
        _wideHideFabWhenSidebar.value = prefs.getBoolean("wide_hide_fab_when_sidebar", false)
        _wideSidebarSize.value = prefs.getInt("wide_sidebar_size", 100).takeIf { it in wideSidebarSizes } ?: 100
        _wideSidebarForceColor.value = prefs.getBoolean("wide_sidebar_force_color", false)
        _wideSidebarDark.value = prefs.getBoolean("wide_sidebar_dark", true)
        _sidebarActions.value = SidebarAction.parse(prefs.getString("sidebar_actions", null))
        // Il tasto «Pagine affiancate» è nuovo: chi aveva già scelto i suoi tasti lo ritrova una volta in fondo (poi lo toglie se non lo vuole)
        if (prefs.getString("sidebar_actions", null) != null && !prefs.getBoolean("sidebar_pair_added", false)) {
            _sidebarActions.value = SidebarAction.with(_sidebarActions.value, SidebarAction.PAIR)
            saveString(context, "sidebar_actions", SidebarAction.serialize(_sidebarActions.value))
            saveBoolean(context, "sidebar_pair_added", true)
        }
        // Lo stesso per «Inverti le pagine», dopo «Affianca»: si aggiunge una volta a chi aveva già scelto i suoi tasti
        if (prefs.getString("sidebar_actions", null) != null && !prefs.getBoolean("sidebar_swap_added", false)) {
            val actions = _sidebarActions.value
            if (SidebarAction.SWAP !in actions) {
                val at = actions.indexOf(SidebarAction.PAIR).takeIf { it >= 0 }?.plus(1) ?: actions.size
                _sidebarActions.value = actions.toMutableList().apply { add(at, SidebarAction.SWAP) }
                saveString(context, "sidebar_actions", SidebarAction.serialize(_sidebarActions.value))
            }
            saveBoolean(context, "sidebar_swap_added", true)
        }
        _mainDock.value = prefs.getBoolean("main_dock", false)
        _fabLocation.value = FABLocation.valueOf(
            prefs.getString("fab_location", FABLocation.BOTTOM_RIGHT.name)
                ?: FABLocation.BOTTOM_RIGHT.name
        )
        _wideFabPosition.value = prefs.getString("wide_fab_position", "") ?: ""
        // Move mode e tap singolo/doppio sono temporanei. Non lasciare il D-pad aperto dopo un riavvio.
        _wideFabMoveMode.value = false
        _wideFabOffsetX.value = prefs.getFloat("wide_fab_offset_x", 0f)
        _wideFabOffsetY.value = prefs.getFloat("wide_fab_offset_y", 0f)
        // Rimuovi eventuali chiavi temporanee delle build di prova precedenti.
        prefs.edit { remove("wide_fab_move_mode"); remove("wide_fab_last_tap_time"); remove("wide_fab_move_mode_entered_at") }

        // Applica offset salvati se presenti (risoluzione salvata è indicativa, user potrebbe aver cambiato schermo)
        val savedPos = _wideFabPosition.value
        if (savedPos.isNotEmpty()) {
            val parts = savedPos.split('|')
            if (parts.size >= 4) {
                _wideFabOffsetX.value = parts[2].toFloat()
                _wideFabOffsetY.value = parts[3].toFloat()
            }
        }
        _displayScale.floatValue = prefs.getFloat("display_scale", 1.0f)
        // 2.8: la modalità desktop generale non c'è più (ogni sito ha la sua scelta, il preferito anche lo zoom). Chi l'aveva
        // accesa la ritrova come scelta dei suoi preferiti: prima valeva per tutti i siti senza una scelta propria
        if (prefs.contains("desktop_mode")) {
            if (prefs.getBoolean("desktop_mode", false)) {
                try {
                    FavoritesRepository(context).keepLegacyDesktopMode()
                } catch (e: Exception) {
                    AppLog.w("AppSettings", "Desktop mode migration failed: ${e.javaClass.simpleName}")
                }
            }
            prefs.edit { remove("desktop_mode") }
        }
        _desktopScale.floatValue = prefs.getFloat("desktop_scale", 1.0f)
        _lastUrl.value = prefs.getString("last_url", "") ?: ""
        _wideLastUrl.value = prefs.getString("wide_last_url", "") ?: ""
        _wideResumeUrl.value = prefs.getString("wide_resume_url", "") ?: ""
        _fabPosition.value = prefs.getString("fab_position", "") ?: ""
        _resumeApp.value = prefs.getString("resume_app", "") ?: ""
        _wideLastWasHome.value = prefs.getBoolean("wide_last_was_home", false)
        _mainResumeUrl.value = prefs.getString("main_resume_url", "") ?: ""
        _dashboardThreeColumns.value = prefs.getBoolean("dashboard_three_columns", false)
        _tvGuide.value = prefs.getBoolean("tv_guide", true)
        _openDashboardOnNewTab.value = prefs.getBoolean("open_dashboard_on_new_tab", false)
        _forceEnglish.value = prefs.getBoolean("force_english", false)
        _customSearchEngine.value = prefs.getBoolean("custom_search_engine", false)
        _searchEngine.value = SearchEngine.valueOf(
            prefs.getString("search_engine", SearchEngine.GOOGLE.name) ?: SearchEngine.GOOGLE.name
        )
        _uiScale.floatValue = prefs.getFloat("ui_scale", 1.0f)
        _autoOpenFavoriteId.value = prefs.getString("auto_open_favorite_id", null)
        _wideAutoOpenFavoriteId.value = prefs.getString("wide_auto_open_favorite_id", null)
        _splitStartApp.value = prefs.getString("split_start_app", "") ?: ""
        _splitStartScope.value = prefs.getString("split_start_scope", "direct") ?: "direct"
        _nowPlayingBar.value = prefs.getString("now_playing_bar", "direct") ?: "direct"
        _persistentNavigation.value = prefs.getBoolean("persistent_navigation", false)
        // La dissolvenza (AUTO_HIDE) non c'è più (21/12/2026): chi l'aveva, o un backup di prima, ha la barra fissa
        _tabBarMode.value = TabBarMode.entries.firstOrNull { it.name == prefs.getString("tab_bar_mode", null) }
            ?: if (prefs.getString("tab_bar_mode", null) == "AUTO_HIDE") TabBarMode.ALWAYS_ON else TabBarMode.OFF
        _tabBarActions.value = TabBarAction.parse(prefs.getString("tab_bar_actions", null))
        _tabBarVisibleCount.intValue = prefs.getInt("tab_bar_visible", TabBarAction.MAX_VISIBLE).coerceIn(1, TabBarAction.MAX_VISIBLE)
        _virtualStandby.value = prefs.getBoolean("virtual_standby", true)
        _virtualStandbyDark.value = prefs.getBoolean("virtual_standby_dark", false)
        _virtualSystemApps.value = prefs.getBoolean("virtual_system_apps", false)
        _directMode.value = prefs.getBoolean("direct_mode", false)
        _directDevServer.value = prefs.getBoolean("direct_dev_server", false)
        _directDevLoopback.value = prefs.getBoolean("direct_dev_loopback", false)
        _directTestPage.value = prefs.getBoolean("direct_test_page", false)
        _directCertAuto.value = prefs.getBoolean("direct_cert_auto", false)
        _directKeepAwake.value = prefs.getBoolean("direct_keep_awake", false)
        _directAndroidAutoTemporary.value = prefs.getBoolean("direct_aa_temporary", false)
        _directCarMic.value = prefs.getBoolean("direct_car_mic", true)
        _homeClock.value = prefs.getBoolean("home_clock", false)
        _checkUpdates.value = prefs.getBoolean("check_updates", true)
        _directClock.value = prefs.getString("direct_clock", "top_end") ?: "top_end"
        _navCard.value = (prefs.getString("nav_card", "near") ?: "near").let { if (it == "auto") "near" else it }
        _navCardWhere.value = prefs.getString("nav_card_where", "default") ?: "default"
        _navCardPosition.value = NavCard.Position.from(prefs.getString("nav_card_position", null)).value
        _directResolution.value = prefs.getString("direct_resolution", "auto") ?: "auto"
        _directFpsLimit.value = prefs.getString("direct_fps_limit", "auto") ?: "auto"
        _phoneInAndroidAuto.value = prefs.getBoolean("phone_in_android_auto", false)
        _directCodec.value = prefs.getString("direct_codec", "h264") ?: "h264"
        _headUnitDpi.intValue = prefs.getInt("headunit_dpi", com.fcaronte.aabrowser.direct.HeadUnitScreen.DEFAULT_DPI)
        _headUnitResolution.value = prefs.getString("headunit_resolution", null)
            ?: com.fcaronte.aabrowser.direct.HeadUnitScreen.DEFAULT_RESOLUTION
        _headUnitAudio.value = prefs.getString("headunit_audio", null) ?: "alarm"
        _headUnitAutostart.value = prefs.getBoolean("headunit_autostart", false)
        _headUnitEnabled.value = prefs.getBoolean("headunit_enabled", false)
        _directDpiPercent.intValue = prefs.getInt("direct_dpi_percent", 100).coerceIn(50, 200)
        _directPhoneVolumePercent.intValue = prefs.getInt("direct_phone_volume_percent", 0).coerceIn(0, 100)
        _directAvOffsetMs.intValue = prefs.getInt("direct_av_offset", 0).coerceIn(-400, 600)
        // Le auto (indirizzi Bluetooth di questo telefono) stanno in un file a parte, fuori da ogni backup; la scelta salvata
        // dalle versioni prima si sposta lì la prima volta
        val cars = context.getSharedPreferences(CARS_PREFS, Context.MODE_PRIVATE)
        _directWirelessDevice.value = cars.getString("device", null) ?: prefs.getString("direct_wireless_device", "") ?: ""
        if (prefs.contains("direct_wireless_device")) {
            cars.edit { putString("device", _directWirelessDevice.value) }
            prefs.edit { remove("direct_wireless_device") }
        }
        _directWirelessLearn.value = prefs.getBoolean("direct_wireless_learn", true)
        _directKnownCars.value = cars.getString("known", "") ?: ""
        _directIgnoredCars.value = cars.getString("ignored", "") ?: ""
        _phoneHideText.value = prefs.getBoolean("phone_hide_text", false)
        _phoneAlerts.value = prefs.getBoolean("phone_aa_alerts", false)
        _phoneAlertsCalls.value = prefs.getBoolean("phone_aa_alerts_calls", true)
        _phoneAlertsSkipNative.value = prefs.getBoolean("phone_aa_alerts_skip_native", false)
        _phoneAlertsSound.value = prefs.getBoolean("phone_aa_alerts_sound", true)
        _phoneAlertsAsNotification.value = prefs.getBoolean("phone_aa_alerts_notification", true)
        _phoneVoiceConfirm.value = prefs.getBoolean("phone_voice_confirm", true)
        _phoneAutoRead.value = prefs.getBoolean("phone_auto_read", false)
        _directHandshake.value = prefs.getString("direct_handshake", "auto") ?: "auto"
        _directWirelessReleaseBt.value = prefs.getBoolean("direct_wireless_release_bt", false)
        _directWirelessReleaseBtCar.value = prefs.getString("direct_wireless_release_bt_car", "") ?: ""
        _virtualAppsEnabled.value = prefs.getBoolean("virtual_apps_enabled", true)
        _virtualAppScale.intValue = prefs.getInt("virtual_app_scale", 100).coerceIn(50, 200)
        _carBottomMargin.intValue = prefs.getInt("car_bottom_margin", 85).coerceIn(0, 150)
        // Chi aveva già scelto un valore (build 25-26) lo ritrova acceso
        _carBottomMarginOn.value = prefs.getBoolean("car_bottom_margin_on", prefs.getInt("car_bottom_margin", 0) > 0)
        _virtualAppScaleSplit.intValue = prefs.getInt("virtual_app_scale_split", 100).coerceIn(50, 200)
        _virtualAppAudioFocus.value = prefs.getBoolean("virtual_app_audio_focus", true)
        _virtualSplitEnabled.value = prefs.getBoolean("virtual_split_enabled", false)
        _virtualSplitFraction.intValue = VirtualSplit.clampPercent(prefs.getInt("virtual_split_fraction", VirtualSplit.DEFAULT_PERCENT))
        _virtualSplitFractionStacked.intValue = VirtualSplit.clampStackedPercent(prefs.getInt("virtual_split_fraction_stacked", VirtualSplit.STACKED_DEFAULT_PERCENT))
        _virtualSplitSide.value = VirtualSplit.Side.parse(prefs.getString("virtual_split_side", null))
        _btPointerSpeed.intValue = BtInput.clampSpeed(prefs.getInt("bt_pointer_speed", BtInput.DEFAULT_SPEED))
        _weatherWidgetEnabled.value = prefs.getBoolean("weather_widget_enabled", false)
        _mediaPlayerEnabled.value = prefs.getBoolean("media_player_enabled", true)
        _playerCardOpensMain.value = prefs.getBoolean("player_card_opens_main", false)
        _youtubeVideoSkip.value = prefs.getBoolean("youtube_video_skip", false)
        _shareToCarWeb.value = prefs.getBoolean("share_to_carweb", true)
        _shareAlways.value = prefs.getBoolean("share_always", false)
        restoreMainAfterMediaAppTest(context)
        _multiWindow.value = prefs.getBoolean("multi_window", false)
        _onboardingCompleted.value = prefs.getBoolean("onboarding_completed", false)
        _autoSitePermissions.value = prefs.getBoolean("site_permissions_auto", false)
        _passengerMode.value = prefs.getBoolean("passenger_mode", false)
        _passengerKeyboard.value = prefs.getBoolean("passenger_keyboard", false)

        enableWeatherByDefaultIfLocationGranted(context)
        if (_forceEnglish.value) updateLocale()
    }

    /** Il meteo è acceso (con il lettore multimediale) e il permesso della posizione c'è: si legge senza `init`. */
    fun weatherReady(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean("weather_widget_enabled", false) && prefs.getBoolean("media_player_enabled", true) &&
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    fun enableWeatherByDefaultIfLocationGranted(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (
            !prefs.contains("weather_widget_enabled") &&
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        ) {
            _weatherWidgetEnabled.value = true
            saveBoolean(context, "weather_widget_enabled", true)
        }
    }

    fun setOnboardingCompleted(context: Context, completed: Boolean) {
        _onboardingCompleted.value = completed
        saveBoolean(context, "onboarding_completed", completed)
    }

    fun setAutoSitePermissions(context: Context, enabled: Boolean) {
        _autoSitePermissions.value = enabled
        saveBoolean(context, "site_permissions_auto", enabled)
    }

    fun setPassengerMode(context: Context, enabled: Boolean) {
        _passengerMode.value = enabled
        saveBoolean(context, "passenger_mode", enabled)
        DrivingState.notifyChanged()
    }

    fun setPassengerKeyboard(context: Context, enabled: Boolean) {
        _passengerKeyboard.value = enabled
        saveBoolean(context, "passenger_keyboard", enabled)
    }

    fun setWeatherWidgetEnabled(context: Context, enabled: Boolean) {
        if (!_mediaPlayerEnabled.value) {
            return
        }
        _weatherWidgetEnabled.value = enabled
        saveBoolean(context, "weather_widget_enabled", enabled)
    }

    fun setPlayerCardOpensMain(context: Context, enabled: Boolean) {
        _playerCardOpensMain.value = enabled
        saveBoolean(context, "player_card_opens_main", enabled)
    }

    fun setYouTubeVideoSkip(context: Context, enabled: Boolean) {
        _youtubeVideoSkip.value = enabled
        saveBoolean(context, "youtube_video_skip", enabled)
    }

    fun setShareToCarWeb(context: Context, enabled: Boolean) {
        _shareToCarWeb.value = enabled
        saveBoolean(context, "share_to_carweb", enabled)
        CarShareTarget.update(context)
    }

    fun setShareAlways(context: Context, always: Boolean) {
        _shareAlways.value = always
        saveBoolean(context, "share_always", always)
        CarShareTarget.update(context)
    }

    // L'opzione "CarWeb tra le app media di Android Auto" (solo build di prova del 07/11/2026, tolta perché Gemini non
    // manda comunque le richieste) spegneva CarService: lo stato dei componenti resta dopo l'aggiornamento e la Main
    // sparirebbe da Android Auto. Riacceso una volta
    private fun restoreMainAfterMediaAppTest(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.contains("media_app_in_menu")) return
        try {
            context.packageManager.setComponentEnabledSetting(
                ComponentName(context, CarService::class.java),
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                PackageManager.DONT_KILL_APP
            )
            prefs.edit { remove("media_app_in_menu") }
        } catch (e: Exception) {
            AppLog.w("AppSettings", "Main component not restored: ${e.javaClass.simpleName}")
        }
    }

    fun setMediaPlayerEnabled(context: Context, enabled: Boolean) {
        _mediaPlayerEnabled.value = enabled
        saveBoolean(context, "media_player_enabled", enabled)
        if (!enabled) {
            _weatherWidgetEnabled.value = false
            saveBoolean(context, "weather_widget_enabled", false)
        }
    }

    fun setMultiWindow(context: Context, enabled: Boolean) {
        _multiWindow.value = enabled
        saveBoolean(context, "multi_window", enabled)
    }

    fun setForceTheme(context: Context, enabled: Boolean) {
        _forceTheme.value = enabled
        saveBoolean(context, "force_theme", enabled)
    }

    fun setThemeMode(context: Context, mode: ThemeMode) {
        _themeMode.value = mode
        saveString(context, "theme_mode", mode.name)
    }

    fun setAutoplayMedia(context: Context, enabled: Boolean) {
        _autoplayMedia.value = enabled
        saveBoolean(context, "autoplay_media", enabled)
    }

    fun setIptvEngine(context: Context, value: String) {
        val clean = value.takeIf { it in IPTV_ENGINES } ?: "auto"
        _iptvEngine.value = clean
        saveString(context, "iptv_engine", clean)
    }

    fun setYoutubeExoplayer(context: Context, enabled: Boolean) {
        _youtubeExoplayer.value = enabled
        saveBoolean(context, "youtube_exoplayer", enabled)
    }

    fun setIptvAvSyncMs(context: Context, value: Int) {
        val clean = value.coerceIn(-MAX_AV_SYNC_MS, MAX_AV_SYNC_MS)
        _iptvAvSyncMs.intValue = clean
        saveInt(context, "iptv_av_sync_ms", clean)
    }

    fun setAutoFullscreenEnabled(context: Context, enabled: Boolean) {
        _autoFullscreenEnabled.value = enabled
        saveBoolean(context, "auto_fullscreen_enabled", enabled)
    }

    fun setAutoFullscreenScope(context: Context, value: String) {
        val clean = value.takeIf { it in AUTO_FULLSCREEN_SCOPES } ?: "all"
        _autoFullscreenScope.value = clean
        saveString(context, "auto_fullscreen_scope", clean)
    }

    fun setTabBarActions(context: Context, actions: List<TabBarAction>) {
        val clean = actions.distinct()
        _tabBarActions.value = clean
        saveString(context, "tab_bar_actions", TabBarAction.serialize(clean))
    }

    fun setTabBarVisibleCount(context: Context, count: Int) {
        val value = count.coerceIn(1, TabBarAction.MAX_VISIBLE)
        _tabBarVisibleCount.intValue = value
        saveInt(context, "tab_bar_visible", value)
    }

    fun setVirtualAppsEnabled(context: Context, enabled: Boolean) {
        _virtualAppsEnabled.value = enabled
        saveBoolean(context, "virtual_apps_enabled", enabled)
    }

    fun setDirectMode(context: Context, enabled: Boolean) {
        _directMode.value = enabled
        saveBoolean(context, "direct_mode", enabled)
        com.fcaronte.aabrowser.phone.PhoneMessagesGate.update(context)
    }

    fun setPhoneVoiceConfirm(context: Context, enabled: Boolean) {
        _phoneVoiceConfirm.value = enabled
        saveBoolean(context, "phone_voice_confirm", enabled)
    }

    fun setPhoneAutoRead(context: Context, enabled: Boolean) {
        _phoneAutoRead.value = enabled
        saveBoolean(context, "phone_auto_read", enabled)
    }

    fun setPhoneAlerts(context: Context, enabled: Boolean) {
        _phoneAlerts.value = enabled
        saveBoolean(context, "phone_aa_alerts", enabled)
    }

    fun setPhoneAlertsCalls(context: Context, enabled: Boolean) {
        _phoneAlertsCalls.value = enabled
        saveBoolean(context, "phone_aa_alerts_calls", enabled)
    }

    fun setPhoneAlertsSkipNative(context: Context, enabled: Boolean) {
        _phoneAlertsSkipNative.value = enabled
        saveBoolean(context, "phone_aa_alerts_skip_native", enabled)
    }

    fun setPhoneAlertsAsNotification(context: Context, enabled: Boolean) {
        _phoneAlertsAsNotification.value = enabled
        saveBoolean(context, "phone_aa_alerts_notification", enabled)
        if (enabled) com.fcaronte.aabrowser.phone.CarMessageNotification.createChannel(context)
        else com.fcaronte.aabrowser.phone.CarMessageNotification.clearAll(context)
    }

    fun setPhoneAlertsSound(context: Context, enabled: Boolean) {
        _phoneAlertsSound.value = enabled
        saveBoolean(context, "phone_aa_alerts_sound", enabled)
    }

    fun setPhoneHideText(context: Context, enabled: Boolean) {
        _phoneHideText.value = enabled
        saveBoolean(context, "phone_hide_text", enabled)
    }

    fun setDirectWirelessDevice(context: Context, address: String) {
        _directWirelessDevice.value = address
        context.getSharedPreferences(CARS_PREFS, Context.MODE_PRIVATE).edit { putString("device", address) }
    }

    fun setDirectWirelessLearn(context: Context, enabled: Boolean) {
        _directWirelessLearn.value = enabled
        saveBoolean(context, "direct_wireless_learn", enabled)
    }

    /** Le auto ricordate («indirizzo<TAB>nome» una per riga) e quelle da non ricordare più (un indirizzo per riga). */
    fun setDirectCars(context: Context, known: String, ignored: String) {
        _directKnownCars.value = known
        _directIgnoredCars.value = ignored
        context.getSharedPreferences(CARS_PREFS, Context.MODE_PRIVATE).edit { putString("known", known); putString("ignored", ignored) }
    }

    fun setDirectHandshake(context: Context, value: String) {
        _directHandshake.value = value
        saveString(context, "direct_handshake", value)
    }

    fun setDirectWirelessReleaseBt(context: Context, enabled: Boolean) {
        _directWirelessReleaseBt.value = enabled
        saveBoolean(context, "direct_wireless_release_bt", enabled)
    }

    fun setDirectWirelessReleaseBtCar(context: Context, address: String) {
        _directWirelessReleaseBtCar.value = address
        saveString(context, "direct_wireless_release_bt_car", address)
    }

    fun setDirectAvOffsetMs(context: Context, value: Int) {
        _directAvOffsetMs.intValue = value.coerceIn(-400, 600)
        saveInt(context, "direct_av_offset", _directAvOffsetMs.intValue)
    }

    fun setHeadUnitDpi(context: Context, value: Int) {
        _headUnitDpi.intValue = value
        saveInt(context, "headunit_dpi", value)
    }

    fun setHeadUnitResolution(context: Context, value: String) {
        _headUnitResolution.value = value
        saveString(context, "headunit_resolution", value)
    }

    fun setHeadUnitEnabled(context: Context, value: Boolean) {
        _headUnitEnabled.value = value
        saveBoolean(context, "headunit_enabled", value)
    }

    fun setHeadUnitAutostart(context: Context, value: Boolean) {
        _headUnitAutostart.value = value
        saveBoolean(context, "headunit_autostart", value)
    }

    fun setHeadUnitAudio(context: Context, value: String) {
        _headUnitAudio.value = value
        saveString(context, "headunit_audio", value)
    }

    fun setDirectDpiPercent(context: Context, value: Int) {
        _directDpiPercent.intValue = value.coerceIn(50, 200)
        saveInt(context, "direct_dpi_percent", _directDpiPercent.intValue)
    }

    fun setDirectPhoneVolumePercent(context: Context, value: Int) {
        _directPhoneVolumePercent.intValue = value.coerceIn(0, 100)
        saveInt(context, "direct_phone_volume_percent", _directPhoneVolumePercent.intValue)
    }

    fun setDirectCodec(context: Context, value: String) {
        _directCodec.value = value
        saveString(context, "direct_codec", value)
    }

    fun setPhoneInAndroidAuto(context: Context, enabled: Boolean) {
        _phoneInAndroidAuto.value = enabled
        saveBoolean(context, "phone_in_android_auto", enabled)
        com.fcaronte.aabrowser.model.FavoritesRepository.notifyExternalChange()
        com.fcaronte.aabrowser.phone.PhoneMessagesGate.update(context)
    }

    fun setDirectFpsLimit(context: Context, value: String) {
        _directFpsLimit.value = value
        saveString(context, "direct_fps_limit", value)
    }

    fun setDirectResolution(context: Context, value: String) {
        _directResolution.value = value
        saveString(context, "direct_resolution", value)
    }

    fun setNavCardWhere(context: Context, value: String) {
        _navCardWhere.value = value
        saveString(context, "nav_card_where", value)
        com.fcaronte.aabrowser.phone.NavCard.changed()
    }

    fun setNavCard(context: Context, value: String) {
        _navCard.value = value
        saveString(context, "nav_card", value)
        com.fcaronte.aabrowser.phone.NavCard.changed()
    }

    fun setNavCardPosition(context: Context, value: String) {
        val position = NavCard.Position.from(value).value
        _navCardPosition.value = position
        saveString(context, "nav_card_position", position)
        NavCard.changed()
    }

    fun setDirectClock(context: Context, value: String) {
        _directClock.value = value
        saveString(context, "direct_clock", value)
    }

    fun setHomeClock(context: Context, enabled: Boolean) {
        _homeClock.value = enabled
        saveBoolean(context, "home_clock", enabled)
    }

    fun setCheckUpdates(context: Context, enabled: Boolean) {
        _checkUpdates.value = enabled
        saveBoolean(context, "check_updates", enabled)
    }

    fun setDirectCarMic(context: Context, enabled: Boolean) {
        _directCarMic.value = enabled
        saveBoolean(context, "direct_car_mic", enabled)
    }

    fun setDirectKeepAwake(context: Context, enabled: Boolean) {
        _directKeepAwake.value = enabled
        saveBoolean(context, "direct_keep_awake", enabled)
    }

    fun setDirectAndroidAutoTemporary(context: Context, enabled: Boolean) {
        _directAndroidAutoTemporary.value = enabled
        saveBoolean(context, "direct_aa_temporary", enabled)
    }

    fun setDirectCertAuto(context: Context, enabled: Boolean) {
        _directCertAuto.value = enabled
        saveBoolean(context, "direct_cert_auto", enabled)
    }

    fun setDirectTestPage(context: Context, enabled: Boolean) {
        _directTestPage.value = enabled
        saveBoolean(context, "direct_test_page", enabled)
    }

    fun setDirectDevLoopback(context: Context, enabled: Boolean) {
        _directDevLoopback.value = enabled
        saveBoolean(context, "direct_dev_loopback", enabled)
    }

    fun setDirectDevServer(context: Context, enabled: Boolean) {
        _directDevServer.value = enabled
        saveBoolean(context, "direct_dev_server", enabled)
    }

    fun setVirtualSystemApps(context: Context, enabled: Boolean) {
        _virtualSystemApps.value = enabled
        saveBoolean(context, "virtual_system_apps", enabled)
    }

    fun setVirtualStandby(context: Context, enabled: Boolean) {
        _virtualStandby.value = enabled
        saveBoolean(context, "virtual_standby", enabled)
    }

    fun setVirtualStandbyDark(context: Context, enabled: Boolean) {
        _virtualStandbyDark.value = enabled
        saveBoolean(context, "virtual_standby_dark", enabled)
    }

    fun setVirtualAppAudioFocus(context: Context, enabled: Boolean) {
        _virtualAppAudioFocus.value = enabled
        saveBoolean(context, "virtual_app_audio_focus", enabled)
    }

    fun setVirtualSplitEnabled(context: Context, enabled: Boolean) {
        _virtualSplitEnabled.value = enabled
        saveBoolean(context, "virtual_split_enabled", enabled)
    }

    fun setVirtualSplitFractionStacked(context: Context, percent: Int) {
        val value = VirtualSplit.clampStackedPercent(percent)
        _virtualSplitFractionStacked.intValue = value
        saveInt(context, "virtual_split_fraction_stacked", value)
    }

    fun setVirtualSplitFraction(context: Context, percent: Int) {
        val value = VirtualSplit.clampPercent(percent)
        _virtualSplitFraction.intValue = value
        saveInt(context, "virtual_split_fraction", value)
    }

    fun setVirtualSplitSide(context: Context, side: VirtualSplit.Side) {
        _virtualSplitSide.value = side
        saveString(context, "virtual_split_side", side.name)
    }

    fun setBtPointerSpeed(context: Context, percent: Int) {
        val value = BtInput.clampSpeed(percent)
        _btPointerSpeed.intValue = value
        saveInt(context, "bt_pointer_speed", value)
    }

    fun setVirtualAppScaleSplit(context: Context, percent: Int) {
        val value = percent.coerceIn(50, 200)
        _virtualAppScaleSplit.intValue = value
        saveInt(context, "virtual_app_scale_split", value)
    }

    fun setCarBottomMarginOn(context: Context, on: Boolean) {
        _carBottomMarginOn.value = on
        saveBoolean(context, "car_bottom_margin_on", on)
    }

    fun setCarBottomMargin(context: Context, dp: Int) {
        val value = dp.coerceIn(0, 150)
        _carBottomMargin.intValue = value
        saveInt(context, "car_bottom_margin", value)
    }

    fun setVirtualAppScale(context: Context, percent: Int) {
        val value = percent.coerceIn(50, 200)
        _virtualAppScale.intValue = value
        saveInt(context, "virtual_app_scale", value)
    }

    fun setAudioBoostDb(context: Context, db: Float) {
        val value = if (db.isFinite()) db.coerceIn(0f, 15f).let { kotlin.math.round(it) } else 0f
        _audioBoostDb.floatValue = value
        saveFloat(context, "audio_boost_db", value)
    }

    fun setForceMaxYouTubeQuality(context: Context, enabled: Boolean) {
        _forceMaxYouTubeQuality.value = enabled
        saveBoolean(context, "force_max_youtube_quality", enabled)
    }

    fun setYouTubeQuality(context: Context, level: String) {
        _youtubeQuality.value = level
        saveString(context, "youtube_quality", level)
    }

    fun setSponsorBlock(context: Context, enabled: Boolean) {
        _sponsorBlock.value = enabled
        saveBoolean(context, "sponsorblock", enabled)
    }

    fun setSponsorBlockLevel(context: Context, level: String) {
        _sponsorBlockLevel.value = level
        saveString(context, "sponsorblock_level", level)
    }

    fun setWideReopenLastPage(context: Context, enabled: Boolean) {
        _wideReopenLastPage.value = enabled
        saveBoolean(context, "reopen_last_page", enabled)
    }

    fun setWideDockMode(context: Context, enabled: Boolean) {
        if (_wideDockMode.value == enabled) return
        _wideDockMode.value = enabled
        saveBoolean(context, "wide_dock_mode", enabled)
    }

    fun setWideDockVisible(context: Context, visible: Boolean) {
        if (_wideDockVisible.value == visible) return
        _wideDockVisible.value = visible
        saveBoolean(context, "wide_dock_visible", visible)
    }

    fun setWideHideFabWhenSidebar(context: Context, enabled: Boolean) {
        if (_wideHideFabWhenSidebar.value == enabled) return
        _wideHideFabWhenSidebar.value = enabled
        saveBoolean(context, "wide_hide_fab_when_sidebar", enabled)
    }

    fun setMainDock(context: Context, enabled: Boolean) {
        _mainDock.value = enabled
        saveBoolean(context, "main_dock", enabled)
    }

    fun setSidebarActions(context: Context, actions: List<SidebarAction>) {
        val clean = SidebarAction.withEssentials(actions.distinct())
        _sidebarActions.value = clean
        saveString(context, "sidebar_actions", SidebarAction.serialize(clean))
    }

    /** La dimensione del dock della Wide in percentuale, una di [wideSidebarSizes] (un altro valore si ignora). */
    fun setWideSidebarSize(context: Context, size: Int) {
        if (size !in wideSidebarSizes) return
        _wideSidebarSize.value = size
        saveInt(context, "wide_sidebar_size", size)
    }

    fun setWideSidebarForceColor(context: Context, enabled: Boolean) {
        _wideSidebarForceColor.value = enabled
        saveBoolean(context, "wide_sidebar_force_color", enabled)
    }

    fun setWideSidebarDark(context: Context, dark: Boolean) {
        _wideSidebarDark.value = dark
        saveBoolean(context, "wide_sidebar_dark", dark)
    }

    fun setDarkPages(context: Context, enabled: Boolean) {
        _darkPages.value = enabled
        saveBoolean(context, "dark_pages", enabled)
    }

    fun setPreloadFavorites(context: Context, enabled: Boolean) {
        _preloadFavorites.value = enabled
        saveBoolean(context, "preload_favorites", enabled)
    }

    fun setPreloadFavoritesCount(context: Context, count: Int) {
        _preloadFavoritesCount.intValue = count
        saveInt(context, "preload_favorites_count", count)
    }

    private fun saveInt(context: Context, key: String, value: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putInt(key, value)
        }
    }

    fun setDisplayScale(context: Context, scale: Float) {
        _displayScale.floatValue = scale
        saveFloat(context, "display_scale", scale)
    }

    fun setDesktopScale(context: Context, scale: Float) {
        _desktopScale.floatValue = scale
        saveFloat(context, "desktop_scale", scale)
    }

    fun setLastUrl(context: Context, url: String) {
        _lastUrl.value = url
        saveString(context, "last_url", url)
    }

    // Un solo punto di ripresa alla volta, della Main o della Wide: chi lo scrive o lo cancella toglie anche quello dell'altra, se no
    // la pagina chiusa da una riappariva dall'altra (l'avvio della Main legge il suo e, se vuoto, quello della Wide)
    fun setMainResumeUrl(context: Context, url: String) {
        if (_wideResumeUrl.value.isNotEmpty()) {
            _wideResumeUrl.value = ""
            saveString(context, "wide_resume_url", "")
        }
        if (_mainResumeUrl.value == url) return
        _mainResumeUrl.value = url
        saveString(context, "main_resume_url", url)
    }

    fun setFabPosition(context: Context, value: String) {
        if (_fabPosition.value == value) return
        _fabPosition.value = value
        saveString(context, "fab_position", value)
    }

    fun setWideFabPosition(context: Context, value: String) {
        if (_wideFabPosition.value == value) return
        _wideFabPosition.value = value
        saveString(context, "wide_fab_position", value)
    }

    fun setWideFabMoveMode(context: Context, mode: Boolean) {
        if (_wideFabMoveMode.value == mode) return
        _wideFabMoveMode.value = mode
        // Modalità temporanea per questa sessione: non salvare, altrimenti il D-pad può restare aperto al prossimo avvio.
        if (mode) _wideFabMoveModeEnteredAt.value = SystemClock.uptimeMillis().toFloat()
    }

    fun setWideFabOffset(context: Context, offsetX: Float, offsetY: Float) {
        if (_wideFabOffsetX.value == offsetX && _wideFabOffsetY.value == offsetY) return
        _wideFabOffsetX.value = offsetX
        _wideFabOffsetY.value = offsetY
        saveFloat(context, "wide_fab_offset_x", offsetX)
        saveFloat(context, "wide_fab_offset_y", offsetY)
    }

    fun setWideLastWasHome(context: Context, home: Boolean) {
        if (_wideLastWasHome.value == home) return
        _wideLastWasHome.value = home
        saveBoolean(context, "wide_last_was_home", home)
    }

    fun setResumeApp(context: Context, packageName: String) {
        if (_resumeApp.value == packageName) return
        _resumeApp.value = packageName
        saveString(context, "resume_app", packageName)
    }

    fun setWideResumeUrl(context: Context, url: String) {
        if (_mainResumeUrl.value.isNotEmpty()) {
            _mainResumeUrl.value = ""
            saveString(context, "main_resume_url", "")
        }
        if (_wideResumeUrl.value == url) return
        _wideResumeUrl.value = url
        saveString(context, "wide_resume_url", url)
    }

    fun setWideLastUrl(context: Context, url: String) {
        _wideLastUrl.value = url
        saveString(context, "wide_last_url", url)
    }

    fun setTvGuide(context: Context, enabled: Boolean) {
        _tvGuide.value = enabled
        saveBoolean(context, "tv_guide", enabled)
    }

    fun setDashboardThreeColumns(context: Context, enabled: Boolean) {
        _dashboardThreeColumns.value = enabled
        saveBoolean(context, "dashboard_three_columns", enabled)
    }

    fun setOpenDashboardOnNewTab(context: Context, enabled: Boolean) {
        _openDashboardOnNewTab.value = enabled
        saveBoolean(context, "open_dashboard_on_new_tab", enabled)
    }

    fun setForceEnglish(context: Context, enabled: Boolean) {
        _forceEnglish.value = enabled
        saveBoolean(context, "force_english", enabled)
        // La pagina delle impostazioni scrive da un thread della WebView: la lingua si cambia sul thread principale
        if (Looper.myLooper() == Looper.getMainLooper()) updateLocale()
        else Handler(Looper.getMainLooper()).post { updateLocale() }
    }

    fun setCustomSearchEngine(context: Context, enabled: Boolean) {
        _customSearchEngine.value = enabled
        saveBoolean(context, "custom_search_engine", enabled)
    }

    fun setSearchEngine(context: Context, engine: SearchEngine) {
        _searchEngine.value = engine
        saveString(context, "search_engine", engine.name)
    }

    fun setUiScale(context: Context, scale: Float) {
        _uiScale.floatValue = scale
        saveFloat(context, "ui_scale", scale)
    }

    /** L'app (indirizzo `app://pacchetto`) che si apre in schermo diviso accanto al browser all'avvio sull'auto; vuoto = nessuna. */
    fun setSplitStartApp(context: Context, value: String) {
        _splitStartApp.value = value
        saveString(context, "split_start_app", value)
    }

    fun setNowPlayingBar(context: Context, value: String) {
        _nowPlayingBar.value = value
        saveString(context, "now_playing_bar", value)
    }

    fun setSplitStartScope(context: Context, value: String) {
        _splitStartScope.value = value
        saveString(context, "split_start_scope", value)
    }

    fun setAutoOpenFavoriteId(context: Context, id: String?) {
        _autoOpenFavoriteId.value = id
        saveStringOrNull(context, "auto_open_favorite_id", id)
    }

    fun setWideAutoOpenFavoriteId(context: Context, id: String?) {
        _wideAutoOpenFavoriteId.value = id
        saveStringOrNull(context, "wide_auto_open_favorite_id", id)
    }

    fun setPersistentNavigation(context: Context, enabled: Boolean) {
        _persistentNavigation.value = enabled
        saveBoolean(context, "persistent_navigation", enabled)
    }

    fun setTabBarMode(context: Context, mode: TabBarMode) {
        _tabBarMode.value = mode
        saveString(context, "tab_bar_mode", mode.name)
    }

    // Velocità di riproduzione YouTube (globale, persistente tra sessioni)
    fun getYouTubeSpeed(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat("youtube_playback_speed", 1.0f)
    }

    fun setYouTubeSpeed(context: Context, speed: Float) {
        // Lo chiama il ponte JavaScript: una pagina qualunque non deve salvare un valore assurdo (NaN, infinito, enorme)
        if (!speed.isFinite()) return
        saveFloat(context, "youtube_playback_speed", speed.coerceIn(0.25f, 16f))
    }

    fun clearCache(context: Context) {
        try {
            // 1. Pulizia standard API WebView: rimuove file HTML/immagini temporanei
            // NON tocca cookie, localStorage o IndexedDB se non diversamente specificato
            val webView = WebView(context)
            webView.clearCache(true)
            webView.destroy()

            // 2. Pulizia manuale sicura delle sole cartelle di cache di Chromium
            val appDir = java.io.File(context.applicationInfo.dataDir)
            val webViewDir = java.io.File(appDir, "app_webview")

            if (webViewDir.exists()) {
                // Elenchiamo solo le cartelle di cache pura, escludendo database e cookie
                val pureCacheDirs = listOf(
                    "Cache", "Code Cache", "GPUCache", "ShaderCache", "GrShaderCache",
                    "Default/Cache", "Default/Code Cache", "Default/GPUCache", "Default/Service Worker/CacheStorage",
                    "blob_storage"
                )

                for (subDir in pureCacheDirs) {
                    val target = java.io.File(webViewDir, subDir)
                    if (target.exists()) {
                        target.deleteRecursively()
                    }
                }
            }

            // 3. Pulisce la cache standard di Android dell'app
            context.cacheDir?.let { cache ->
                if (cache.exists()) {
                    cache.listFiles()?.forEach { it.deleteRecursively() }
                }
            }
            context.externalCacheDir?.let { cache ->
                if (cache.exists()) {
                    cache.listFiles()?.forEach { it.deleteRecursively() }
                }
            }
            context.codeCacheDir?.let { cache ->
                if (cache.exists()) {
                    cache.listFiles()?.forEach { it.deleteRecursively() }
                }
            }
        } catch (e: Exception) {
            AppLog.e("AppSettings", "Error clearing cache", e)
        }
    }
    fun clearCookies() {
        try {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        } catch (e: Exception) {
            AppLog.e("AppSettings", "Error clearing cookies", e)
        }
    }

    private fun updateLocale() {
        val languageCode = if (_forceEnglish.value) "en" else null
        val localeList = if (languageCode != null) {
            LocaleListCompat.forLanguageTags(languageCode)
        } else {
            LocaleListCompat.getEmptyLocaleList()
        }
        androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(localeList)
    }

    private fun saveString(context: Context, key: String, value: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(key, value)
        }
    }

    private fun saveStringOrNull(context: Context, key: String, value: String?) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(key, value)
        }
    }

    private fun saveBoolean(context: Context, key: String, value: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putBoolean(key, value)
        }
    }

    private fun saveFloat(context: Context, key: String, value: Float) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putFloat(key, value)
        }
    }
}