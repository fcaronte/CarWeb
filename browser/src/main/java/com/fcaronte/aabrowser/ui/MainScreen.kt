package com.fcaronte.aabrowser.ui

import android.Manifest
import android.app.Activity
import android.os.Process
import android.speech.SpeechRecognizer
import android.webkit.WebView
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardHide
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.fcaronte.aabrowser.saver.SaverScreen
import com.fcaronte.aabrowser.saver.SaverSettings
import com.fcaronte.aabrowser.CarInputManager
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.mediaservice.CarMediaService
import com.fcaronte.aabrowser.model.FavoritesViewModel
import com.fcaronte.aabrowser.model.TabManager
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.settings.TabBarMode
import com.fcaronte.aabrowser.settings.ThemeMode
import com.fcaronte.aabrowser.smartphone.ShizukuManager
import com.fcaronte.aabrowser.smartphone.VirtualApps
import com.fcaronte.aabrowser.smartphone.VirtualSplit
import com.fcaronte.aabrowser.settings.AppLocale
import com.fcaronte.aabrowser.input.BtInput
import com.fcaronte.aabrowser.input.DrivingState
import com.fcaronte.aabrowser.player.IptvSources
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.utils.DiagnosticLog
import com.fcaronte.aabrowser.web.UrlUtils
import com.fcaronte.aabrowser.voice.VoiceCommandRouter
import com.fcaronte.aabrowser.voice.VoiceCommands
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// Richiesta del permesso del microfono dal tasto dei comandi vocali (MainActivity non ne usa il risultato)
private const val VOICE_PERMISSION_REQUEST = 1008

sealed class Screen {
    object Splash : Screen()
    object Dashboard : Screen()
    object Browser : Screen()
    object Settings : Screen()
    object TabManager : Screen()
}

/** Questa composizione è la Main della finestra nascosta della ripresa senza Shizuku (ResumeHost). */
internal val LocalHiddenHost = androidx.compose.runtime.staticCompositionLocalOf { false }

@Composable
fun MainScreen(
    carInputManager: CarInputManager? = null,
    isAutomotive: Boolean = false,
    bringToFront: (() -> Unit)? = null,
    openWide: (() -> Unit)? = null,
    // La Main nascosta della ripresa automatica (ResumeHost): carica solo la scheda da riprendere
    resumeOnly: Boolean = false,
    // Solo sullo schermo della modalità diretta: riporta Android Auto a schermo intero al posto di questa Main
    openHeadUnitFull: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val favoritesViewModel: FavoritesViewModel = viewModel(
        factory = ViewModelProvider.AndroidViewModelFactory.getInstance(
            context.applicationContext as android.app.Application,
        ),
    )

    val favoriteAddedMsg = stringResource(R.string.favorite_added)
    val favoriteNotAllowedMsg = stringResource(R.string.favorite_not_allowed)
    val favoriteUpdatedMsg = stringResource(R.string.favorite_updated)

    var previousScreen by remember { mutableStateOf<Screen>(Screen.Dashboard) }
    var currentScreen by remember {
        mutableStateOf<Screen>(Screen.Dashboard)
    }
    // Un link, un file condiviso o un comando arrivato mentre l'app si apre: la sua scheda resta davanti, niente pagina iniziale
    var commandOpenedPage by remember { mutableStateOf(false) }
    // Le liste da mostrare aprendo le Impostazioni dalle pagine di TV e Radio; solo per quell'apertura
    var settingsLists by remember { mutableStateOf<IptvSources.Section?>(null) }
    LaunchedEffect(currentScreen) {
        if (currentScreen != Screen.Settings) settingsLists = null
    }

    var reloadTrigger by remember { mutableIntStateOf(0) }
    var backTrigger by remember { mutableIntStateOf(0) }
    var forwardTrigger by remember { mutableIntStateOf(0) }

    // Indietro: la pagina precedente della scheda, oppure Indietro dentro l'app se la scheda è un'app del telefono
    // sullo schermo virtuale (indirizzo app://pacchetto)
    val goBack: () -> Unit = {
        val tab = TabManager.activeTab
        if (tab != null && VirtualApps.isAppUrl(tab.url)) VirtualApps.back(tab.id) else backTrigger++
    }

    var isNavVisible by remember { mutableStateOf(true) }
    var isNavMenuOpen by remember { mutableStateOf(false) }
    var lastInteractionTime by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var isKeyboardActiveManual by remember { mutableStateOf(false) }

    val persistentNav by AppSettings.persistentNavigation
    val tabBarMode by AppSettings.tabBarMode

    // Schermo diviso: il browser e l'app del telefono in primo piano uno accanto all'altra (VirtualSplit)
    val splitOn by AppSettings.virtualSplitEnabled
    val splitPercent by AppSettings.virtualSplitFraction
    val splitSide by AppSettings.virtualSplitSide

    // Il dock (la sidebar della Wide) nella Main, se acceso nelle Impostazioni: il tasto rotondo lo apre e lo chiude
    val mainDock by AppSettings.mainDock
    var isDockOpen by remember { mutableStateOf(true) }
    // La barra delle app del telefono nascosta (dal tasto rotondo o dal dock): vale per tutte le schede, come il dock
    var appBarsHidden by remember { mutableStateOf(false) }

    LaunchedEffect(persistentNav) {
        if (persistentNav) {
            isNavVisible = true
        }
    }

    LaunchedEffect(lastInteractionTime, persistentNav, isNavMenuOpen) {
        if (!persistentNav && !isNavMenuOpen) {
            delay(5.seconds)
            isNavVisible = false
        }
    }

    // Polling per rilevare lo stato della tastiera car se lo State non si aggiorna
    LaunchedEffect(Unit) {
        while (true) {
            val active = carInputManager?.isInputActive == true
            if (isKeyboardActiveManual != active) {
                isKeyboardActiveManual = active
            }
            delay(500.milliseconds)
        }
    }

    fun onInteraction(fromPage: Boolean = false) {
        lastInteractionTime = System.currentTimeMillis()
        isNavVisible = true
        if (fromPage) {
            isNavMenuOpen = false
        }
    }

    // Riferimento alla WebView attiva per l'input AA
    var activeWebView by remember { mutableStateOf<WebView?>(null) }
    var isFullScreen by remember { mutableStateOf(false) }

    // View "fantasma" per gestire l'input sulla Dashboard
    var inputHostView by remember { mutableStateOf<android.view.View?>(null) }

    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var showDashboardSearch by remember { mutableStateOf(false) }
    var showBrowserSearch by remember { mutableStateOf(false) }
    val isGlobalSearchActive = showDashboardSearch || showBrowserSearch
    // Ctrl+L di una tastiera Bluetooth (BtInputActivity): ogni richiesta apre la ricerca del browser
    var browserSearchRequest by remember { mutableIntStateOf(0) }

    // Primo indietro sulla home: finché resta il messaggio il prossimo lo gestisce il sistema, che esce dall'app
    var exitArmed by remember { mutableStateOf(false) }
    LaunchedEffect(exitArmed) {
        if (exitArmed) {
            delay(3.seconds)
            exitArmed = false
        }
    }

    val directNotice by com.fcaronte.aabrowser.direct.DirectState.notice
    LaunchedEffect(directNotice) {
        val text = directNotice ?: return@LaunchedEffect
        feedbackMessage = text
        com.fcaronte.aabrowser.direct.DirectState.notice.value = null
    }
    LaunchedEffect(feedbackMessage) {
        val message = feedbackMessage ?: return@LaunchedEffect
        // I messaggi lunghi (es. cosa concedere dal telefono) restano il tempo di leggerli
        delay(if (message.length > 60) 6.seconds else 3.seconds)
        feedbackMessage = null
    }

    // La scheda di una Main che serve solo alla ripresa, fissata a fine avvio: la scheda attiva è condivisa con l'auto, e
    // seguendola un cambio di scheda in auto toglierebbe da qui la pagina che suona
    var resumeTabId by remember { mutableStateOf<String?>(null) }

    var startupDone by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        runMainStartup(
            context,
            MainStartupHost(favoritesViewModel, { commandOpenedPage }, { currentScreen = it }, inCar = isAutomotive),
        )
        resumeTabId = TabManager.activeTab?.id
        startupDone = true
    }

    // Main già aperta che torna davanti mentre suona la Wide: apre il suo specchio (come all'avvio, con la ripresa accesa)
    val mainLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(mainLifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && startupDone && !resumeOnly &&
                !(!isAutomotive && MainResume.phoneForResumeOnly.value) && AppSettings.autoplayMedia.value &&
                com.fcaronte.aabrowser.voice.ResumeGate.mayResume(isAutomotive) && WideMirror.offer()
            ) {
                currentScreen = Screen.Browser
            }
        }
        mainLifecycle.lifecycle.addObserver(observer)
        onDispose { mainLifecycle.lifecycle.removeObserver(observer) }
    }

    // Main già aperta e riportata avanti alla riconnessione (Android Auto): rifà la ripresa automatica
    val resumeTick by MainResume.tick
    LaunchedEffect(resumeTick) {
        if (resumeTick > 0) {
            runMainResume(
                context,
                MainStartupHost(favoritesViewModel, { commandOpenedPage }, { currentScreen = it }, inCar = isAutomotive),
            )
            // La ripresa rifatta può aver scelto un'altra scheda
            resumeTabId = TabManager.activeTab?.id
        }
    }

    // Tasto rapido «Impostazioni» (pressione prolungata sull'icona dell'app): apre le Impostazioni appena pronta,
    // anche con l'app già aperta (il tick cambia a ogni richiesta, pure ripetuta). Solo la Main del telefono, dove si è premuto:
    // le Main sono più d'una e quella in auto se le prendeva lei
    val settingsShortcutTick by MainSettingsShortcut.tick
    LaunchedEffect(settingsShortcutTick) {
        if (!isAutomotive && settingsShortcutTick > 0 && MainSettingsShortcut.consume()) {
            previousScreen = Screen.Dashboard
            currentScreen = Screen.Settings
        }
    }

    val themeMode by AppSettings.themeMode
    val forceTheme by AppSettings.forceTheme
    val forceEnglish by AppSettings.forceEnglish
    val uiScale by AppSettings.uiScale

    // Calcoliamo se l'app è in modalità scura (seguendo l'auto/sistema o il forzato)
    val systemIsDark = isSystemInDarkTheme()
    val isAppDark = when {
        forceTheme -> themeMode == ThemeMode.DARK || themeMode == ThemeMode.AMOLED
        else -> systemIsDark
    }

    // Calcoliamo la densità personalizzata per la scala UI
    val currentDensity = LocalDensity.current
    val customDensity = remember(currentDensity, uiScale) {
        Density(
            density = currentDensity.density * uiScale,
            fontScale = currentDensity.fontScale * uiScale
        )
    }

    // Creiamo un contesto configurato (lingua e tema) per la WebView e i componenti nativi
    val localizedContext = remember(context, forceEnglish, configuration, isAppDark) {
        val config = android.content.res.Configuration(configuration)

        // 1. Gestione Tema (Dark/Light)
        val uiMode = if (isAppDark) {
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        } else {
            android.content.res.Configuration.UI_MODE_NIGHT_NO
        }
        config.uiMode = (config.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or uiMode

        // 2. Lingua dell'app (Forza inglese o lingua per app): in auto la configurazione arriva da Android Auto, con la
        // lingua del telefono
        AppLocale.locales(context)?.let { config.setLocales(it) }

        val localized = context.createConfigurationContext(config)
        localized.setTheme(R.style.AppTheme)
        localized
    }

    // Un'app del telefono sullo schermo virtuale: una scheda come una pagina web (indirizzo app://pacchetto)
    val openVirtualApp: (String) -> Unit = { packageName ->
        if (VirtualApps.isAvailable(context, packageName)) {
            // L'app fissata a fianco è già davanti: sceglierla di nuovo non la sposta nell'altro pannello
            val pinned = TabManager.sideBySidePartnerId()
            if (TabManager.tabs.none { it.id == pinned && VirtualApps.packageOf(it.url) == packageName }) {
                TabManager.openOrSwitchTo(
                    url = VirtualApps.urlFor(packageName),
                    title = VirtualApps.label(context, packageName)
                )
            }
            currentScreen = Screen.Browser
        } else {
            feedbackMessage = localizedContext.getString(R.string.vapp_error_no_app)
        }
    }
    // Android Auto dentro CarWeb, chiesto dalla home: la sua scheda, in QUESTA Main. Prima era una richiesta globale: in modalità
    // diretta la prendeva la Main del telefono, e sullo schermo dell'auto la scheda si apriva restando sulla home
    // Con «a schermo intero» acceso, in modalità diretta, la tessera torna allo schermo intero invece di aprire la scheda
    val openHeadUnit: () -> Unit = {
        if (openHeadUnitFull != null && AppSettings.headUnitAutostart.value) {
            openHeadUnitFull()
        } else {
            TabManager.openOrSwitchTo(url = HeadUnitState.URL, title = "Android Auto")
            currentScreen = Screen.Browser
            android.util.Log.i("HeadUnitTab", "opened: tabs ${TabManager.tabs.size}, active ${TabManager.activeTab?.url == HeadUnitState.URL}, split $splitOn")
        }
    }
    // "Altre App" dalla barra dell'app sullo schermo virtuale: l'elenco delle app, in una scheda
    val openAppsPage: () -> Unit = {
        TabManager.openOrSwitchTo(
            url = "${LocalPlayer.BASE_URL}apps",
            title = localizedContext.getString(R.string.apps_title)
        )
        currentScreen = Screen.Browser
    }
    val closeTabById: (String) -> Unit = { id ->
        val index = TabManager.tabs.indexOfFirst { it.id == id }
        if (index >= 0) {
            TabManager.closeTab(index)
            if (TabManager.tabs.isEmpty()) currentScreen = Screen.Dashboard
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current

    // Comandi vocali: il comando diventa un piano (VoiceCommands, uguale per la Wide, vedi MainVoicePlan) e si esegue con le schede
    fun runVoiceCommand(command: VoiceCommands.Command) = runMainVoiceCommand(
        command,
        MainVoiceHost(
            context = context,
            localizedContext = localizedContext,
            lifecycleOwner = lifecycleOwner,
            favoritesViewModel = favoritesViewModel,
            bringToFront = bringToFront,
            isAutomotive = isAutomotive,
            goBack = goBack,
            onInteraction = { onInteraction() },
            readScreen = { currentScreen },
            writeScreen = { currentScreen = it },
            writeFeedback = { feedbackMessage = it },
            markPageOpened = { commandOpenedPage = true },
            reloadPage = { reloadTrigger++ },
        )
    )

    val currentRunVoiceCommand by rememberUpdatedState<(VoiceCommands.Command) -> Unit> { runVoiceCommand(it) }
    val voiceExecutor = remember { VoiceCommandRouter.Executor { command -> currentRunVoiceCommand(command) } }

    // Il contesto localizzato non risale più all'Activity: Activity e registro dei risultati
    // (selettore di file e cartelle delle pagine) vanno ripassati a parte. Sull'auto non ci sono.
    val activity = LocalActivity.current
    val activityResultRegistryOwner = LocalActivityResultRegistryOwner.current
    val activityLocals = listOfNotNull(
        LocalActivity provides activity,
        LocalHiddenHost provides resumeOnly,
        activityResultRegistryOwner?.let { LocalActivityResultRegistryOwner provides it },
    )
    CompositionLocalProvider(
        LocalContext provides localizedContext,
        LocalDensity provides customDensity,
        *activityLocals.toTypedArray(),
        // Le sidebar seguono lo schermo (in auto Android Auto), non il tema forzato dell'app
        LocalSidebarColors provides com.fcaronte.aabrowser.car.SidebarColors.current(systemIsDark),
    ) {
        AABrowserTheme(themeMode = themeMode) {
            val voiceInput = rememberVoiceCommandInput(
                onResult = { texts -> runVoiceCommand(VoiceCommands.parse(texts)) },
                onError = { code ->
                    feedbackMessage = localizedContext.getString(
                        when (code) {
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> R.string.voice_command_mic_permission
                            SpeechRecognizer.ERROR_CLIENT -> R.string.voice_command_unavailable
                            else -> R.string.voice_command_not_heard
                        }
                    )
                    // Sul telefono si può chiedere subito; in auto il sistema non mostra la richiesta
                    if (code == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS && !isAutomotive) {
                        activity?.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), VOICE_PERMISSION_REQUEST)
                    }
                }
            )
            // Col player di Android Auto attivo il microfono si apre anche col doppio tocco su ⏮ al volante
            val voiceWheelHint = stringResource(R.string.voice_command_hint_wheel)
            val voiceHint = stringResource(R.string.voice_command_hint) +
                    if (AppSettings.mediaPlayerEnabled.value) "\n\n$voiceWheelHint" else ""
            val toggleVoiceCommand: () -> Unit = {
                voiceInput.toggle()
                onInteraction()
            }

            // "Ok Google, metti … su CarWeb Media" e il doppio tocco su ⏮ al volante (microfono): arrivano da
            // CarMediaService finché la Main è aperta
            DisposableEffect(voiceExecutor, voiceInput) {
                VoiceCommandRouter.register(
                    VoiceCommandRouter.Target.MAIN,
                    inCar = isAutomotive,
                    isInForeground = { lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) },
                    executor = voiceExecutor,
                    listen = { if (!voiceInput.isListening) voiceInput.start() }
                )
                onDispose {
                    VoiceCommandRouter.unregister(VoiceCommandRouter.Target.MAIN, voiceExecutor)
                    CarMediaService.showVoiceListening(false)
                }
            }

            // Indietro del telefono: la pagina precedente della scheda, poi la home e da lì l'uscita al secondo tocco.
            // Prima di tutti gli altri: i riquadri aperti rispondono per primi
            val backAgainToExit = stringResource(R.string.back_again_to_exit)
            // Un passo indietro: la pagina precedente della scheda, poi la home; dalle Impostazioni e dalle schede si torna a
            // dov'eravamo. false = si è già alla home, dove il telefono chiede il secondo Indietro per uscire
            val stepBack: () -> Boolean = {
                when (currentScreen) {
                    is Screen.Browser -> {
                        // Un'app del telefono torna indietro da sola; per uscirne ci sono la barra dell'app e le schede
                        if (VirtualApps.isAppUrl(TabManager.activeTab?.url)) goBack()
                        else if (isFullScreen || activeWebView?.canGoBack() == true) backTrigger++
                        else currentScreen = Screen.Dashboard
                        true
                    }
                    is Screen.Settings -> {
                        currentScreen = previousScreen
                        true
                    }
                    is Screen.TabManager -> {
                        currentScreen = if (TabManager.tabs.isEmpty()) Screen.Dashboard else previousScreen
                        true
                    }
                    else -> false
                }
            }
            PhoneBackHandler(enabled = currentScreen != Screen.Splash && !(currentScreen == Screen.Dashboard && exitArmed)) {
                if (!stepBack()) {
                    exitArmed = true
                    feedbackMessage = backAgainToExit
                }
            }

            // Mouse e tastiera Bluetooth del telefono sullo schermo dell'auto (BtInputActivity): i tasti rapidi sono quelli di
            // un browser per computer. Il puntatore e i tasti normali arrivano alla finestra da MainBtTarget
            if (isAutomotive) {
                val currentStepBack by rememberUpdatedState(stepBack)
                val btHomeUrl = stringResource(AppSettings.effectiveSearchEngine.homeUrlRes)
                val currentBtHomeUrl by rememberUpdatedState(btHomeUrl)
                LaunchedEffect(Unit) {
                    BtShortcuts.events.collect { shortcut ->
                        fun otherTab(step: Int) {
                            val count = TabManager.tabs.size
                            if (count > 1) {
                                TabManager.switchTab((TabManager.activeTabIndex + step + count) % count)
                                currentScreen = Screen.Browser
                            }
                        }
                        when (shortcut) {
                            BtInput.Shortcut.BACK -> currentStepBack()
                            BtInput.Shortcut.FORWARD -> if (currentScreen == Screen.Browser) forwardTrigger++
                            BtInput.Shortcut.RELOAD -> if (currentScreen == Screen.Browser) reloadTrigger++
                            BtInput.Shortcut.HOME -> currentScreen = Screen.Dashboard
                            BtInput.Shortcut.SEARCH -> when (currentScreen) {
                                is Screen.Dashboard -> showDashboardSearch = true
                                is Screen.Browser -> browserSearchRequest++
                                else -> Unit
                            }
                            BtInput.Shortcut.NEXT_TAB -> otherTab(1)
                            BtInput.Shortcut.PREVIOUS_TAB -> otherTab(-1)
                            BtInput.Shortcut.CLOSE_TAB -> if (TabManager.activeTabIndex >= 0) {
                                TabManager.closeTab(TabManager.activeTabIndex)
                                if (TabManager.tabs.isEmpty()) currentScreen = Screen.Dashboard
                            }
                            BtInput.Shortcut.NEW_TAB ->
                                if (AppSettings.openDashboardOnNewTab.value) currentScreen = Screen.Dashboard
                                else {
                                    TabManager.addTab(currentBtHomeUrl)
                                    currentScreen = Screen.Browser
                                }
                        }
                    }
                }
            }

            // Nella finestrella (PiP) la schermata è solo il video: nessuno spazio per barre di sistema, schede o sidebar
            // (Samsung dà l'altezza della barra di stato anche lì: il video finiva più in basso, tagliato)
            val inPip = !isAutomotive && PhonePip.active.value
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (inPip) Modifier else Modifier.statusBarsPadding().navigationBarsPadding())
                    .then(if (isAutomotive) Modifier.padding(bottom = AppSettings.carBottomMarginEffective.dp) else Modifier)
                    .saverTouches()
                    .pointerInput(isNavMenuOpen) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent(PointerEventPass.Initial)
                                if (!isNavMenuOpen) {
                                    onInteraction(fromPage = true)
                                }
                            }
                        }
                    }
            ) {
                if (currentScreen == Screen.Splash) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Default.Language,
                                contentDescription = null,
                                modifier = Modifier.size(64.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                        }
                    }
                }

                // View invisibile (EditText) per gestire l'input nativo AA
                AndroidView(
                    factory = { ctx ->
                        android.widget.EditText(ctx).apply {
                            layoutParams = android.view.ViewGroup.LayoutParams(1, 1)
                            background = null
                            setTextColor(android.graphics.Color.TRANSPARENT)
                            setCursorVisible(true)
                            inputType =
                                android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_FILTER
                            imeOptions =
                                android.view.inputmethod.EditorInfo.IME_ACTION_DONE or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI

                            addTextChangedListener(object : android.text.TextWatcher {
                                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                                override fun afterTextChanged(s: android.text.Editable?) {
                                    if (tag != "internal_update") {
                                        carInputManager?.let { manager ->
                                            if (manager.isImeUpdating) return
                                            val newText = s?.toString() ?: ""
                                            manager.updateState(newText, selectionStart, selectionEnd)
                                        }
                                    }
                                }
                            })
                        }
                    },
                    update = { editText ->
                        inputHostView = editText
                        carInputManager?.let { manager ->
                            val text = manager.getCurrentText()
                            val start = manager.getSelectionStart()
                            val end = manager.getSelectionEnd()
                            if (editText.tag != "internal_update" && !manager.isImeUpdating) {
                                if (editText.text.toString() != text) {
                                    editText.tag = "internal_update"
                                    editText.setText(text)
                                    try { editText.setSelection(start.coerceIn(0, text.length), end.coerceIn(0, text.length)) } catch (_: Exception) {}
                                    editText.tag = null
                                } else if (editText.selectionStart != start || editText.selectionEnd != end) {
                                    try { editText.setSelection(start.coerceIn(0, text.length), end.coerceIn(0, text.length)) } catch (_: Exception) {}
                                }
                            }
                        }
                    },
                    modifier = Modifier.size(1.dp),
                )

                // Gestione globale delle schede (sempre in composizione per il background play)
                val activeTab = TabManager.activeTab
                val searchEngine by AppSettings.searchEngine
                val isBrowserVisible = currentScreen == Screen.Browser
                val tabBarHiddenByUser by TabBarToggle.hidden
                val isTabBarVisible = !tabBarHiddenByUser && when (tabBarMode) {
                    TabBarMode.OFF -> false
                    TabBarMode.ALWAYS_ON -> !isFullScreen
                }

                // Lo spazio della barra delle schede, tolto a ogni scheda (non al contenitore). Anche un'app del telefono se lo
                // riprende quando la barra si nasconde da sola: il suo display cambia misura (utente, 13/12/2026)
                val webTopPadding = if (isTabBarVisible && isBrowserVisible) 48.dp else 0.dp
                val appTopPadding = if (isTabBarVisible) 48.dp else 0.dp

                // Il dock aperto prende il suo spazio sul bordo di inizio: la pagina e le app non finiscono sotto i tasti
                val dockPadding = if (mainDock && isDockOpen && isBrowserVisible && !isFullScreen) MAIN_DOCK_WIDTH else 0.dp

                // Schermo diviso (VirtualSplit): con un'app del telefono scelta e lo schermo diviso acceso, l'app sta nel suo
                // pannello e il browser (l'ultima scheda web usata) nell'altro. Senza schermo diviso tutto com'era
                val activeIsApp = VirtualApps.isAppUrl(activeTab?.url)
                var lastWebTabId by remember { mutableStateOf<String?>(null) }
                var lastAppTabId by remember { mutableStateOf<String?>(null) }
                // Due app affiancate chiedono un display virtuale per ciascuna: solo con Shizuku (col mirroring lo schermo è uno)
                var shizukuReady by remember { mutableStateOf(ShizukuManager.status(context) == ShizukuManager.Status.READY) }
                DisposableEffect(Unit) {
                    val remove = ShizukuManager.registerListeners(
                        onPermissionResult = { _, _ -> shizukuReady = ShizukuManager.status(context) == ShizukuManager.Status.READY },
                        onBinderReceived = { shizukuReady = ShizukuManager.status(context) == ShizukuManager.Status.READY }
                    )
                    onDispose(remove)
                }
                LaunchedEffect(activeTab?.id, activeIsApp) {
                    if (activeTab == null) return@LaunchedEffect
                    if (!activeIsApp) {
                        lastWebTabId = activeTab.id
                        return@LaunchedEffect
                    }
                    // Con lo schermo diviso la prima app resta nel suo pannello: questa va nell'altro, al posto del browser
                    val first = TabManager.tabs.firstOrNull { it.id == lastAppTabId && it.id != activeTab.id }
                    if (splitOn && shizukuReady && !TabManager.isSideBySideOn() && first != null && VirtualApps.isAppUrl(first.url) &&
                        VirtualSplit.canPair(VirtualApps.packageOf(activeTab.url), VirtualApps.packageOf(first.url), true)
                    ) {
                        TabManager.pinSideBySide(first.id)
                    }
                    lastAppTabId = activeTab.id
                }
                // Aprire un'app sostituisce due pagine web affiancate, non si aggiunge a loro (utente, 06/12/2026: "se apro
                // un'app Shizuku con split view, deve sostituirsi a quella che avevo aperto di YouTube"): l'affiancamento
                // web+web si spegne per sempre (non solo nascosto finché si guarda l'app), così tornando a una pagina web
                // non resuscita la vecchia coppia. Se invece la scheda fissata è un'app resta: le due app stanno affiancate
                LaunchedEffect(activeIsApp) {
                    val pinned = TabManager.sideBySidePartnerId()
                    if (activeIsApp && TabManager.tabs.any { it.id == pinned && !VirtualApps.isAppUrl(it.url) }) TabManager.clearSideBySide()
                }
                // L'app dello schermo diviso: la scheda scelta se è un'app, altrimenti l'ultima app usata finché la sua scheda c'è:
                // lo schermo diviso resta cambiando scheda (utente, 15/11/2026: «dovrebbe essere persistente»; prima l'app si
                // staccava e tornava solo riscegliendo la sua scheda)
                // Due schede affiancate («Affianca»): pagine o app; hanno la precedenza sullo schermo diviso app + browser
                val pairPartner = if (isBrowserVisible) {
                    TabManager.sideBySidePartnerId()?.let { id -> TabManager.tabs.firstOrNull { it.id == id } }
                } else null
                val pairPartnerId = pairPartner?.id?.takeIf {
                    VirtualSplit.canPair(VirtualApps.packageOf(activeTab?.url), VirtualApps.packageOf(pairPartner.url), shizukuReady)
                }
                val pairMode = pairPartnerId != null
                val splitAppId = if (!pairMode && splitOn && isBrowserVisible) {
                    if (activeIsApp) activeTab?.id
                    else TabManager.tabs.firstOrNull { it.id == lastAppTabId && VirtualApps.isAppUrl(it.url) }?.id
                } else null
                val splitActive = splitAppId != null
                // L'app di cui il tasto rotondo (o il dock) mostra e nasconde la barra: quella accanto al browser, o quella attiva
                val appBarTabId = splitAppId ?: if (activeIsApp) activeTab?.id else null
                // Il browser accanto all'app: la scheda web scelta, o con l'app scelta l'ultima scheda web usata
                val companionId = if (pairMode) pairPartnerId else if (!splitActive) null else if (!activeIsApp) activeTab?.id else {
                    (TabManager.tabs.firstOrNull { it.id == lastWebTabId && !VirtualApps.isAppUrl(it.url) }
                        ?: TabManager.tabs.firstOrNull { !VirtualApps.isAppUrl(it.url) })?.id
                }
                // Nessuna pagina da mostrare accanto all'app: si apre la pagina iniziale in una scheda in secondo piano
                LaunchedEffect(splitActive, companionId) {
                    if (splitActive && companionId == null) {
                        TabManager.addTab(url = localizedContext.getString(AppSettings.effectiveSearchEngine.homeUrlRes), setActive = false)
                    }
                }
                // Larghezza dei pannelli: quella del contenitore (senza il dock) divisa dal rapporto scelto
                var tabsWidthPx by remember { mutableIntStateOf(0) }
                // La larghezza che la pagina aveva prima della finestrella (PhonePip)
                var widthBeforePip by remember { mutableIntStateOf(0) }
                val tabsDensity = LocalDensity.current
                val splitRegion = (with(tabsDensity) { tabsWidthPx.toDp() } - dockPadding).coerceAtLeast(0.dp)
                // Mai più stretto della barra dell'app (44 dp) più 240 dp, dentro il massimo: in una finestra stretta il 30% non basta
                val splitAppWidth = maxOf(
                    splitRegion * (VirtualSplit.clampPercent(splitPercent) / 100f),
                    minOf((44 + VirtualSplit.MIN_DISPLAY_DP).dp, splitRegion * (VirtualSplit.MAX_PERCENT / 100f))
                )
                val splitWebWidth = splitRegion - splitAppWidth

                // Il primo tasto della barra di un'app: con due schede affiancate si esce dallo schermo diviso e resta questa
                fun toggleAppSplit(tabId: String, paired: Boolean, on: Boolean) {
                    if (!paired) return AppSettings.setVirtualSplitEnabled(context, !on)
                    TabManager.clearSideBySide()
                    TabManager.switchTab(TabManager.tabs.indexOfFirst { it.id == tabId })
                    AppSettings.setVirtualSplitEnabled(context, false)
                }

                // Due schede affiancate: la scelta diventa quella fissa e la fissa diventa quella scelta
                val swapPair: () -> Unit = {
                    val active = TabManager.activeTab
                    val pinned = TabManager.tabs.indexOfFirst { it.id == pairPartnerId }
                    if (active != null && pinned >= 0) {
                        TabManager.pinSideBySide(active.id)
                        TabManager.switchTab(pinned)
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged {
                            tabsWidthPx = it.width
                            if (!PhonePip.active.value) widthBeforePip = it.width
                        }
                        .graphicsLayer(alpha = if (isBrowserVisible) 1f else 0.01f)
                        .zIndex(if (isBrowserVisible) 1f else -1f)
                ) {
                    // La scheda accanto all'app sta sopra le altre scheda in secondo piano e sotto quella scelta: le altre
                    // pagine, a tutto schermo, non devono coprirla
                    val sortedTabs = TabManager.tabs.sortedBy {
                        when (it.id) {
                            activeTab?.id -> 2
                            companionId, splitAppId -> 1
                            else -> 0
                        }
                    }
                    // Una Main aperta solo per la ripresa crea la sola pagina che le serve: le schede sono condivise e
                    // ogni schermata caricava anche tutte le altre (rallentamenti con il precaricamento)
                    val onlyResumeTab = resumeOnly || (!isAutomotive && MainResume.phoneForResumeOnly.value)
                    sortedTabs.forEach { tab ->
                        if (onlyResumeTab && tab.id != resumeTabId) return@forEach
                        val isTabActive = activeTab?.id == tab.id
                        // Il browser dello schermo diviso si vede e si usa come una scheda scelta (riproduzione, schermata); l'app
                        // dello schermo diviso resta davanti e toccabile anche se la scheda scelta è un'altra
                        val isCompanion = tab.id == companionId
                        val isSplitApp = tab.id == splitAppId
                        val interactive = isTabActive || isCompanion || isSplitApp
                        androidx.compose.runtime.key(tab.id) { // Se qui forzo il ricaricamneto immediato della pagina web al cambio giorno notte si blocca la musica in riproduzione
                            val virtualApp = VirtualApps.packageOf(tab.url)
                            val pairTop = if (virtualApp != null) appTopPadding else webTopPadding
                            val tabModifier = when {
                                // La pagina resta larga com'era (la WebView non cambia scala), rimpicciolita nella finestra
                                inPip && widthBeforePip > 0 && isTabActive -> Modifier
                                    .fillMaxSize()
                                    .wrapContentSize(Alignment.TopStart, unbounded = true)
                                    .size(
                                        with(tabsDensity) { widthBeforePip.toDp() },
                                        with(tabsDensity) { (widthBeforePip / PhonePip.aspect).toDp() }
                                    )
                                    .graphicsLayer {
                                        val scale = tabsWidthPx.toFloat() / widthBeforePip
                                        scaleX = scale
                                        scaleY = scale
                                        transformOrigin = TransformOrigin(0f, 0f)
                                    }

                                // Due pagine affiancate: la compagna prende il posto che avrebbe l'app (percentuale e lato
                                // delle Impostazioni, VirtualSplit), la scheda attiva il resto
                                pairMode && isTabActive ->
                                    if (splitSide == VirtualSplit.Side.RIGHT) {
                                        Modifier.fillMaxSize().padding(start = dockPadding, end = splitAppWidth, top = pairTop)
                                    } else {
                                        Modifier.fillMaxSize().padding(start = dockPadding + splitAppWidth, top = pairTop)
                                    }

                                pairMode && isCompanion ->
                                    if (splitSide == VirtualSplit.Side.RIGHT) {
                                        Modifier.fillMaxSize().padding(start = dockPadding + splitWebWidth, top = pairTop)
                                    } else {
                                        Modifier.fillMaxSize().padding(start = dockPadding, end = splitWebWidth, top = pairTop)
                                    }

                                splitActive && virtualApp != null && isSplitApp ->
                                    if (splitSide == VirtualSplit.Side.RIGHT) {
                                        Modifier.fillMaxSize().padding(start = dockPadding + splitWebWidth, top = appTopPadding)
                                    } else {
                                        Modifier.fillMaxSize().padding(start = dockPadding, end = splitWebWidth, top = appTopPadding)
                                    }

                                isCompanion ->
                                    if (splitSide == VirtualSplit.Side.RIGHT) {
                                        Modifier.fillMaxSize().padding(start = dockPadding, end = splitAppWidth, top = webTopPadding)
                                    } else {
                                        Modifier.fillMaxSize().padding(start = dockPadding + splitAppWidth, top = webTopPadding)
                                    }

                                else -> Modifier
                                    .fillMaxSize()
                                    .padding(start = dockPadding, top = if (virtualApp != null) appTopPadding else webTopPadding)
                            }
                            Box(modifier = tabModifier) {
                                if (virtualApp == HeadUnitState.PACKAGE) {
                                    HeadUnitTab(
                                        context = localizedContext,
                                        split = (splitActive && isSplitApp) || pairMode,
                                        sidebarVisible = !appBarsHidden,
                                        kiosk = false,
                                        onPhone = !isAutomotive,
                                        onToggleSplit = { toggleAppSplit(tab.id, pairMode, splitOn) },
                                        onClose = {
                                            HeadUnitState.stopIfStartedByUs(context)
                                            closeTabById(tab.id)
                                        }
                                    )
                                } else if (virtualApp != null) {
                                    VirtualAppTab(
                                        tabId = tab.id,
                                        packageName = virtualApp,
                                        isActive = (isTabActive || isSplitApp || (pairMode && isCompanion)) && isBrowserVisible,
                                        inCar = isAutomotive,
                                        onOpenApps = openAppsPage,
                                        onClose = { closeTabById(tab.id) },
                                        onShowFeedback = { if (isTabActive || isSplitApp || (pairMode && isCompanion)) feedbackMessage = it },
                                        split = (splitActive && isSplitApp) || pairMode,
                                        // Stretta solo nel pannello laterale: con due schede affiancate, quella fissata
                                        narrow = (splitActive && isSplitApp) || (pairMode && isCompanion),
                                        sidebarVisible = !appBarsHidden,
                                        onToggleSplit = { toggleAppSplit(tab.id, pairMode, splitOn) },
                                        onSwap = if (pairMode && activeIsApp && VirtualApps.isAppUrl(pairPartner?.url)) swapPair else null
                                    )
                                } else BrowserScreen(
                                    tabId = tab.id,
                                    url = tab.url,
                                    reloadTrigger = if (isTabActive) reloadTrigger else 0,
                                    backTrigger = if (isTabActive) backTrigger else 0,
                                    forwardTrigger = if (isTabActive) forwardTrigger else 0,
                                    carInputManager = carInputManager,
                                    desktopModeOverride = tab.desktopModeOverride,
                                    mobileZoomOverride = tab.mobileZoomOverride,
                                    desktopZoomOverride = tab.desktopZoomOverride,
                                    isTabActive = interactive,
                                    isScreenVisible = isBrowserVisible,
                                    isGlobalSearchActive = isGlobalSearchActive,
                                    isAppDarkOverride = isAppDark, // <--- Passato correttamente alla WebView
                                    mainDockMode = mainDock,
                                    mainDockVisible = isDockOpen,
                                    onToggleMainDock = {
                                        isDockOpen = !isDockOpen
                                        appBarsHidden = !isDockOpen
                                        DiagnosticLog.i("MainDock", "fullscreen toggle open=$isDockOpen")
                                    },
                                    onPageFinished = { newUrl ->
                                        TabManager.updateTabUrl(tab.id, newUrl)
                                        if (isTabActive) AppSettings.setLastUrl(context, newUrl)
                                    },
                                    // Con due pagine affiancate la pagina da controllare (Indietro, ricarica) è solo quella attiva
                                    onWebViewCreated = { if (if (pairMode) isTabActive else interactive) activeWebView = it },
                                    onFullScreenChange = { if (isTabActive) isFullScreen = it },
                                    onShowFeedback = { if (interactive) feedbackMessage = it },
                                    onOpenMediaLists = { section ->
                                        settingsLists = section
                                        previousScreen = Screen.Browser
                                        currentScreen = Screen.Settings
                                    },
                                    onOpenVirtualApp = openVirtualApp
                                )
                                if (!interactive || !isBrowserVisible) {
                                    Box(modifier = Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Transparent).pointerInput(Unit) {})
                                }
                            }
                        }
                    }
                }

                when (currentScreen) {
                    is Screen.Splash -> {}

                    is Screen.Dashboard -> {
                        DashboardScreen(
                            onDevice = !isAutomotive,
                            currentWebView = activeWebView,
                            carInputManager = carInputManager,
                            inputHostView = inputHostView,
                            onSiteSelected = { url, desktop, mobileZoom, desktopZoom ->
                                currentScreen = Screen.Browser
                            },
                            onOpenTabManager = {
                                previousScreen = Screen.Dashboard
                                currentScreen = Screen.TabManager
                            },
                            onOpenSettings = {
                                previousScreen = Screen.Dashboard
                                currentScreen = Screen.Settings
                            },
                            onOpenSearch = { showDashboardSearch = true },
                            onVoiceCommand = toggleVoiceCommand,
                            onOpenWide = openWide,
                            onShowFeedback = { feedbackMessage = it },
                            onVirtualAppSelected = openVirtualApp,
                            onOpenAndroidAuto = openHeadUnit,
                            onOpenNowPlaying = { pkg ->
                                if (pkg == context.packageName) {
                                    // Una pagina di CarWeb: la scheda che ha il player (altrimenti l'ultima aperta)
                                    val key = com.fcaronte.aabrowser.mediaservice.MediaFocusManager.activeTabKey()
                                    val index = TabManager.tabs.indexOfFirst { it.id == key }
                                    if (index >= 0) TabManager.switchTab(index)
                                    currentScreen = Screen.Browser
                                } else if (pkg.isNotEmpty()) {
                                    // Un'app del telefono: sullo schermo dell'auto con Shizuku, come dalla pagina Altre App
                                    openVirtualApp(pkg)
                                }
                            }
                        )

                        if (showDashboardSearch) {
                            val baseUrl = stringResource(searchEngine.baseUrlRes)
                            SearchOverlay(
                                onSearch = { query ->
                                    val targetUrl = UrlUtils.normalizeInput(query, baseUrl)
                                    TabManager.addTab(url = targetUrl, title = query, setActive = true)
                                    currentScreen = Screen.Browser
                                    showDashboardSearch = false
                                },
                                onDismiss = { showDashboardSearch = false },
                                carInputManager = carInputManager,
                                inputView = inputHostView,
                            )
                        }
                    }

                    // Nella finestrella (picture-in-picture) ci dev'essere solo il video: niente barre né tasti
                    is Screen.Browser -> if (isAutomotive || !PhonePip.active.value) {
                        Box(modifier = Modifier.fillMaxSize().zIndex(10f)) {
                            val homeUrlRes = stringResource(AppSettings.effectiveSearchEngine.homeUrlRes)
                            val baseUrlRes = stringResource(AppSettings.effectiveSearchEngine.baseUrlRes)

                            val siteToggles = rememberSiteToggles(
                                activeTab = activeTab,
                                showFeedback = { feedbackMessage = it },
                                reloadPage = { reloadTrigger++ },
                                onInteraction = { onInteraction() },
                            )
                            val adBlockOff = siteToggles.adBlockOff
                            val toggleAdBlock = siteToggles.toggleAdBlock
                            val desktopModeOn = siteToggles.desktopModeOn
                            val toggleDesktopMode = siteToggles.toggleDesktopMode

                            if (isTabBarVisible) {
                                PersistentTabBar(
                                    modifier = Modifier.align(Alignment.TopCenter),
                                    onTabSelected = { index ->
                                        TabManager.switchTab(index)
                                        onInteraction()
                                    },
                                    onCloseTab = { index ->
                                        // Il player viene azzerato dalla scheda chiusa, solo se era sua.
                                        // Se era quella attiva si passa alla scheda alla sua sinistra (TabManager)
                                        TabManager.closeTab(index)
                                        if (TabManager.tabs.isEmpty()) {
                                            currentScreen = Screen.Dashboard
                                        }
                                        onInteraction()
                                    },
                                    onAddTab = {
                                        if (AppSettings.openDashboardOnNewTab.value) {
                                            currentScreen = Screen.Dashboard
                                        } else {
                                            TabManager.addTab(homeUrlRes)
                                        }
                                        onInteraction()
                                    },
                                    onGoBack = {
                                        goBack()
                                        onInteraction()
                                    },
                                    onGoForward = {
                                        forwardTrigger++
                                        onInteraction()
                                    },
                                    adBlockOff = adBlockOff,
                                    onToggleAdBlock = toggleAdBlock,
                                    desktopModeOn = desktopModeOn,
                                    onToggleDesktopMode = toggleDesktopMode,
                                    isVoiceListening = voiceInput.isListening,
                                    onVoiceCommand = toggleVoiceCommand
                                )
                            }

                            NavigationOverlay(
                                currentUrl = activeTab?.url ?: "",
                                searchRequest = browserSearchRequest,
                                onGoBack = {
                                    goBack()
                                    onInteraction()
                                },
                                onGoForward = {
                                    forwardTrigger++
                                    onInteraction()
                                },
                                onGoHome = {
                                    currentScreen = Screen.Dashboard
                                    onInteraction()
                                },
                                onReload = {
                                    reloadTrigger++
                                    onInteraction()
                                },
                                adBlockOff = adBlockOff,
                                onToggleAdBlock = toggleAdBlock,
                                desktopModeOn = desktopModeOn,
                                onToggleDesktopMode = toggleDesktopMode,
                                onOpenSettings = {
                                    previousScreen = Screen.Browser
                                    currentScreen = Screen.Settings
                                    onInteraction()
                                },
                                onOpenTabManager = {
                                    previousScreen = Screen.Browser
                                    currentScreen = Screen.TabManager
                                    onInteraction()
                                },
                                onSearch = { query ->
                                    val targetUrl = UrlUtils.normalizeInput(query, baseUrlRes)
                                    TabManager.addTab(url = targetUrl, title = query, setActive = true)
                                    currentScreen = Screen.Browser
                                    onInteraction()
                                },
                                onVoiceCommand = toggleVoiceCommand,
                                onAddToFavorites = {
                                    TabManager.activeTab?.let { activeTab ->
                                        // Le pagine di CarWeb (Media, TV, Radio, Podcast, Altre App) e le app del telefono hanno già il
                                        // loro posto: la stella non le aggiunge (faceva doppioni)
                                        val added = favoritesViewModel.addFavorite(
                                            name = activeTab.title,
                                            url = activeTab.url,
                                            faviconUrl = activeTab.faviconUrl,
                                            isDesktopMode = activeTab.desktopModeOverride,
                                            mobileZoom = activeTab.mobileZoomOverride,
                                            desktopZoom = activeTab.desktopZoomOverride
                                        )
                                        feedbackMessage = if (added) favoriteAddedMsg else favoriteNotAllowedMsg
                                    }
                                    onInteraction()
                                },
                                carInputManager = carInputManager,
                                webView = activeWebView ?: (inputHostView as? WebView),
                                isVisible = isNavVisible,
                                showMenu = isNavMenuOpen,
                                onShowMenuChange = {
                                    isNavMenuOpen = it
                                    com.fcaronte.aabrowser.input.InactivityTracker.isMenuOpen = it
                                    onInteraction()
                                },
                                onInteraction = { onInteraction(fromPage = false) },
                                dockMode = mainDock,
                                dockOpen = isDockOpen,
                                onDockToggle = {
                                    // Il tasto rotondo mostra e nasconde insieme il dock e le barre delle app, anche di quelle non davanti
                                    isDockOpen = !isDockOpen
                                    appBarsHidden = !isDockOpen
                                    DiagnosticLog.i("MainDock", "dock open=$isDockOpen app bars hidden=$appBarsHidden tabs=${TabManager.tabs.size}")
                                },
                                appBarVisible = appBarTabId?.let { !appBarsHidden },
                                onSwapPages = if (pairMode && !activeIsApp && !VirtualApps.isAppUrl(pairPartner?.url)) swapPair else null,
                                onPairPages = {
                                    if (TabManager.isSideBySideOn()) {
                                        TabManager.clearSideBySide()
                                    } else {
                                        val active = TabManager.activeTab
                                        val app = appBarTabId
                                        if (app != null && shizukuReady) {
                                            // L'app davanti resta fissata nel suo pannello; accanto si sceglie in Altre App
                                            TabManager.pinSideBySide(app)
                                            openAppsPage()
                                        } else if (active != null) {
                                            // La pagina aperta resta fissata a fianco; nello spazio libero si apre una scheda
                                            // nuova sulla home, da cui scegliere (e poi navigare liberamente) il secondo sito
                                            TabManager.pinSideBySide(active.id)
                                            TabManager.addTab(url = homeUrlRes, setActive = true)
                                        }
                                    }
                                    onInteraction()
                                },
                                onDisableDock = { AppSettings.setMainDock(context, false) },
                                onEnableDock = {
                                    AppSettings.setMainDock(context, true)
                                    isDockOpen = true
                                    appBarsHidden = false
                                },
                                onToggleAppBar = {
                                    appBarsHidden = !appBarsHidden
                                    DiagnosticLog.i("MainDock", "app bar only: hidden=$appBarsHidden tabs=${TabManager.tabs.size}")
                                },
                                onExit = {
                                    // Con la modalità diretta «Esci» riporta l'autoradio alla sua schermata, senza chiudere il collegamento
                                    if (com.fcaronte.aabrowser.direct.DirectState.leave()) return@NavigationOverlay
                                    // Se il server l'ha acceso CarWeb aspetta che si spenga: il servizio di Shizuku muore con il processo
                                    HeadUnitState.afterServerStop(
                                        context,
                                        onWait = { feedbackMessage = localizedContext.getString(R.string.headunit_server_stopping) }
                                    ) {
                                        try {
                                            val activity = context as? Activity
                                            activity?.finishAndRemoveTask()
                                            Process.killProcess(Process.myPid())
                                        } catch (_: Exception) { (context as? Activity)?.finish() }
                                    }
                                }
                            )
                        }
                    }

                    is Screen.Settings -> {
                        // La pagina https://player.local/settings, la stessa della Wide: un solo menu per le due app
                        SettingsWebScreen(
                            focus = settingsLists,
                            onBack = { currentScreen = previousScreen },
                            onShowFeedback = { feedbackMessage = it },
                            isCarMode = isAutomotive,
                            carInputManager = carInputManager
                        )
                    }

                    is Screen.TabManager -> {
                        val homeUrlRes = stringResource(AppSettings.effectiveSearchEngine.homeUrlRes)
                        TabManagerScreen(
                            onTabSelected = { index ->
                                TabManager.switchTab(index)
                                currentScreen = Screen.Browser
                            },
                            onSideBySide = { index ->
                                TabManager.toggleSideBySide(index)
                                currentScreen = Screen.Browser
                            },
                            onCloseTab = { index -> TabManager.closeTab(index) },
                            onAddTab = {
                                if (AppSettings.openDashboardOnNewTab.value) {
                                    currentScreen = Screen.Dashboard
                                } else {
                                    TabManager.addTab(homeUrlRes)
                                    currentScreen = Screen.Browser
                                }
                            },
                            onBack = {
                                currentScreen = if (TabManager.tabs.isEmpty()) Screen.Dashboard else previousScreen
                            },
                        )
                    }
                }

                // Il salvaschermo parte da solo solo sugli schermi dell'auto (sul telefono solo con «Prova» delle Impostazioni):
                // sotto la copertura in movimento, le chiamate e i messaggi
                run {
                    val tabUrl = TabManager.activeTab?.url
                    val appOnScreen = VirtualApps.isAppUrl(tabUrl) || tabUrl == HeadUnitState.URL || TabManager.isSideBySideOn() ||
                            (AppSettings.virtualSplitEnabled.value && TabManager.tabs.any { VirtualApps.isAppUrl(it.url) })
                    ScreenSaverOverlay(
                        automatic = isAutomotive && !resumeOnly,
                        onDevice = !isAutomotive && !resumeOnly,
                        blocked = (currentScreen != Screen.Dashboard && currentScreen != Screen.Browser) ||
                                (currentScreen != Screen.Dashboard && SaverSettings.homeOnly(context, SaverScreen.MAIN)) ||
                                (currentScreen == Screen.Browser && (isFullScreen || appOnScreen)) ||
                                voiceInput.isListening || isKeyboardActiveManual ||
                                (DrivingState.moving.value == true && !AppSettings.passengerMode.value),
                        page = { activeWebView.takeIf { currentScreen == Screen.Browser } },
                        // Un comando che apre qualcosa (voce, condivisione, il volante) lo chiude
                        opened = currentScreen to tabUrl,
                        modifier = Modifier.zIndex(94.5f),
                    )
                }

                // In movimento, senza la Modalità passeggero, sullo schermo dell'auto l'app resta coperta (se l'auto si
                // muove lo dice Android Auto). Sopra restano solo i messaggi e l'ascolto dei comandi vocali
                val drivingMoving by DrivingState.moving
                val passengerMode by AppSettings.passengerMode
                if (isAutomotive && drivingMoving == true && !passengerMode) {
                    DriveLockCover(modifier = Modifier.zIndex(97f))
                }

                // Novità della versione, la prima volta dopo un aggiornamento: sul telefono un riquadro, in auto una scheda.
                // Una volta sola per tutta l'app: chi le ha lette sul telefono non le rivede in auto
                WhatsNewHost(inCar = isAutomotive)

                // Feedback visivo
                AnimatedVisibility(
                    visible = feedbackMessage != null && (isAutomotive || !PhonePip.active.value),
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp).zIndex(99f),
                ) {
                    Card(
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.inverseSurface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
                    ) {
                        Text(
                            text = feedbackMessage ?: "",
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }

                // Comando vocale in ascolto: quello che si sta capendo, altrimenti qualche esempio
                if (voiceInput.isListening) {
                    Box(modifier = Modifier.fillMaxSize().zIndex(98f)) {
                        VoiceListeningPopup(
                            onDismiss = { voiceInput.cancel() },
                            text = voiceInput.partialText ?: voiceHint
                        )
                    }
                }

                // La chiamata (in arrivo, in corso o appena fatta) sullo schermo dell'auto: senza, in auto non si vede niente
                // In modalità diretta sempre; con Android Auto solo se l'utente ha acceso gli avvisi (CarAlerts)
                val directScreen = isAutomotive && com.fcaronte.aabrowser.direct.DirectState.active.value
                val androidAutoScreen = isAutomotive && !directScreen
                val banner = com.fcaronte.aabrowser.phone.MessageStore.banner.value
                if (directScreen || (androidAutoScreen && com.fcaronte.aabrowser.phone.CarAlerts.showsCalls())) {
                    LaunchedEffect(Unit) { com.fcaronte.aabrowser.phone.PhoneCalls.start(context) }
                    CallOverlay(context = localizedContext, modifier = Modifier.zIndex(100f))
                }
                if (directScreen) VoiceDialogOverlay(context = localizedContext, modifier = Modifier.zIndex(100f))
                if (directScreen ||
                    (androidAutoScreen && banner != null && com.fcaronte.aabrowser.phone.CarAlerts.showsMessage(banner.handledByAndroidAuto))
                ) {
                    MessageBannerOverlay(
                        context = localizedContext,
                        onOpen = {
                            TabManager.openOrSwitchTo(
                                url = LocalPlayer.BASE_URL + "messages",
                                title = localizedContext.getString(R.string.phone_messages)
                            )
                            currentScreen = Screen.Browser
                        },
                        onRead = { who -> com.fcaronte.aabrowser.phone.PhoneVoice.run(context, VoiceCommands.PhoneAction.READ_FROM, who) {} },
                        modifier = Modifier.zIndex(95f).align(Alignment.BottomCenter)
                    )
                }
                // La prossima svolta di Maps (scelta nelle Impostazioni: di serie solo in modalità diretta, vicino alla svolta)
                if (directScreen || androidAutoScreen) NavCardOverlay(Modifier.zIndex(95f).padding(start = dockPadding))
                // Nella home c'è già l'orologio grande
                if (directScreen && currentScreen !is Screen.Dashboard) ClockOverlay(AppSettings.directClock.value, Modifier.zIndex(94f))

                // Il puntatore del mouse Bluetooth del telefono (BtInputActivity), solo sullo schermo dell'auto
                if (isAutomotive) BtCursorOverlay(modifier = Modifier.zIndex(101f))

                // Tasto Emergenza Globale (permette di chiudere la tastiera AA forzatamente)
                if (isKeyboardActiveManual) {
                    FloatingActionButton(
                        onClick = {
                            carInputManager?.stopInput()
                            activeWebView?.evaluateJavascript("(function(){ if(document.activeElement) document.activeElement.blur(); })();", null)
                        },
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        shape = CircleShape,
                        modifier = Modifier.align(Alignment.TopEnd).padding(16.dp).size(64.dp).zIndex(100f),
                    ) {
                        Icon(Icons.Default.KeyboardHide, null, modifier = Modifier.size(32.dp))
                    }
                }
            }
        }
    }
}
