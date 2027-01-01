package com.fcaronte.aabrowser.car

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.content.res.Configuration
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.NavigationManager
import androidx.car.app.navigation.NavigationManagerCallback
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.graphics.toColorInt
import androidx.core.os.HandlerCompat
import androidx.core.view.isVisible
import com.fcaronte.aabrowser.ui.FullscreenRestore
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.fcaronte.aabrowser.BuildConfig
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.adblock.AdBlockHost
import com.fcaronte.aabrowser.adblock.PopupGuard
import com.fcaronte.aabrowser.input.BtInput
import com.fcaronte.aabrowser.input.BtInputRouter
import com.fcaronte.aabrowser.input.DrivingState
import com.fcaronte.aabrowser.input.WideTouchProbe
import com.fcaronte.aabrowser.mediaservice.CarMediaService
import com.fcaronte.aabrowser.mediaservice.MediaFocusManager
import com.fcaronte.aabrowser.mediaservice.MediaSessionManager
import com.fcaronte.aabrowser.model.FavoriteSite
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.settings.AppLocale
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.settings.SidebarAction
import com.fcaronte.aabrowser.update.UpdateManager
import com.fcaronte.aabrowser.utils.DiagnosticLog
import com.fcaronte.aabrowser.voice.VoiceCommandRouter
import com.fcaronte.aabrowser.voice.VoiceCommands
import com.fcaronte.aabrowser.web.BrowserJavascript
import com.fcaronte.aabrowser.web.GoogleLoginManager
import com.fcaronte.aabrowser.web.PageGestureScripts
import com.fcaronte.aabrowser.web.SitePermission
import com.fcaronte.aabrowser.web.SitePermissionPrompts
import com.fcaronte.aabrowser.web.SslErrorPrompts
import com.fcaronte.aabrowser.web.UrlUtils
import com.fcaronte.aabrowser.web.WebViewScriptRouter
import kotlin.math.abs
import kotlinx.coroutines.flow.first

/**
 * Schermata "wide" (finto navigatore).
 * Indipendente dall'app principale: condivide solo gli script JavaScript e i fix per i siti
 * (WebViewScriptRouter, AdBlock, GoogleLoginManager, BrowserJavascript).
 * Richiede WideHomeAndSearch.kt (HomePage, SiteSearch, WideSearchScreen) nello stesso package.
 */
class WideScreen(carContext: CarContext) : Screen(carContext), SurfaceCallback {

    companion object {
        const val TAG = "WideScreen"
        const val HOME = "about:home"
        var isWideResumed = false
            internal set
        private var activeInstanceRef: java.lang.ref.WeakReference<WideScreen>? = null
        var activeInstance: WideScreen?
            get() = activeInstanceRef?.get()
            set(value) {
                activeInstanceRef = value?.let { java.lang.ref.WeakReference(it) }
            }

        // Scale passate a WebViewScriptRouter.routeAndInject (1.0 = nessuna modifica).
        // Le scale generali dell'app principale sono pensate per il telefono: qui non valgono.
        // Valgono invece quelle di un preferito, scelte per quel sito.
        const val WIDE_DISPLAY_SCALE = 1.0f
        const val WIDE_DESKTOP_SCALE = 1.0f

        // I preferiti letti restano validi per questo tempo (servono più volte per ogni pagina)
        const val FAVORITES_CACHE_MS = 2000L

        // Ricaricamenti di fila per cambiare user agent (desktop/mobile): oltre, niente più (evita i loop)
        const val MAX_USER_AGENT_RELOADS = 3

        // Le novità compaiono dopo che la superficie e la prima pagina sono arrivate
        const val WHATS_NEW_DELAY_MS = 3000L
        const val SURFACE_RETRY_MS = 2000L
        const val SURFACE_REQUESTS = 5
        const val SURFACE_RENEW_MS = 200L
        const val PRESENTATION_CHECK_MS = 700L

        // Scorrimento in attesa del fotogramma da più di così: si riposta (WebView ricreata nel frattempo)
        const val SCROLL_FLUSH_STALE_MS = 500L

        // Fling sulla pagina di un video di YouTube: distanza = velocità per questo tempo (scorrimento morbido)
        const val FLING_SCROLL_SECONDS = 0.35f

        // Debounce per i callback di visible area (i tasti mappa appaiono/scompaiono con animazione)
        const val VISIBLE_AREA_DEBOUNCE_MS = 50L
        // Secondo passaggio, per catturare lo stato finale dell'animazione dei tasti
        const val VISIBLE_AREA_SETTLE_MS = 400L

        // Dopo aver scritto dalla tastiera il campo riprende il focus: per questo tempo il popup non si apre
        const val INPUT_POPUP_SUPPRESS_MS = 1500L

        // La sidebar non scende mai sotto questo margine dal bordo alto e basso dello schermo
        const val SIDEBAR_MIN_EDGE_PX = 8
        const val REAL_BOTTOM_PANEL_FRACTION = 0.05f
        const val REAL_BOTTOM_PANEL_FRACTION_PORTRAIT = 0.015f

        // Il tasto in alto a destra dell'host sta sopra la pagina solo se questa arriva fino a meno di tanti pixel dal bordo
        const val HOST_BUTTON_ZONE_PX = 140

        // Una pausa più lunga di così tra due scorrimenti: è un gesto nuovo
        const val SCROLL_GESTURE_GAP_MS = 700L
        const val THEME_RECHECK_MS = 3_000L

        // Primo avvio: il controllo dell'impaginazione delle pagine di CarWeb, dopo che l'area visibile si è assestata
        const val LAYOUT_CHECK_DELAY_MS = 1500L
        const val LAYOUT_CHECK_TOLERANCE_PX = 12

        // Mouse Bluetooth: fino a questo spostamento (in dp) il pulsante sinistro è un clic, oltre trascina la pagina
        const val BT_CLICK_SLOP_DP = 8f

        // Popup tastiera/microfono aperto per così, se non si tocca niente: 3 s, scelta dell'utente (lo vuole
        // poco sullo schermo; provati anche 6 s). Un tocco fuori dalla scheda lo chiude subito
        const val INPUT_POPUP_TIMEOUT_MS = 3000L

        // Come il blocco popup di Chrome, ma più largo (i login aprono il popup qualche secondo dopo il tocco)
        const val USER_GESTURE_MS = 10_000L

        // Quanti tocchi dello schermo diviso scrivere nel log (a ogni apertura della Wide): bastano per capire dove vanno
        const val SPLIT_TAP_LOG_LIMIT = 60

        // Prima di uccidere il processo con Esci: il tempo di scrivere le preferenze in coda
        const val EXIT_RESTART_DELAY_MS = 300L

        // All'inizio della pagina l'elemento radice non c'è ancora (provato in Chrome): lo si aspetta con un osservatore, così la
        // classe c'è prima del primo disegno
        const val IN_WIDE_SCRIPT =
            "(function(){var m=function(){if(!document.documentElement)return false;" +
                "document.documentElement.classList.add('in-wide');return true;};" +
                "if(!m()){var o=new MutationObserver(function(){if(m())o.disconnect();});o.observe(document,{childList:true});}})();"

        // Margine extra dei tasti del dock, solo dal lato del bordo dello schermo
        const val SIDEBAR_OUTER_TOUCH_TOLERANCE_PX = 20

        // Un tasto del dock che non si può usare in questo momento (lo scudo sulla home) si vede spento
        const val DOCK_DISABLED_ALPHA = 0.35f

        // Fascia dei tasti di Android Auto, al massimo: oltre è un pannello (split con il player o con il menu delle app)
        // o altro che l'host mette sopra. Misure del 10/11/2026: 96 px in alto e 104 px a destra su 1447x694
        const val BUTTON_BAND_MAX_WIDTH = 0.15f
        const val BUTTON_BAND_MAX_HEIGHT = 0.2f
        /** Fascia in alto/in basso (frazione dell'altezza) oltre la quale l'app del telefono la lascia libera: i tasti dell'host non contano, una chiamata sì. */
        const val APP_HOST_BAND_MAX_HEIGHT = 0.3f

        /** Un inset sinistro tra queste frazioni della larghezza è il tasto dell'host (a DPI bassi); più largo è un pannello vero, più stretto un margine. */
        const val LEFT_BUTTON_MAX_WIDTH = 0.22f
        const val LEFT_BUTTON_MIN_WIDTH = 0.03f

        // Grafica nuova di Android Auto (schermata dell'utente, 12/12/2026): il margine sinistro, da questa larghezza in su,
        // contiene la barra flottante e accanto il tasto obbligatorio. La sidebar va nella colonna del tasto, sotto di lui:
        // centrata a questa frazione del margine, con i tasti che partono da quest'altra (in proporzione al margine)
        const val HOST_COLUMN_MIN_DP = 120
        const val HOST_RAIL_DP = 96
        const val HOST_BUTTON_CENTER = 0.72f
        const val HOST_BUTTON_BOTTOM = 0.5f
        // La colonna del solo tasto (layout vecchio): bordo destro e fondo del tasto, in frazione della sua larghezza
        const val LONE_BUTTON_RIGHT = 0.85f
        const val LONE_BUTTON_BOTTOM = 0.85f

        // Sidebar fissa alla dimensione 100% (AppSettings.wideSidebarSize)
        const val SIDEBAR_WIDTH_DP = 52
        const val SIDEBAR_ICON_DP = 42
        const val SIDEBAR_GAP_DP = 20
        const val SIDEBAR_MIN_GAP_PX = 2

        // All'avvio (e quando la surface viene ricreata) l'host sta ancora caricando la sua UI e la
        // visible area dei primi istanti può essere incompleta. L'inset viene applicato SUBITO
        // (la pagina non resta mai sotto il widget) e poi ricalcolato a questi ritardi,
        // così si corregge anche se i primi valori erano transitori.
        val STARTUP_REAPPLY_DELAYS_MS = longArrayOf(300L, 800L, 1500L, 3000L, 6000L)

        // Legge il colore di sfondo della pagina per colorare le fasce libere attorno alla WebView
        const val BACKDROP_JS =
            "(function(){var b=document.body,d=document.documentElement;" +
                    "var c=b?getComputedStyle(b).backgroundColor:'';" +
                    "if(!c||c==='transparent'||c==='rgba(0, 0, 0, 0)'){c=getComputedStyle(d).backgroundColor;}" +
                    "return c;})()"
    }

    // ------------------------------------------------------------------
    // Impostazioni della wide (se hai nomi diversi in AppSettings, cambia solo queste 4 righe)
    // ------------------------------------------------------------------
    internal fun reopenEnabled(): Boolean = AppSettings.wideReopenLastPage.value

    // Il dock (la sidebar sul lato guidatore), con la stessa logica della Main: finché dockMode è attivo il tasto rotondo
    // con dissolvenza mostra/nasconde la sidebar; il tasto fisso in fondo al dock disattiva dockMode e fa aprire al tasto
    // rotondo il menu completo a ventaglio (WideFab). Vale per questa apertura.
    internal var dockMode = AppSettings.wideDockMode.value
    internal var dockVisible = dockMode && AppSettings.wideDockVisible.value
    // La sidebar sta dal lato del guidatore detto dall'auto (dove Android Auto mette la sua barra); se l'auto non lo dice,
    // decide il verso della lingua, come prima
    internal val sidebarOnRight: Boolean
        get() = DrivingState.driverOnRight
            ?: (carContext.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL)
    private var placedSidebarOnRight: Boolean? = null

    // Testi nella lingua dell'app: Android Auto passa alla Wide la configurazione dell'auto, con la lingua del telefono
    private var stringsCache: Pair<Configuration, Context>? = null
    internal val strings: Context
        get() {
            val config = carContext.resources.configuration
            stringsCache?.takeIf { it.first == config }?.let { return it.second }
            return AppLocale.wrap(carContext).also { stringsCache = Configuration(config) to it }
        }
    internal fun savedUrl(): String = AppSettings.wideLastUrl.value
    internal fun saveUrl(url: String) {
        AppSettings.setWideLastUrl(carContext, url)
        AppSettings.setWideLastWasHome(carContext, false)
    }

    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: Presentation? = null
    internal var backdrop: FrameLayout? = null      // contenitore radice nella Presentation
    internal var webView: WebView? = null
    internal var surface: Surface? = null

    private var fullscreenPending = false
    internal var customView: View? = null            // video a schermo intero
    internal var customViewCallback: WebChromeClient.CustomViewCallback? = null
    internal var lastRenderCrash = 0L
    internal var daznDesktopForced = false       // DAZN: dopo il clic su un evento serve la modalità desktop
    internal var favoritesCache: List<FavoriteSite>? = null
    internal var favoritesReadAt = 0L
    internal var userAgentReloads = 0            // ricaricamenti per cambiare user agent dall'ultima pagina finita
    private var pendingScrollX = 0f
    private var pendingScrollY = 0f
    private var isScrollFlushPosted = false
    private var scrollFlushPostedAt = 0L
    private val flushScrollRunnable = Runnable { flushScroll() }

    internal var popupOverlayReference: FrameLayout? = null
    internal var sidebarContainerReference: LinearLayout? = null

    // La seconda colonna del dock (WideDockOverflow), il tasto ⋯ che la apre e il tasto fisso per nascondere la sidebar
    internal var dockOverflowReference: LinearLayout? = null
    internal var dockMoreButton: ImageButton? = null
    internal var dockHideButton: ImageButton? = null
    internal val closeDockOverflowLater = Runnable { closeDockOverflow() }

    // Tasto rotondo con menu a ventaglio e dissolvenza (WideFab, stessa logica della Main)
    internal var wideFabOverlay: FrameLayout? = null
    internal var wideFabScrim: View? = null
    internal var wideFabFanLayer: FrameLayout? = null
    internal var wideFabButton: ImageButton? = null
    internal var wideFabItems: List<WideFabItem> = emptyList()
    internal var wideFabMenuOpen = false
    internal var wideFabVisibleState = false
    internal var wideFabFirstTapAt = 0L
    internal var wideFabFirstTapConsumed = false
    internal val wideFabSingleTapRunnable = Runnable {
        if (wideFabFirstTapAt != 0L && !wideFabFirstTapConsumed) {
            wideFabFirstTapAt = 0L
            performWideFabPrimaryAction()
        }
    }
    internal val fadeWideFabLater = Runnable { fadeWideFab() }
    internal val closeWideFabOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            closeWideFabMenu()
        }
    }

    // I tasti del dock, per azione: si ricostruiscono quando l'utente cambia quali mostrare (SidebarAction)
    internal val dockButtons = LinkedHashMap<SidebarAction, ImageButton>()

    // Il codice QR della pagina (tasto Condividi): una scheda sulla superficie, un tocco o Indietro la chiudono
    internal var qrOverlayReference: FrameLayout? = null
    internal var qrImageReference: ImageView? = null
    internal var qrUrlReference: TextView? = null
    internal val closeQrOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            hideShareCode()
        }
    }

    // Indietro dell'auto con un video a schermo intero: lo chiude (senza, restava il tasto Indietro della sidebar, che nello
    // schermo diviso e con la sidebar nascosta non c'è)
    internal val closeVideoOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            hideCustomView()
        }
    }

    // Schermo diviso: un segno sottile sul bordo alto del pannello che riceve scorrimenti e Indietro (l'host non dà la posizione
    // del dito per quelli: vanno al pannello toccato per ultimo, e il segno lo mostra). Le ascisse dei due pannelli e il bordo
    // alto, in pixel della superficie, quando lo schermo diviso è acceso
    internal var focusMarkReference: View? = null
    internal var focusMarkTarget: Any? = null

    /** Il tema di Android Auto con cui sono disegnate le pagine. */
    internal var shownCarDark = carContext.isDarkMode

    /** Il tocco in corso viene dal mouse Bluetooth. */
    internal var mouseClicking = false
    private var lastScrollEventAt = 0L

    /** Il tasto obbligatorio di Android Auto sta a sinistra: in alto a destra le pagine non devono lasciargli posto. */
    internal var hostButtonOnLeft = false
    // Quello che publishPageLayout dichiara alle pagine
    internal var pageButtonOnLeft = false
    internal var hostButtonCoverPx = 0
    internal var lastPageLayoutLine: String? = null
    internal var splitBrowserX = IntArray(2)
    internal var splitAppX = IntArray(2)
    internal var splitBrowserY = IntArray(2)
    internal var splitAppY = IntArray(2)
    internal var splitTopY = 0
    private var splitTapsLogged = 0

    // Tastiera passeggero (al posto di quella di Android Auto) e copertura dell'auto in movimento, sulla superficie
    internal var passengerKeyboard: WidePassengerKeyboard? = null
    internal var driveLockReference: FrameLayout? = null
    internal var driveLockCardReference: LinearLayout? = null
    private val driveStateListener: () -> Unit = {
        applyDriveLock()
        // Il lato di guida arriva dopo il collegamento: la disposizione si rifà solo se cambia
        val right = sidebarOnRight
        if (placedSidebarOnRight != right) {
            placedSidebarOnRight = right
            applyVisibleArea()
        }
    }

    // Indietro dell'auto con la tastiera passeggero aperta: la chiude, come quella di Android Auto
    internal val closeKeyboardOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            passengerKeyboard?.hide()
        }
    }

    // Comandi vocali: scheda "In ascolto…" sulla superficie, tasto della sidebar (rosso mentre ascolta)
    internal var voiceCardReference: LinearLayout? = null
    internal var navCardReference: LinearLayout? = null
    internal val saver = WideSaver(this)
    internal var voiceDetailReference: TextView? = null
    internal val sidebarVoiceButton: ImageButton? get() = dockButtons[SidebarAction.VOICE]
    internal var voiceRecognizer: SpeechRecognizer? = null
    internal var isVoiceListening = false
    // "Metti …": su YouTube il video parte anche con l'autoplay spento, finché si resta su YouTube
    internal var voiceAutoplay = false
    private val voiceExecutor = VoiceCommandRouter.Executor { command -> runVoiceCommand(command) }
    internal var isInputPopupVisible = false
    internal var suppressInputPopupUntil = 0L
    internal val hidePopupRunnable = Runnable {
        popupOverlayReference?.visibility = View.GONE
        isInputPopupVisible = false
    }

    // Mouse e tastiera Bluetooth del telefono (BtInputActivity): il puntatore sulla superficie. Il pulsante sinistro senza
    // spostamento è un tocco (come quelli dell'host), con lo spostamento trascina la pagina come un dito: qui il dito c'è, e
    // lo scorrimento è quello di sempre (onScroll). Dopo BT_CLICK_SLOP_DP di spostamento non è più un clic
    private var btCursorView: BtCursorView? = null
    internal var navCardListener: (() -> Unit)? = null
    internal var btDownX = 0f
    internal var btDownY = 0f
    internal var btLastX = 0f
    internal var btLastY = 0f
    internal var btDragging = false
    internal var btKeysLogged = 0

    // Ricerca scritta con la tastiera Bluetooth (la lente, Ctrl+L): la tastiera di Android Auto è a schermo intero e non riceve i
    // tasti del telefono (utente, 15/11/2026: «se uso la lente mi si apre ancora la tastiera a schermo»), quindi con la schermata
    // Bluetooth aperta il testo si scrive in una scheda sulla superficie: Invio cerca, Esc o un tocco annullano
    internal var btSearchCard: LinearLayout? = null
    internal var btSearchTitleView: TextView? = null
    internal var btSearchLineView: TextView? = null
    internal val btSearchText = StringBuilder()
    internal var btSearchSubmit: ((String) -> Unit)? = null
    private val btTarget = object : BtInputRouter.Target {
        override val label = "CarWebWide"

        override fun size(): IntArray? =
            if (backdrop != null && surfaceWidth > 0 && surfaceHeight > 0) intArrayOf(surfaceWidth, surfaceHeight) else null

        // Solo la Wide davanti sull'auto, e non coperta dall'avviso di guida
        override fun isInFront(): Boolean = isWideResumed && activeInstance === this@WideScreen && !isDriveLocked()

        override fun cursor(x: Float, y: Float, visible: Boolean) {
            btCursorView?.moveTip(x, y, visible)
        }

        override fun pointer(x: Float, y: Float, action: BtInputRouter.PointerAction) = btPointer(x, y, action)

        // La rotellina: su in alto (scatti positivi) la pagina torna verso l'inizio, come lo scorrimento di un dito che scende
        override fun wheel(x: Float, y: Float, horizontal: Float, vertical: Float) {
            val density = surfaceDensity / 160f
            onScroll(BtInput.wheelDistance(horizontal, density), BtInput.wheelDistance(-vertical, density))
        }

        override fun key(event: KeyEvent): Boolean = btKey(event)

        override fun shortcut(shortcut: BtInput.Shortcut): Boolean = btShortcut(shortcut)
    }

    // Dimensioni REALI della surface: arrivano solo da onSurfaceAvailable, mai da onVisibleAreaChanged
    internal var surfaceWidth = 800
    internal var surfaceHeight = 480
    internal var surfaceDensity = 160

    internal var visibleArea: Rect? = null
    internal var stableArea: Rect? = null
    internal var navCardArea = Rect(0, 0, surfaceWidth, surfaceHeight)

    // Margine in alto e in basso che Android Auto tiene di solito in ogni disposizione (superficie e bordi laterali della
    // visible area): la fascia dei suoi tasti. Quello che toglie in più, come la chiamata in corso, si riconosce da qui
    internal var lastFullscreenLine = ""
    internal val usualAreaBottom = HashMap<String, Int>()

    // Fascia riservata ai tasti dell'host su ciascun lato, imparata per ogni disposizione (stable area)
    internal data class ButtonsReserve(val left: Int, val right: Int)
    internal val learnedReserves = HashMap<Rect, ButtonsReserve>()

    // La fascia dei tasti dell'host come frazione della larghezza, imparata in una disposizione qualsiasi (la prima in cui i tasti si
    // nascondono) e ricordata anche fra un avvio e l'altro: una disposizione mai vista (la Wide accanto al player di Android Auto)
    // non ha una fascia sua e senza questo la pagina lasciava un bordo nero dove sta il tasto (utente, 26/11/2026)
    internal var bandFractionLeft = -1f
    internal var bandFractionRight = -1f
    internal var lastUrl: String? = null

    // Versione nuova trovata all'apertura: l'avviso della home (la home la legge da UpdateManager.lastInfo)
    @Volatile
    internal var updateInfo: UpdateManager.UpdateInfo? = null

    internal val mediaSessionManager = MediaSessionManager(carContext, MediaFocusManager.Source.WIDE_APP)

    // Schermo diviso a due pagine web (tasto «Affianca» del dock): la prima pagina a sinistra, la seconda a destra. `webView` è
    // sempre la pagina attiva (l'ultima toccata): dock, Indietro, scorrimento, tastiera e script agiscono su di lei, come nello
    // schermo diviso con un'app del telefono dove scorrimenti e Indietro vanno al pannello toccato per ultimo
    internal val mediaSessionManagerB = MediaSessionManager(carContext, MediaFocusManager.Source.WIDE_APP)
    internal var pageA: WebView? = null
    internal var pageB: WebView? = null
    internal var pairMode = false
    // Le due pagine scambiate di posto (tasto «Inverti» del dock)
    internal var pairSwapped = false
    internal var createSecondPage: (() -> WebView)? = null
    internal val handler = Handler(Looper.getMainLooper())

    // Un'app del telefono sullo schermo virtuale, sopra la pagina (Altre App); `otherApp` è la seconda (WideAppPair)
    /** Un'app del telefono (o il mirroring) è aperta in uno dei due pannelli. */
    val hasOpenApp: Boolean get() = virtualApp.packageName != null || otherApp.packageName != null

    /** L'auto si è scollegata (vedi CarGone). Prima l'altra app: chiusa quella fissa, resterebbe lei al suo posto. */
    fun closeAppsForCarGone() {
        otherApp.closeForCarGone()
        virtualApp.closeForCarGone()
    }

    internal var virtualApp: WideVirtualApp = createVirtualApp()
    internal var otherApp: WideVirtualApp = createVirtualApp()
    internal var appPair = false
    internal var otherFocused = false

    // Sito della pagina principale, letto dal thread del ponte JavaScript (proxy DAZN)
    @Volatile
    internal var pageHost: String? = null
    // Finestre aperte dagli script della pagina: le pubblicità a ogni tocco (PopupGuard)
    internal val popupAttempts = PopupGuard.Attempts()

    // Certificato non valido (es. server di casa autofirmato): conferma con una schermata di Android Auto
    internal val sslPrompts = SslErrorPrompts(carContext) { handler.post { refreshSslWarning() } }
    internal var sslWarningScreen: WideSslWarningScreen? = null

    // Microfono, posizione e file del telefono: il sito chiede con una schermata di Android Auto
    internal val sitePrompts = SitePermissionPrompts(carContext, inCar = true) { handler.post { refreshSitePermission() } }.apply {
        // In auto la finestra dei permessi di Android non compare: il permesso dell'app si dà dal telefono
        onPhonePermissionMissing = { permission ->
            val message = if (permission == SitePermission.LOCATION) R.string.web_location_phone_toast
            else R.string.site_permission_mic_phone
            CarToast.makeText(carContext, strings.getString(message), CarToast.LENGTH_LONG).show()
            false
        }
    }
    internal var sitePermissionScreen: WideSitePermissionScreen? = null

    // alert e confirm della pagina, uno alla volta
    internal var jsDialogScreen: WideJsDialogScreen? = null

    // Ultimo tocco sulla surface (letto dal thread del JavaBridge)
    @Volatile
    internal var lastTapAt = 0L

    // Applicazione della visible area: debounce + passaggio finale a animazione conclusa
    private val applyAreaRunnable = Runnable { applyVisibleArea() }
    private val applyAreaSettledRunnable = Runnable {
        noteUsualArea()
        applyVisibleArea()
    }

    // Ricalcoli ritardati all'avvio, per correggere i valori transitori della UI dell'host
    private val startupReapplyRunnable = Runnable { applyVisibleArea() }

    // Primo avvio (utente, 15/11/2026: «IPTV ecc. sono con lo schermo fuori sul lato destro, poi se riprovo vanno a posto»): una
    // pagina di CarWeb caricata mentre l'area visibile ancora si assesta può restare impaginata alla larghezza di prima. Dopo
    // l'assestamento si controlla una volta: se l'impaginazione non è larga quanto la WebView, la pagina si ricarica
    private val createdAt = SystemClock.uptimeMillis()
    private var layoutCheckedUrl: String? = null
    private val checkLayoutRunnable = Runnable { healStaleLayout() }

    internal fun scheduleLayoutCheck() {
        handler.removeCallbacks(checkLayoutRunnable)
        val settled = createdAt + STARTUP_REAPPLY_DELAYS_MS.last() + 700L
        handler.postDelayed(checkLayoutRunnable, maxOf(LAYOUT_CHECK_DELAY_MS, settled - SystemClock.uptimeMillis()))
    }

    private fun healStaleLayout() {
        val wv = webView ?: return
        val url = wv.url ?: return
        val own = url.startsWith("https://player.local/") || url.startsWith(HomePage.BASE_URL)
        if (!own || url == layoutCheckedUrl || customView != null || wv.width <= 0) return
        val width = wv.width
        // Lo zoom che la pagina deve avere: 1, o quello scelto nel preferito
        val expectedScale = favoriteFor(url)?.mobileZoom ?: WIDE_DISPLAY_SCALE
        wv.evaluateJavascript(
            "(function(){var r=window.devicePixelRatio||1;return Math.round(window.innerWidth*r)+','+" +
                "Math.round(document.documentElement.scrollWidth*r)+','+" +
                "Math.round((window.visualViewport?window.visualViewport.scale:1)*100)+','+Math.round(r*100);})()"
        ) { value ->
            val parts = value?.trim('"')?.split(',')?.mapNotNull { it.toIntOrNull() }
            if (parts == null || parts.size != 4) return@evaluateJavascript
            // Ingrandita alla prima apertura (utente, 16/12/2026): la ricarica conserva lo zoom, lo si toglie come con due dita
            val zoomed = parts[2] - (expectedScale * 100).toInt() > 5
            val stale = abs(parts[0] - width) > LAYOUT_CHECK_TOLERANCE_PX || parts[1] - width > LAYOUT_CHECK_TOLERANCE_PX
            DiagnosticLog.i(TAG, "layout check: view=$width inner=${parts[0]} scroll=${parts[1]} scale=${parts[2]}% dpr=${parts[3]}% stale=$stale zoomed=$zoomed")
            if (zoomed && webView === wv && wv.url == url) wv.zoomBy(expectedScale * 100 / parts[2])
            if (stale && webView === wv && wv.url == url) {
                layoutCheckedUrl = url
                wv.reload()
            }
        }
    }

    internal var downTime = 0L
    private val sidebarDesktopButton: ImageButton? get() = dockButtons[SidebarAction.DESKTOP]

    init {
        activeInstance = this
        // Sonda dei tocchi (debug): le misure della superficie e dove sta la pagina su di essa, per convertire le coordinate
        if (BuildConfig.DEBUG) {
            WideTouchProbe.layoutProvider = {
                val view = webView
                WideTouchProbe.Layout(surfaceWidth, surfaceHeight, view?.left ?: 0, view?.top ?: 0, view?.width ?: 0, view?.height ?: 0)
            }
        }
        // Risponde l'ultimo registrato: quello che sta più sopra (tastiera, codice QR, ventaglio) prima del video a schermo intero
        carContext.onBackPressedDispatcher.addCallback(this, closeVideoOnBack)
        carContext.onBackPressedDispatcher.addCallback(this, closeWideFabOnBack)
        carContext.onBackPressedDispatcher.addCallback(this, closeKeyboardOnBack)
        carContext.onBackPressedDispatcher.addCallback(this, closeQrOnBack)
        try {
            carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
            handler.post { scheduleSurfaceRetry() }

            val navManager = carContext.getCarService(NavigationManager::class.java)
            navManager.setNavigationManagerCallback(object : NavigationManagerCallback {
                override fun onStopNavigation() {
                    closeApp()
                }

                override fun onAutoDriveEnabled() {}
            })
            // Niente navigationStarted(): la Wide non guida, e Android Auto ammette un solo navigatore attivo, quindi
            // quella chiamata fermava la navigazione in corso di Maps. Serviva a poco: la superficie arriva lo
            // stesso. Così aprire la Wide (anche dal tocco sul player, che Android Auto fa comunque) non la ferma
        } catch (e: Exception) {
            Log.e(TAG, "Init failed", e)
        }

        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                checkForUpdate()
                watchMediaLists()
                watchDesktopModeSites()
                watchDockActions()
                watchSidebarSize()
                watchFabVisibility()
                watchSidebarColors()
                watchVirtualSplit()
                watchFavorites()
                // Dopo un aggiornamento le novità, se non le si sono già lette sul telefono o nella Main (la superficie e la
                // prima pagina arrivano prima)
                handler.postDelayed({ showWhatsNew() }, WHATS_NEW_DELAY_MS)
                // Auto ferma o in movimento: senza la Modalità passeggero, in movimento la pagina resta coperta
                DrivingState.acquire(carContext)
                DrivingState.addListener(driveStateListener)
                // Il mouse e la tastiera Bluetooth del telefono (BtInputActivity) comandano la Wide quando è davanti
                BtInputRouter.register(btTarget)
                // "Ok Google, metti … su CarWeb Media" e il doppio tocco su ⏮ al volante arrivano qui finché la Wide è aperta
                VoiceCommandRouter.register(
                    VoiceCommandRouter.Target.WIDE,
                    inCar = true,
                    { isWideResumed },
                    voiceExecutor,
                    openMain = { MainHandOver.openMainSoon(carContext) }
                ) {
                    if (!isVoiceListening) toggleVoiceCommand()
                }
            }

            override fun onResume(owner: LifecycleOwner) {
                isWideResumed = true
                ensureSurface()
                if (fullscreenPending) {
                    fullscreenPending = false
                    webView?.let { wv -> FullscreenRestore(wv, java.util.concurrent.atomic.AtomicBoolean(false)) { customView != null }.start() }
                }
                com.fcaronte.aabrowser.direct.CarStats.start(carContext, "Wide")
                // Avvisi di messaggi e chiamate (se accesi nelle Impostazioni): qui un avviso breve di Android Auto
                com.fcaronte.aabrowser.phone.CarAlerts.wideToast = { CarToast.makeText(carContext, it, CarToast.LENGTH_LONG).show() }
                if (com.fcaronte.aabrowser.phone.CarAlerts.showsCalls()) com.fcaronte.aabrowser.phone.PhoneCalls.start(carContext)
            }

            override fun onPause(owner: LifecycleOwner) {
                isWideResumed = false
                // Il video a schermo intero si ferma in background: si esce e al ritorno ci si rientra (anche se lo
                // schermo intero non era automatico)
                if (customView != null) {
                    fullscreenPending = true
                    hideCustomView()
                }
                com.fcaronte.aabrowser.direct.CarStats.stop("Wide")
                com.fcaronte.aabrowser.phone.CarAlerts.wideToast = null
            }

            override fun onDestroy(owner: LifecycleOwner) {
                isWideResumed = false
                com.fcaronte.aabrowser.direct.CarStats.stop("Wide")
                BtInputRouter.unregister(btTarget)
                VoiceCommandRouter.unregister(VoiceCommandRouter.Target.WIDE, voiceExecutor)
                DrivingState.removeListener(driveStateListener)
                DrivingState.release()
                stopVoiceCommand()
                try {
                    voiceRecognizer?.destroy()
                } catch (_: Exception) {}
                voiceRecognizer = null
                if (activeInstance == this@WideScreen) {
                    activeInstance = null
                }
                handler.removeCallbacks(applyAreaRunnable)
                handler.removeCallbacks(applyAreaSettledRunnable)
                handler.removeCallbacks(startupReapplyRunnable)
                handler.removeCallbacks(surfaceRetry)
                handler.removeCallbacks(presentationCheck)
                virtualApp.shutdown()
                otherApp.shutdown()
                appPair = false
                virtualApp.forcedSplit = false
                otherApp.forcedSplit = false
                releaseVirtualDisplay()
                mediaSessionManager.disconnect()
                try {
                    listOfNotNull(pageA, pageB, webView).distinct().forEach { it.destroy() }
                } catch (_: Exception) {}
                webView = null
                mediaSessionManagerB.disconnect()
            }
        })
    }

    fun navigateToHome() {
        handler.post {
            loadUrl(HomePage.BASE_URL)
        }
    }

    // ------------------------------------------------------------------
    // Template
    // ------------------------------------------------------------------

    override fun onGetTemplate(): Template {
        // Solo Action.PAN standard (senza icona né listener) in entrambe le strip: mantiene
        // lo scorrimento (onScroll) sulla superficie senza disegnare tasti dell'host sopra la pagina.
        val panStrip = ActionStrip.Builder()
            .addAction(Action.PAN)
            .build()

        return NavigationTemplate.Builder()
            .setActionStrip(panStrip)
            .setMapActionStrip(panStrip)
            .build()
    }

    /** Indietro: chiude il video a schermo intero, poi l'app del telefono torna indietro da sola, altrimenti la pagina precedente. */
    internal fun goBack() {
        if (customView != null) {
            hideCustomView()
        } else if (gestureApp() != null) {
            gestureApp()?.back()
        } else {
            webView?.let { if (it.canGoBack()) it.goBack() }
        }
    }

    /** Sito della pagina aperta per lo scudo dell'AdBlock; null sulla home e su CarWeb Media. */
    internal fun currentAdBlockSite(): String? {
        val url = (webView?.url ?: lastUrl)?.takeUnless { it == HOME } ?: return null
        if (url.startsWith(HomePage.BASE_URL) || LocalPlayer.isPlayerUrl(url) || !UrlUtils.isWebUrl(url)) return null
        return AdBlockHost.siteKey(Uri.parse(url).host)
    }

    /** Aggiunge o toglie il sito dalla whitelist dell'AdBlock e ricarica la pagina. */
    internal fun toggleAdBlockForSite() {
        val site = currentAdBlockSite() ?: return
        val disable = !AdBlockHost.isWhitelisted(site)
        if (disable) AdBlockHost.addToWhitelist(site) else AdBlockHost.removeFromWhitelist(site)
        val message = strings.getString(if (disable) R.string.adblock_site_off else R.string.adblock_site_on, site)
        CarToast.makeText(carContext, message, CarToast.LENGTH_SHORT).show()
        refreshDockStates()
        webView?.reload()
    }

    /** Avanti: solo nella pagina (con un video a schermo intero o un'app del telefono davanti non c'è niente da avanzare). */
    internal fun goForward() {
        if (customView != null || gestureApp() != null) return
        webView?.let { if (it.canGoForward()) it.goForward() }
    }

    // ------------------------------------------------------------------
    // Dock: la sidebar, con i tasti scelti dall'utente (SidebarAction)
    // ------------------------------------------------------------------

    /**
     * Schermo diviso acceso o spento, larghezza o lato cambiati (tasto della barra dell'app, Impostazioni): con l'app davanti la
     * pagina si vede accanto a lei (o torna nascosta sotto) e i due pannelli si riadattano.
     */
    internal fun refreshSplit() {
        // Con lo schermo diviso acceso un'app che gira ma è nascosta torna accanto alla pagina (prima restava nascosta finché
        // non si andava su un'altra pagina e la si riapriva)
        if (AppSettings.virtualSplitEnabled.value) virtualApp.reshowIfRunning()
        virtualApp.onSettingsChanged()
        otherApp.onSettingsChanged()
        // Schermo diviso spento (anche dalle Impostazioni): la seconda app non ha più il suo pannello
        if (!virtualApp.isSplit) otherApp.hide()
        setPagesVisibility(if (pagesHidden) View.INVISIBLE else View.VISIBLE)
        applyVisibleArea()
        // La pagina torna visibile con le misure nuove: si ridisegna (dopo essere stata nascosta sotto l'app)
        webView?.post {
            webView?.requestLayout()
            webView?.invalidate()
        }
        updateFocusMark()
        invalidate()
        Log.d(
            TAG,
            "refreshSplit: split=${AppSettings.virtualSplitEnabled.value} appShown=${virtualApp.isShown} " +
                "page=${splitBrowserX[0]}..${splitBrowserX[1]} app=${splitAppX[0]}..${splitAppX[1]} pageVisible=${webView?.visibility == View.VISIBLE}"
        )
    }

    /** All'avvio ricalcola più volte il layout, finché la UI dell'host non si è stabilizzata. */
    private fun scheduleStartupReapply() {
        handler.removeCallbacks(startupReapplyRunnable)
        for (delay in STARTUP_REAPPLY_DELAYS_MS) {
            handler.postDelayed(startupReapplyRunnable, delay)
        }
    }

    // ------------------------------------------------------------------
    // SurfaceCallback
    // ------------------------------------------------------------------

    // Android Auto può rifiutare la richiesta della superficie (visto nel registro appena riavviata l'app: «Could not retrieve
    // host while dispatching call setSurfaceListener»): la libreria lo scrive e basta, e la Wide restava nera finché il
    // processo viveva, perché la sessione resta la stessa. Se la superficie non arriva la si richiede
    private var surfaceReceived = false
    private var surfaceRequests = 0
    private val surfaceRetry: Runnable = Runnable {
        if (surfaceReceived) return@Runnable
        surfaceRequests++
        DiagnosticLog.w(TAG, "asking Android Auto for the drawing surface again ($surfaceRequests)")
        try {
            carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
            invalidate()
        } catch (e: Exception) {
            DiagnosticLog.w(TAG, "surface request failed: ${e.javaClass.simpleName}")
        }
        if (surfaceRequests < SURFACE_REQUESTS) scheduleSurfaceRetry()
    }

    private fun scheduleSurfaceRetry(delayMs: Long = SURFACE_RETRY_MS) {
        handler.removeCallbacks(surfaceRetry)
        handler.postDelayed(surfaceRetry, delayMs)
    }

    /** La Wide torna davanti: se non ha la superficie la richiede. */
    internal fun ensureSurface() {
        if (surfaceReceived || HandlerCompat.hasCallbacks(handler, surfaceRetry)) return
        surfaceRequests = 0
        scheduleSurfaceRetry()
    }

    /**
     * La Wide viene riaperta: la sessione vive quanto il processo, quindi può essere un Android Auto diverso da quello che ha
     * avuto la richiesta (auto vera, poi quello dentro CarWeb: registro del 12/12/2026, Wide nera). La si richiede sempre.
     */
    internal fun renewSurface() {
        surfaceReceived = false
        surfaceRequests = 0
        scheduleSurfaceRetry(SURFACE_RENEW_MS)
    }

    // Con misure o densità diverse dal display di prima il sistema può chiudere la Presentation: resterebbe nero
    private val presentationCheck = Runnable {
        if (surface == null || presentation?.isShowing != false) return@Runnable
        DiagnosticLog.w(TAG, "presentation dismissed after the new surface: rebuilding it")
        createVirtualDisplayAndPresentation()
        applyVisibleArea()
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        // Il tema letto all'avvio a volte è vecchio e Android Auto non sempre avvisa (utente, 13/12/2026): si ricontrolla
        // quando la Wide compare sullo schermo e poco dopo
        handler.post { applyCarTheme("surface") }
        handler.postDelayed({ applyCarTheme("surface +3s") }, THEME_RECHECK_MS)
        surfaceReceived = true
        handler.removeCallbacks(surfaceRetry)
        try {
            AppSettings.init(carContext)
        } catch (e: Exception) {
            Log.e(TAG, "AppSettings init failed", e)
        }
        surface = surfaceContainer.surface
        surfaceWidth = if (surfaceContainer.width > 0) surfaceContainer.width else 800
        surfaceHeight = if (surfaceContainer.height > 0) surfaceContainer.height else 480
        surfaceDensity = if (surfaceContainer.dpi > 0) surfaceContainer.dpi else 160

        Log.d(TAG, "CALLBACK onSurfaceAvailable ${surfaceWidth}x$surfaceHeight dpi=$surfaceDensity")

        // La UI dell'host sta ancora caricando: ricalcolo il resize più volte all'avvio
        scheduleStartupReapply()

        if (virtualDisplay != null && presentation != null && webView != null) {
            try {
                virtualDisplay?.surface = surface
                virtualDisplay?.resize(surfaceWidth, surfaceHeight, surfaceDensity)
                applyVisibleArea()
                handler.removeCallbacks(presentationCheck)
                handler.postDelayed(presentationCheck, PRESENTATION_CHECK_MS)
                return
            } catch (e: Exception) {
                Log.w(TAG, "Failed to swap surface on VirtualDisplay, recreating", e)
            }
        }

        createVirtualDisplayAndPresentation()
        handler.post { applyVisibleArea() }
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        try {
            virtualDisplay?.surface = null
        } catch (_: Exception) {}
        surface = null
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        Log.d(
            TAG,
            "CALLBACK onVisibleAreaChanged $visibleArea (w=${visibleArea.width()} h=${visibleArea.height()}) " +
                    "surface=${surfaceWidth}x$surfaceHeight rightInset=${surfaceWidth - visibleArea.right}"
        )
        this.visibleArea = Rect(visibleArea)

        // NON modificare surfaceWidth/surfaceHeight qui: sono le dimensioni reali della surface
        // e arrivano solo da onSurfaceAvailable. Cambiarle in base alla visible area le "sporca"
        // (crescono ma non tornano mai indietro) e falsa il calcolo degli inset.

        // Debounce: l'host manda più callback intermedi mentre i tasti appaiono/scompaiono.
        handler.removeCallbacks(applyAreaRunnable)
        handler.postDelayed(applyAreaRunnable, VISIBLE_AREA_DEBOUNCE_MS)

        // Secondo passaggio a animazione conclusa, per catturare lo stato finale.
        handler.removeCallbacks(applyAreaSettledRunnable)
        handler.postDelayed(applyAreaSettledRunnable, VISIBLE_AREA_SETTLE_MS)
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        Log.d(
            TAG,
            "CALLBACK onStableAreaChanged $stableArea (w=${stableArea.width()} h=${stableArea.height()}) " +
                    "surface=${surfaceWidth}x$surfaceHeight rightInset=${surfaceWidth - stableArea.right}"
        )
        this.stableArea = Rect(stableArea)

        // L'inset reale dipende anche dalla stable area: ricalcolo con lo stesso debounce
        handler.removeCallbacks(applyAreaRunnable)
        handler.postDelayed(applyAreaRunnable, VISIBLE_AREA_DEBOUNCE_MS)
        handler.removeCallbacks(applyAreaSettledRunnable)
        handler.postDelayed(applyAreaSettledRunnable, VISIBLE_AREA_SETTLE_MS)
    }

    internal fun applyVisibleArea() {
        layoutVisibleArea()
        applyPageFlags()
        navCardListener?.invoke()
    }

    // Come la Wide è mostrata, detto alle pagine di CarWeb (home, Media...): la classe «wide-small» quando l'area è piccola sulla
    // destra (il menu delle app di Android Auto: il collegamento «CarWeb» della home si nasconde) e lo spazio per il tasto
    // dell'host in alto a destra (--host-end), che nello schermo diviso con l'app a destra non serve: il pannello della pagina non
    // arriva fino all'angolo. Si rimette a ogni pagina caricata (force) e quando cambia qualcosa
    internal var pageFlags: String? = null
    internal var lastLayoutLine: String? = null

    internal fun setPagesVisibility(visibility: Int) {
        pageA?.visibility = visibility
        pageB?.visibility = visibility
    }

    // ------------------------------------------------------------------
    // Due pagine web affiancate
    // ------------------------------------------------------------------

    internal fun isDriveLocked(): Boolean = driveLockReference?.isVisible == true

    /** Pagina sotto la copertura in movimento o sotto la tastiera passeggero: niente scorrimento né zoom. */
    internal fun isPageCovered(): Boolean =
        isDriveLocked() || passengerKeyboard?.isVisible == true || qrOverlayReference?.isVisible == true

    override fun onClick(x: Float, y: Float) {
        // In movimento senza la Modalità passeggero la pagina è coperta: i tocchi si fermano
        if (isDriveLocked()) return
        // Sonda dei tocchi (solo guarda: il gesto va avanti come prima)
        if (BuildConfig.DEBUG) WideTouchProbe.hostClick(x, y)
        // Con il salvaschermo acceso il primo tocco lo chiude e basta
        if (saver.userActed()) return

        // La scheda della ricerca scritta con la tastiera Bluetooth: un tocco la chiude
        if (isBtSearchOpen) {
            hideBtSearch()
            return
        }

        // Il codice QR della pagina: un tocco qualsiasi lo chiude
        if (qrOverlayReference?.isVisible == true) {
            hideShareCode()
            return
        }

        passengerKeyboard?.takeIf { it.isVisible }?.let { keyboard ->
            logKeyboardTap("tap")
            keyboard.clearSelection()
            dispatchTouchToOverlay(keyboard.view, MotionEvent.ACTION_DOWN, x, y)
            dispatchTouchToOverlay(keyboard.view, MotionEvent.ACTION_UP, x, y)
            return
        }

        // La scheda della tastiera e del microfono sta sopra a tutto: i tocchi sono suoi (prima, nella zona dell'app, andavano
        // all'app che sta sotto)
        if (isInputPopupVisible) {
            dispatchTouchToOverlay(popupOverlayReference, MotionEvent.ACTION_DOWN, x, y)
            dispatchTouchToOverlay(popupOverlayReference, MotionEvent.ACTION_UP, x, y)
            return
        }

        // Un'app del telefono sullo schermo virtuale: i tocchi sulla sua vista sono suoi (la sua barra, oppure l'app). Quelli
        // sulla sidebar della Wide (fuori dalla vista) restano della sidebar: con l'app aperta Home e gli altri tasti non
        // rispondevano. Nello schermo diviso la vista è solo il pannello dell'app: il resto è della pagina, e dal tocco si sa
        // a quale pannello vanno poi scorrimenti e Indietro. Un video a schermo intero nello schermo diviso riempie solo il
        // pannello del browser (layoutCustomView): l'app resta toccabile, e il resto va al video
        if (handleDockOverflowTap(x, y)) return
        if (handleWideFabTap(x, y)) return

        // Il primo tocco sulla metà non attiva la seleziona soltanto, senza premere niente (utente, 13/12/2026); il mouse ha
        // il puntatore e preme subito
        val otherWasFocused = otherFocused
        pairedAppAt(x, y)?.let {
            if (mouseClicking || otherFocused == otherWasFocused) it.onClick(x, y)
            return
        }

        val onApp = virtualApp.isShown && virtualApp.contains(x, y)
        if (virtualApp.isSplit) {
            val appWasFocused = virtualApp.focusedOnApp
            val onPage = !onApp && inBrowserPanel(x, y)
            if (onApp) virtualApp.setFocus(true) else if (onPage) virtualApp.setFocus(false)
            logSplitTap(x, y, if (onApp) "app" else if (onPage) (if (customView != null) "video" else "page") else "dock")
            if (!mouseClicking && virtualApp.isShown && virtualApp.focusedOnApp != appWasFocused) return
        }
        if (onApp) {
            virtualApp.onClick(x, y)
            return
        }

        // Due pagine affiancate: il tocco rende attiva la pagina sotto il dito (poi scorrimenti, Indietro e dock sono suoi);
        // sull'altra pagina il primo tocco seleziona soltanto
        pagePanelAt(x, y)?.let {
            val selecting = it !== webView
            focusPage(it)
            if (selecting && !mouseClicking) return
        }

        lastTapAt = SystemClock.uptimeMillis()
        webView?.evaluateJavascript("window.__lastTouchX = $x; window.__lastTouchY = $y;", null)

        val fixed = dockVisible
        val rtl = sidebarOnRight
        val sb = sidebarContainerReference

        if (fixed && sb != null && sb.isVisible && sb.width > 0) {
            // Stessi limiti della sidebar disegnata (la WebView parte esattamente dal suo bordo):
            // tolleranza solo verso il bordo dello schermo, mai verso la pagina, altrimenti
            // i tocchi sul sito vicino alla sidebar finiscono su home/indietro/ricerca
            val hitSidebar = if (rtl) {
                x >= sb.left && x <= sb.right + SIDEBAR_OUTER_TOUCH_TOLERANCE_PX
            } else {
                x >= sb.left - SIDEBAR_OUTER_TOUCH_TOLERANCE_PX && x < sb.right
            }

            if (hitSidebar) {
                var bestButton: View? = null
                var minDistance = Float.MAX_VALUE

                // Trova sempre il pulsante più vicino al punto toccato verticalmente
                for (i in 0 until sb.childCount) {
                    val child = sb.getChildAt(i)
                    val childCenterY = (child.top + child.bottom) / 2f
                    val dist = abs(y - childCenterY)
                    if (dist < minDistance) {
                        minDistance = dist
                        bestButton = child
                    }
                }
                // Un tasto spento (lo scudo sulla home) non fa niente: il tocco resta suo, non passa alla pagina
                bestButton?.takeIf { it.isEnabled }?.performClick()
                return
            }
        }

        dispatchTouch(MotionEvent.ACTION_DOWN, x, y)
        dispatchTouch(MotionEvent.ACTION_UP, x, y)
    }

    /** Dove va un tocco nello schermo diviso (solo punto e pannello, mai la pagina): per capire dai log cosa è successo. */
    private fun logSplitTap(x: Float, y: Float, target: String) {
        if (splitTapsLogged >= SPLIT_TAP_LOG_LIMIT) return
        splitTapsLogged++
        Log.d(
            TAG,
            "split tap x=${x.toInt()} y=${y.toInt()} -> $target (focus=${if (virtualApp.focusedOnApp) "app" else "page"}) " +
                "page=${splitBrowserX[0]}..${splitBrowserX[1]} app=${splitAppX[0]}..${splitAppX[1]} surface=${surfaceWidth}x$surfaceHeight"
        )
    }

    override fun onScroll(distanceX: Float, distanceY: Float) {
        if (BuildConfig.DEBUG) WideTouchProbe.hostScroll(distanceX, distanceY)
        if (saver.userActed()) return
        closeDockOverflow()
        if (closeWideFabMenu()) return
        wakeWideFab()
        if (isInputPopupVisible || isPageCovered()) return
        // All'inizio di uno scorrimento si vede chi lo riceve
        val scrollAt = SystemClock.uptimeMillis()
        if (scrollAt - lastScrollEventAt > SCROLL_GESTURE_GAP_MS) updateFocusMark(scrolling = true)
        lastScrollEventAt = scrollAt
        // Nello schermo diviso con un video a schermo intero nel pannello del browser l'app resta usabile: lo scorrimento va a lei
        // se è il pannello attivo (il video non scorre)
        gestureApp()?.let {
            it.onScroll(distanceX, distanceY)
            return
        }
        if (customView != null) return
        val wv = webView ?: return
        // Pagina di un video di YouTube: niente scorrimento nativo, decide lo script (prima le colonne, video in alto)
        if (!isYouTubeWatchPage(wv.url)) wv.scrollBy(distanceX.toInt(), distanceY.toInt())
        // La parte JavaScript una volta per fotogramma con le distanze sommate: Android Auto manda molti
        // onScroll piccoli e ognuno era uno script nella pagina
        pendingScrollX += distanceX
        pendingScrollY += distanceY
        // Riposta anche se l'ultimo è rimasto in coda su una WebView ricreata
        val now = SystemClock.uptimeMillis()
        if (!isScrollFlushPosted || now - scrollFlushPostedAt > SCROLL_FLUSH_STALE_MS) {
            isScrollFlushPosted = true
            scrollFlushPostedAt = now
            wv.postOnAnimation(flushScrollRunnable)
        }
    }

    private fun flushScroll() {
        isScrollFlushPosted = false
        val dx = pendingScrollX.toInt()
        val dy = pendingScrollY.toInt()
        // Il resto sotto il pixel resta per il prossimo fotogramma
        pendingScrollX -= dx
        pendingScrollY -= dy
        if (dx == 0 && dy == 0) return
        webView?.evaluateJavascript(PageGestureScripts.getWideScrollScript(dx, dy), null)
    }

    override fun onFling(velocityX: Float, velocityY: Float) {
        if (BuildConfig.DEBUG) WideTouchProbe.hostFling(velocityX, velocityY)
        if (saver.userActed()) return
        wakeWideFab()
        if (isInputPopupVisible || isPageCovered()) return
        gestureApp()?.let {
            it.onFling(velocityX, velocityY)
            return
        }
        if (customView != null) return
        val wv = webView ?: return
        if (isYouTubeWatchPage(wv.url)) {
            // Come lo scorrimento: il fling nativo sposterebbe la pagina e il video
            val dx = (-velocityX * FLING_SCROLL_SECONDS).toInt()
            val dy = (-velocityY * FLING_SCROLL_SECONDS).toInt()
            wv.evaluateJavascript(PageGestureScripts.getWideScrollScript(dx, dy, smooth = true), null)
        } else {
            wv.flingScroll(-velocityX.toInt(), -velocityY.toInt())
        }
    }

    private fun isYouTubeWatchPage(url: String?): Boolean {
        val uri = url?.let { Uri.parse(it) } ?: return false
        val host = uri.host?.lowercase() ?: return false
        return (host == "youtube.com" || host.endsWith(".youtube.com")) && uri.path == "/watch"
    }

    private var keyboardTapAt = 0L
    private var keyboardTapsLogged = 0

    // Solo il tipo di tocco e il tempo dal precedente (mai la posizione: direbbe cosa si scrive), per capire dai log
    // se la tastiera perde tocchi
    private fun logKeyboardTap(kind: String) {
        if (keyboardTapsLogged >= SPLIT_TAP_LOG_LIMIT) return
        keyboardTapsLogged++
        val now = SystemClock.uptimeMillis()
        Log.d(TAG, "keyboard $kind +${now - keyboardTapAt} ms")
        keyboardTapAt = now
    }

    override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
        if (BuildConfig.DEBUG) WideTouchProbe.hostScale(focusX, focusY, scaleFactor)
        if (saver.userActed()) return
        wakeWideFab()
        // Scrivendo veloce, il secondo di due tocchi ravvicinati arriva dall'host come doppio tocco (un salto di scala):
        // sulla tastiera passeggero è un tasto premuto, scartarlo perdeva la lettera
        if (passengerKeyboard?.isVisible == true && !isDriveLocked()) {
            if (abs(scaleFactor - 1.0f) > 0.35f) {
                logKeyboardTap("double")
                onClick(focusX, focusY)
            }
            return
        }
        // Il pizzico ha la posizione delle dita: nello schermo diviso va al pannello sotto di loro, e quel pannello riceve poi
        // anche scorrimenti e Indietro
        pairedAppAt(focusX, focusY)?.let {
            if (!isPageCovered()) it.onScale(focusX, focusY, scaleFactor)
            return
        }
        val onApp = if (virtualApp.isSplit) {
            virtualApp.contains(focusX, focusY).also { inApp ->
                if (inApp) virtualApp.setFocus(true) else if (inBrowserPanel(focusX, focusY)) virtualApp.setFocus(false)
            }
        } else {
            virtualApp.receivesGestures()
        }
        if (onApp && !isPageCovered()) {
            virtualApp.onScale(focusX, focusY, scaleFactor)
            return
        }
        pagePanelAt(focusX, focusY)?.let { focusPage(it) }
        // Niente zoom sulla home o zoom improvviso (doppio tap to zoom dell'host Android Auto)
        if (isInputPopupVisible || customView != null || isHome() || isPageCovered()) return

        // I doppi tap interpretati dall'host Android Auto inviano scaleFactor fissi o ampi (es. 2.0 o 0.5).
        // Il pinch-to-zoom usa variazioni graduali vicine a 1.0 (es. 0.95 - 1.05).
        if (abs(scaleFactor - 1.0f) > 0.35f) {
            return
        }

        if (scaleFactor in 0.65f..1.35f) {
            try {
                webView?.zoomBy(scaleFactor)
            } catch (_: Exception) {
            }
        }
    }

    internal val isBtSearchOpen: Boolean get() = btSearchSubmit != null

    // ------------------------------------------------------------------
    // VirtualDisplay + Presentation + WebView + Popup
    // ------------------------------------------------------------------

    @SuppressLint("SetJavaScriptEnabled")
    internal fun createVirtualDisplayAndPresentation() {
        val surf = surface ?: return
        if (!surf.isValid) {
            Log.w(TAG, "Surface non valida")
            return
        }
        releaseVirtualDisplay()

        try {
            // Il display della Wide è dell'app e non dipende da Shizuku: la pagina si vede anche senza. Le app del
            // telefono hanno un display proprio (smartphone/VirtualAppSession), che questa schermata mostra in una vista
            val displayManager = carContext.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val vd = displayManager.createVirtualDisplay(
                "AABrowserWideDisplay",
                surfaceWidth,
                surfaceHeight,
                surfaceDensity,
                surf,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
            )
            virtualDisplay = vd

            val display = vd.display
            if (display == null) {
                Log.e(TAG, "VirtualDisplay senza display")
                return
            }

            presentation = object : Presentation(carContext, display) {
                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    val ctx = context

                    val frame = FrameLayout(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        setBackgroundColor("#101010".toColorInt())
                    }
                    backdrop = frame

                    // Popup compatto (tastiera e microfono). Misure in dp: in pixel fissi sugli schermi grandi e
                    // ad alta densità (14") i tasti venivano piccoli. Un tocco fuori dalla scheda lo chiude subito
                    val dp = ctx.resources.displayMetrics.density
                    val popupOverlay = buildInputPopup(ctx, dp)

                    val voiceCard = buildVoiceCard(ctx, dp)

                    val keyboard = WidePassengerKeyboard(ctx, strings)
                    keyboard.onVisibilityChanged = { visible -> closeKeyboardOnBack.isEnabled = visible }
                    passengerKeyboard = keyboard

                    val driveLock = buildDriveLock(ctx, dp)


                    val wv = buildPageWebView(ctx, false, popupOverlay)
                    pageA = wv
                    createSecondPage = {
                        buildPageWebView(ctx, true, popupOverlay).also { second ->
                            frame.addView(
                                second,
                                frame.indexOfChild(wv) + 1,
                                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                            )
                        }
                    }
                    webView = wv

                    // Il dock: i tasti scelti dall'utente (SidebarAction). Misure, posizione e dimensione: layoutSidebar
                    val sidebarContainer = LinearLayout(ctx).apply {
                        orientation = LinearLayout.VERTICAL
                        setBackgroundColor("#1e1e1e".toColorInt())
                        gravity = Gravity.TOP
                    }
                    sidebarContainerReference = sidebarContainer
                    val dockOverflow = buildDockOverflow(ctx)
                    dockOverflowReference = dockOverflow
                    dockMoreButton = buildDockMoreButton(ctx)
                    dockHideButton = buildDockHideButton(ctx)
                    fillDock(sidebarContainer)

                    val qrOverlay = buildQrOverlay(ctx, dp)

                    frame.addView(
                        wv,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    )
                    frame.addView(sidebarContainer, FrameLayout.LayoutParams(sidebarWidthPx(), ViewGroup.LayoutParams.MATCH_PARENT))
                    // L'app del telefono sullo schermo virtuale: sopra pagina e dock, sotto popup, tastiera e copertura
                    frame.addView(virtualApp.install(ctx, sidebarWidthPx()), FrameLayout.LayoutParams(-1, -1))
                    virtualApp.setSidebarVisible(dockVisible)
                    frame.addView(otherApp.install(ctx, sidebarWidthPx()), FrameLayout.LayoutParams(-1, -1))
                    otherApp.setSidebarVisible(dockVisible)
                    // La seconda colonna del dock: sopra l'app del telefono, sotto popup, tastiera e copertura
                    frame.addView(dockOverflow, FrameLayout.LayoutParams(-2, -2))
                    // Tasto rotondo con menu a ventaglio quando la sidebar è nascosta
                    frame.addView(buildWideFabOverlay(ctx), FrameLayout.LayoutParams(-1, -1))
                    applySidebarColors()
                    // Il segno del pannello attivo nello schermo diviso (non prende tocchi)
                    val focusMark = View(ctx).apply {
                        background = android.graphics.drawable.GradientDrawable().apply {
                            setStroke((3 * dp).toInt().coerceAtLeast(4), 0xFF8AB4F8.toInt())
                            cornerRadius = 10 * dp
                        }
                        visibility = View.GONE
                        isClickable = false
                        isFocusable = false
                    }
                    focusMarkReference = focusMark
                    frame.addView(focusMark, FrameLayout.LayoutParams(0, 0))
                    // Il salvaschermo copre pagina e sidebar; sopra restano i riquadri e la copertura in movimento
                    saver.install(ctx).let { frame.addView(it, it.layoutParams) }
                    frame.addView(qrOverlay, FrameLayout.LayoutParams(-1, -1))
                    frame.addView(popupOverlay, FrameLayout.LayoutParams(-1, -1))
                    frame.addView(keyboard.view, FrameLayout.LayoutParams(-1, -1))
                    frame.addView(driveLock, FrameLayout.LayoutParams(-1, -1))
                    // L'ascolto dei comandi vocali resta visibile anche sopra la copertura in movimento
                    frame.addView(voiceCard, FrameLayout.LayoutParams(-1, -2).apply { gravity = Gravity.TOP })
                    // La scheda della ricerca scritta con la tastiera Bluetooth (showBtSearch)
                    val btSearch = buildBtSearch(ctx, dp)
                    frame.addView(btSearch, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                    // La prossima svolta di Maps (stessa scheda della Main), accanto alla sidebar, senza tocchi
                    frame.addView(buildNavCard(ctx, dp), FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
                    // Il puntatore del mouse Bluetooth, sopra a tutto: non prende tocchi, si sposta con translationX/Y
                    val btCursor = BtCursorView(ctx, 24 * dp)
                    btCursorView = btCursor
                    frame.addView(btCursor, FrameLayout.LayoutParams(btCursor.widthPx, btCursor.heightPx, Gravity.TOP or Gravity.LEFT))

                    setContentView(frame)
                    applyVisibleArea()
                    applyDriveLock()
                    loadInitial()
                }
            }

            presentation?.show()
        } catch (e: Exception) {
            Log.e(TAG, "Creazione display/presentation fallita", e)
        }
    }

    // ------------------------------------------------------------------
    // Comandi vocali (tasto microfono, "Ok Google, metti … su CarWeb")
    // ------------------------------------------------------------------

    internal var voiceLastPartial: String? = null

    internal val voiceListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}

        override fun onError(error: Int) {
            // Annullato da noi (secondo tocco sul microfono, Wide chiusa): niente avvisi
            Log.i("WideVoice", "recognizer error $error")
            if (!isVoiceListening) return
            voiceLastPartial?.takeIf { it.isNotBlank() && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) }?.let { text ->
                // Finale vuoto ma il testo si è visto scrivere: vale quello
                voiceLastPartial = null
                isVoiceListening = false
                com.fcaronte.aabrowser.direct.DirectMic.stop()
                hideVoiceCard()
                runVoiceCommand(VoiceCommands.parse(listOf(text)))
                return
            }
            if (com.fcaronte.aabrowser.direct.DirectMic.shouldFallBack(error)) {
                // L'audio dell'auto non ha funzionato: si riprova con il microfono del telefono
                isVoiceListening = false
                toggleVoiceCommand()
                return
            }
            isVoiceListening = false
            com.fcaronte.aabrowser.direct.DirectMic.stop()
            hideVoiceCard()
            val message = when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> R.string.voice_command_mic_permission
                SpeechRecognizer.ERROR_CLIENT -> R.string.voice_command_unavailable
                else -> R.string.voice_command_not_heard
            }
            showVoiceToast(strings.getString(message))
        }

        override fun onResults(results: Bundle?) {
            if (!isVoiceListening) return
            isVoiceListening = false
        com.fcaronte.aabrowser.direct.DirectMic.stop()
            hideVoiceCard()
            var texts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                .filter { it.isNotBlank() }
            if (texts.isEmpty() && !voiceLastPartial.isNullOrBlank()) texts = listOf(voiceLastPartial!!)
            if (texts.isEmpty()) {
                showVoiceToast(strings.getString(R.string.voice_command_not_heard))
            } else {
                runVoiceCommand(VoiceCommands.parse(texts))
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull { it.isNotBlank() }
                ?.let {
                    voiceLastPartial = it
                    voiceDetailReference?.text = it
                    CarMediaService.showVoiceListening(true, it)
                }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    internal fun releaseVirtualDisplay() {
        virtualApp.release()
        otherApp.release()
        mediaSessionManager.disconnect()
        sslPrompts.cancelAll()
        sitePrompts.cancelAll()
        jsDialogScreen?.finish()
        handler.removeCallbacks(hidePopupRunnable)
        handler.removeCallbacks(applyAreaRunnable)
        handler.removeCallbacks(applyAreaSettledRunnable)
        popupOverlayReference = null
        sidebarContainerReference = null
        dockOverflowReference = null
        dockMoreButton = null
        dockHideButton = null
        wideFabOverlay?.removeCallbacks(fadeWideFabLater)
        wideFabOverlay = null
        wideFabScrim = null
        wideFabFanLayer = null
        wideFabButton = null
        wideFabItems = emptyList()
        wideFabMenuOpen = false
        wideFabVisibleState = false
        closeWideFabOnBack.isEnabled = false
        passengerKeyboard = null
        closeKeyboardOnBack.isEnabled = false
        driveLockReference = null
        driveLockCardReference = null
        voiceCardReference = null
        navCardReference = null
        saver.release()
        voiceDetailReference = null
        dockButtons.clear()
        qrOverlayReference = null
        qrImageReference = null
        qrUrlReference = null
        closeQrOnBack.isEnabled = false
        isInputPopupVisible = false

        // Esce dal video a schermo intero prima di distruggere la WebView
        try {
            customViewCallback?.onCustomViewHidden()
        } catch (_: Exception) {
        }
        customView = null
        closeVideoOnBack.isEnabled = false
        customViewCallback = null
        backdrop = null
        focusMarkReference = null
        btCursorView = null
        navCardListener?.let { com.fcaronte.aabrowser.phone.NavCard.unlisten(it) }
        navCardListener = null
        btSearchCard = null
        btSearchTitleView = null
        btSearchLineView = null
        btSearchSubmit = null

        try {
            webView?.url?.let {
                if (it.isNotEmpty()) lastUrl = if (it.startsWith(HomePage.BASE_URL)) HOME else it
            }
            // Tutte e due le pagine se sono affiancate: `webView` è solo quella attiva
            (listOfNotNull(pageA, pageB, webView)).distinct().forEach {
                it.stopLoading()
                it.destroy()
            }
        } catch (e: Exception) {
            Log.w(TAG, "release webView", e)
        }
        webView = null
        pageA = null
        pageB = null
        pairMode = false
        pairSwapped = false
        createSecondPage = null
        mediaSessionManagerB.disconnect()

        try {
            presentation?.dismiss()
        } catch (e: Exception) {
            Log.w(TAG, "release presentation", e)
        }
        presentation = null

        try {
            virtualDisplay?.release()
        } catch (e: Exception) {
            Log.w(TAG, "release virtualDisplay", e)
        }
        virtualDisplay = null
    }
}