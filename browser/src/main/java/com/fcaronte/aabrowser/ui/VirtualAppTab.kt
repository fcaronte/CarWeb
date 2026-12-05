package com.fcaronte.aabrowser.ui

import android.annotation.SuppressLint
import android.graphics.SurfaceTexture
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.VerticalSplit
import androidx.compose.material.icons.filled.Window
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.smartphone.BlackFrame
import com.fcaronte.aabrowser.smartphone.ScreenMirror
import com.fcaronte.aabrowser.smartphone.ScreenMirrorAccessibilityService
import com.fcaronte.aabrowser.smartphone.ScreenMirrorDimOverlay
import com.fcaronte.aabrowser.smartphone.MirrorTouchTracker
import com.fcaronte.aabrowser.smartphone.ShizukuManager
import com.fcaronte.aabrowser.smartphone.VirtualAppSession
import com.fcaronte.aabrowser.smartphone.VirtualApps
import com.fcaronte.aabrowser.smartphone.VirtualScreenPower
import com.fcaronte.aabrowser.smartphone.VirtualSplit

/**
 * Una scheda della Main con un'app del telefono sul suo display virtuale (indirizzo `app://pacchetto`): sta nella barra delle
 * schede come una pagina web. Il display disegna in una TextureView e i tocchi sulla vista vanno all'app così come sono.
 * Una TextureView e non una SurfaceView: disegna dentro la finestra come ogni altra vista, quindi funziona anche nella
 * finestra proiettata sull'auto e sotto gli strati trasparenti di Compose (una SurfaceView sull'auto restava vuota).
 *
 * La barra laterale (schermo diviso, indietro, altre app, tastiera, chiudi) sta sempre accanto all'app e non ne copre mai un
 * pezzo (non c'è più la barra sopra l'app); in alto a destra un tasto la mostra o la nasconde. Il primo tasto della barra
 * accende lo schermo diviso (VirtualSplit): la scheda occupa solo il suo pannello, il browser sta nell'altro (MainScreen), e il
 * display dell'app è sempre in verticale (con meno densità, perché l'app veda la larghezza di un telefono). Con la scheda non
 * scelta la superficie si toglie e il display resta fermo, l'app continua a girare (audio compreso). I tocchi della vista
 * vanno all'app rifatti puliti (RawTouch).
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun VirtualAppTab(
    tabId: String,
    packageName: String,
    isActive: Boolean,
    inCar: Boolean,
    onOpenApps: () -> Unit,
    onClose: () -> Unit,
    onShowFeedback: (String) -> Unit,
    // Schermo diviso: la scheda sta in un pannello stretto e il primo tasto della barra lo spegne (o lo accende)
    split: Boolean = false,
    onToggleSplit: () -> Unit = {},
    // La barra si mostra e si nasconde dal tasto rotondo (menu a ventaglio) o dal dock della Main, non da un tasto suo
    sidebarVisible: Boolean = true,
) {
    val context = LocalContext.current

    // Senza Shizuku: mirroring invece del display virtuale per app (richiesta dell'utente, 29/11/2026 — stessa
    // scheda e stessa barra laterale di sempre, non una pagina a parte). Osservato, non letto una volta sola: Shizuku
    // può avviarsi o avere il permesso mentre la scheda è già aperta
    var shizukuReady by remember { mutableStateOf(ShizukuManager.status(context) == ShizukuManager.Status.READY) }
    DisposableEffect(Unit) {
        val remove = ShizukuManager.registerListeners(
            onPermissionResult = { _, _ -> shizukuReady = ShizukuManager.status(context) == ShizukuManager.Status.READY },
            onBinderReceived = { shizukuReady = ShizukuManager.status(context) == ShizukuManager.Status.READY }
        )
        onDispose(remove)
    }
    if (!shizukuReady) {
        MirrorAppContent(
            packageName = packageName,
            isActive = isActive,
            onOpenApps = onOpenApps,
            onClose = onClose,
            onShowFeedback = onShowFeedback,
            split = split,
            onToggleSplit = onToggleSplit,
            sidebarVisible = sidebarVisible,
        )
        return
    }

    // In modalità diretta una disconnessione e riconnessione ricreano da zero tutta la Presentation/composizione
    // (DirectProjection.release()/show(): un'app in pausa non ha chiuso niente). Senza questo, `remember` perdeva la
    // sessione e la scheda doveva rilanciare l'app su un nuovo display a ogni riconnessione (segnalato dall'utente,
    // 04/12/2026). Se la sessione di questa scheda è ancora registrata (non chiusa davvero, vedi sotto) la si riusa
    val session = remember(tabId) {
        VirtualApps.sessionOf(tabId)?.takeIf { it.packageName == packageName } ?: VirtualAppSession(context, packageName, inCar)
    }
    // Prima di ogni attach (cambio di misure compreso): nel pannello la densità si limita (VirtualAppSession.attach)
    SideEffect { session.splitMode = split }
    // La barra delle schede nascosta a mano vale solo mentre si usa quest'app: uscendo dall'app (altra scheda, home, app chiusa)
    // la barra torna
    androidx.compose.runtime.LaunchedEffect(isActive) {
        if (!isActive) TabBarToggle.hidden.value = false
    }
    DisposableEffect(tabId) {
        onDispose { TabBarToggle.hidden.value = false }
    }
    DisposableEffect(session) {
        VirtualApps.register(tabId, session)
        onDispose {
            // Se la scheda c'è ancora in TabManager non è stata chiusa dall'utente (tasto Chiudi, barra delle schede,
            // Indietro…): questo dispose viene dalla composizione ricreata da zero (modalità diretta, vedi sopra), non
            // da una chiusura vera. La sessione resta registrata e viva: la prossima composizione la ritrova con lo
            // stesso tabId e riattacca la superficie al display esistente invece di rilanciare l'app da capo. Chiusa
            // davvero, si chiude qui come sempre.
            if (com.fcaronte.aabrowser.model.TabManager.tabs.none { it.id == tabId }) {
                VirtualApps.unregister(tabId, session)
                session.close()
            }
        }
    }

    // Shizuku acceso o permesso dato mentre si guarda l'errore: riprova da solo
    DisposableEffect(session) {
        val remove = ShizukuManager.registerListeners(
            onPermissionResult = { _, _ -> session.retry() },
            onBinderReceived = { session.retry() }
        )
        onDispose(remove)
    }

    val texture = remember(session) { TextureInfo() }
    val density = LocalConfiguration.current.densityDpi
    val currentDensity by rememberUpdatedState(density)
    val active by rememberUpdatedState(isActive)

    val listener = remember(session) {
        object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                texture.surface?.release()
                val surface = Surface(surfaceTexture)
                texture.surface = surface
                texture.width = width
                texture.height = height
                if (active) session.attach(surface, width, height, currentDensity)
            }

            override fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                texture.width = width
                texture.height = height
                texture.surface?.let { if (active) session.attach(it, width, height, currentDensity) }
            }

            override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                session.detach()
                texture.surface?.release()
                texture.surface = null
                texture.view = null
                return true
            }

            override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) {}
        }
    }

    // La scheda torna scelta: l'app si porta davanti (se si era chiusa riparte); non scelta: il display si ferma
    LaunchedEffect(isActive) {
        val current = texture.surface
        if (isActive) {
            if (current != null && current.isValid) {
                session.attach(current, texture.width, texture.height, currentDensity)
                session.bringToFront()
            }
        } else {
            session.detach()
        }
    }

    val noField = stringResource(R.string.vapp_keyboard_no_field)
    val oldAndroid = stringResource(R.string.vapp_keyboard_old)
    val keyboardError = stringResource(R.string.vapp_keyboard_error, "")
    val toggleKeyboard: () -> Unit = {
        session.toggleKeyboard { result ->
            when {
                result == "no field" -> onShowFeedback(noField)
                result == "old android" -> onShowFeedback(oldAndroid)
                result.startsWith("error") -> onShowFeedback(keyboardError.trimEnd() + " " + result.removePrefix("error: "))
            }
        }
    }

    // Un'app che resta tutta nera (banche, Poste: finestre protette): lo si dice, altrimenti l'utente vede solo nero e non
    // capisce. La sessione guarda cosa disegna la vista e avvisa solo se il nero dura
    val blackNotice = stringResource(R.string.vapp_black_notice)
    val feedback by rememberUpdatedState(onShowFeedback)
    val sampler = remember(session) { BlackFrame.Sampler() }
    DisposableEffect(session) {
        session.onNotice = { notice ->
            if (notice == VirtualAppSession.Notice.LOOKS_BLACK) feedback(blackNotice)
        }
        session.frameProbe = { sampler.sample(texture.view) }
        onDispose {
            session.onNotice = null
            session.frameProbe = null
        }
    }

    // La barra sta sempre accanto all'app: il display si restringe, niente è coperto
    val sidebar: @Composable (Modifier) -> Unit = { modifier ->
        VirtualAppSidebar(
            modifier = modifier,
            split = split,
            onToggleSplit = onToggleSplit,
            onBack = { session.key(android.view.KeyEvent.KEYCODE_BACK) },
            onHome = { session.openHome() },
            onApps = onOpenApps,
            onKeyboard = toggleKeyboard,
            onClose = onClose,
            // Solo se la barra delle schede esiste (impostazione): il tasto la nasconde o la mostra
            onToggleTabBar = if (com.fcaronte.aabrowser.settings.AppSettings.tabBarMode.value != com.fcaronte.aabrowser.settings.TabBarMode.OFF) {
                { TabBarToggle.hidden.value = !TabBarToggle.hidden.value }
            } else null,
            tabBarHidden = TabBarToggle.hidden.value,
            // Solo in questa scheda (il display virtuale di Shizuku: la schermata di attesa non esiste nel
            // mirroring, che non la usa): rimette lo standby da subito, senza aspettare lo spegnimento automatico
            // né chiudere e riaprire l'app (VirtualScreenPower.requestStandby ignora il tocco se non serve)
            onStandby = { VirtualScreenPower.requestStandby() }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            if (sidebarVisible) sidebar(Modifier.fillMaxHeight())

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                // Nello schermo diviso il display è sempre in verticale (VirtualSplit.displayWidth): un pannello già stretto lo
                // riempie, uno largo (50% di un'auto molto larga) lascia bande nere ai lati. Intero, riempie tutta la vista
                val density = LocalDensity.current
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val displayWidth = if (split) {
                        with(density) { VirtualSplit.displayWidth(constraints.maxWidth, constraints.maxHeight).toDp() }
                    } else {
                        maxWidth
                    }
                    AndroidView(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .width(displayWidth)
                            .fillMaxHeight(),
                        factory = { ctx ->
                            TextureView(ctx).apply {
                                texture.view = this
                                surfaceTextureListener = listener
                                // Il display ha le misure della vista: le coordinate del tocco sono già quelle dell'app
                                setOnTouchListener { _, event ->
                                    // Un tocco sull'auto con il telefono spento (tasto di blocco) lo riaccende
                                    if (event.actionMasked == MotionEvent.ACTION_DOWN) VirtualScreenPower.touchOnCar()
                                    session.touchRaw(event)
                                    true
                                }
                            }
                        }
                    )
                }

                VirtualAppStatus(session = session, onClose = onClose, inCar = inCar)

                // Il telefono dorme (tasto di blocco): il display è fermo e l'auto resta nera. Lo si dice, e un tocco lo riaccende
                if (VirtualScreenPower.asleep) {
                    Text(
                        text = stringResource(R.string.vapp_phone_asleep),
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 72.dp)
                            .background(Color(0xCC000000), RoundedCornerShape(12.dp))
                            .padding(horizontal = 20.dp, vertical = 14.dp)
                    )
                }
            }
        }
    }
}

/**
 * Senza Shizuku: la stessa scheda, con lo stesso aspetto e la stessa barra laterale (più ruota e luminosità), ma
 * mostra il mirroring di tutto lo schermo del telefono invece di un'app sola sul suo display virtuale (richiesta
 * dell'utente, 29/11/2026: riusare l'elenco e la barra che già esistono, non farne di nuovi). Il consenso per il
 * mirroring si chiede (o si riusa, se una sessione diretta ce l'ha già) appena la scheda appare.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
private fun MirrorAppContent(
    packageName: String,
    isActive: Boolean,
    onOpenApps: () -> Unit,
    onClose: () -> Unit,
    onShowFeedback: (String) -> Unit,
    split: Boolean,
    onToggleSplit: () -> Unit,
    sidebarVisible: Boolean,
) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(com.fcaronte.aabrowser.direct.ProjectionAudio.isActive()) }
    // Verticale o orizzontale, mai i 4 giri (richiesta dell'utente, 29/11/2026): a schermo intero parte orizzontale,
    // nel pannello dello schermo diviso verticale (come un telefono), e il tasto della barra li scambia a mano
    var rotation by remember { mutableIntStateOf(if (split) Surface.ROTATION_0 else Surface.ROTATION_90) }
    var brightnessDimmed by remember { mutableStateOf(false) }
    // Forza il riempimento del pannello invece delle proporzioni vere del telefono (utente, 06/12/2026: un video a
    // schermo intero sullo smartphone con proporzioni diverse da quelle dell'auto lascia bordi neri): spento di
    // serie (le proporzioni vere restano il comportamento giusto per il resto dell'interfaccia del telefono)
    var stretchForced by remember { mutableStateOf(false) }
    // L'avviso "solo visione" (senza il permesso di accessibilità) sparisce da solo dopo qualche secondo invece di
    // restare per sempre (richiesta dell'utente, 06/12/2026: "mi sta bene che esca... ma poi deve andare via la
    // scritta altrimenti rompe le scatole"): senza accessibilità `isRunning()` non diventa mai vero da solo, quindi
    // serve un timer a parte, non legato allo stato del servizio
    var viewOnlyNoticeDismissed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(6000)
        viewOnlyNoticeDismissed = true
    }

    LaunchedEffect(Unit) {
        // L'app va aperta per davvero sul telefono (il mirroring specchia tutto lo schermo, non una sola app): senza,
        // lo schermo del telefono resta su CarWeb stessa e si vede CarWeb dentro CarWeb, spesso nero (segnalato
        // dall'utente, 29/11/2026). "Home" (tasto Home della barra) non ha un'app da aprire: resta quello che c'era
        if (packageName != VirtualApps.HOME) ScreenMirror.launchAppOnPhone(context, packageName)
        ScreenMirror.requestMirroring(context)
        // Il consenso è un'attività di sistema a parte: nessun modo diretto di saperlo finito da qui, si controlla
        while (!granted) {
            kotlinx.coroutines.delay(300)
            granted = com.fcaronte.aabrowser.direct.ProjectionAudio.isActive()
        }
        // L'oscuramento automatico (pannello 4) esisteva ma non partiva mai da nessuna parte: la luminosità scendeva
        // solo col tasto a mano, mai da sola (segnalato dall'utente, 29/11/2026). Niente senza il permesso
        // "Visualizza sopra altre app" (controllato dentro `start`); chiamarla di nuovo con la finestra già aperta non fa niente
        ScreenMirrorDimOverlay.start(context)
    }

    // Schermo diviso acceso o spento (anche all'apertura, con quello iniziale): orizzontale a schermo intero,
    // verticale nel pannello (richiesta dell'utente, 29/11/2026: «quando avvio le app si ruotano orizzontali se sono
    // a schermo intero, se schiaccio il tasto per andare [nel pannello, a destra di serie] me le deve rimettere in
    // verticale»). `forceRotation` ridimensiona anche il display del mirroring già creato, sulle misure vere del
    // telefono nel nuovo orientamento. Solo dopo il consenso (`granted`): ruotare il telefono VERO mentre la finestra
    // di sistema del consenso è ancora in attesa di risposta la fa ricreare, e il consenso viene chiesto una seconda
    // volta anche se l'utente l'ha già dato (segnalato dall'utente, 06/12/2026: "mi chiede di dare il consenso anche
    // se lo do non compare l'app... ricompare un'altra richiesta di mirroring"). Rieseguito anche quando `granted`
    // diventa vero, per applicare la rotazione di partenza appena il consenso arriva
    LaunchedEffect(split, granted) {
        if (!granted) return@LaunchedEffect
        rotation = if (split) Surface.ROTATION_0 else Surface.ROTATION_90
        ScreenMirror.forceRotation(context, rotation)
    }

    // La scheda che chiude non ferma il mirroring per tutti (richiesta dell'utente, 29/11/2026: il permesso dato
    // una volta deve bastare per le app aperte dopo): la vista stacca solo la sua superficie quando sparisce
    // (onSurfaceTextureDestroyed), il display condiviso resta finché non lo si ferma per davvero dalla notifica
    // («Ferma il mirroring»). Luminosità e rotazione automatica del telefono, se questa scheda le aveva cambiate,
    // tornano com'erano quando si smette di usare quest'app (richiesta dell'utente, 29/11/2026)
    DisposableEffect(Unit) {
        onDispose {
            ScreenMirror.restoreBrightness(context)
            ScreenMirror.restoreRotation(context)
            // Si torna alla home del telefono chiudendo la scheda (richiesta dell'utente, 29/11/2026): senza, l'app
            // resta davanti sul telefono anche se in auto non la si guarda più
            ScreenMirrorAccessibilityService.home()
        }
    }

    // Indietro, Home e Recenti passano dall'Accessibilità di Android (`ScreenMirrorAccessibilityService`): senza il
    // permesso dato a mano nelle Impostazioni di Accessibilità non fanno nulla, in silenzio (segnalato dall'utente,
    // 06/12/2026: "sono i tasti home recenti ecc che non stanno funzionando"). Un avviso al tocco lo dice, invece di
    // lasciare il tasto muto
    val needsAccessibilityNotice = stringResource(R.string.vapp_mirror_nav_needs_accessibility)
    val navAction: (() -> Unit) -> Unit = { action ->
        if (ScreenMirrorAccessibilityService.isRunning()) action() else onShowFeedback(needsAccessibilityNotice)
    }
    val sidebar: @Composable (Modifier) -> Unit = { modifier ->
        VirtualAppSidebar(
            modifier = modifier,
            split = split,
            onToggleSplit = onToggleSplit,
            onBack = { navAction { ScreenMirrorAccessibilityService.back() } },
            onHome = { navAction { ScreenMirrorAccessibilityService.home() } },
            onRecents = { navAction { ScreenMirrorAccessibilityService.recents() } },
            onApps = onOpenApps,
            onClose = onClose,
            onRotate = {
                rotation = if (rotation == Surface.ROTATION_90) Surface.ROTATION_0 else Surface.ROTATION_90
                // Mai prima del consenso: la barra è visibile anche in attesa, ma ruotare il telefono mentre la
                // finestra di sistema del consenso aspetta risposta la fa ricreare (vedi sopra, LaunchedEffect(split, granted))
                if (granted) ScreenMirror.forceRotation(context, rotation)
            },
            onBrightness = {
                brightnessDimmed = !brightnessDimmed
                if (granted) {
                    if (brightnessDimmed) ScreenMirror.setBrightnessPercent(context, MIRROR_DIM_PERCENT) else ScreenMirror.restoreBrightness(context)
                }
            },
            onToggleStretch = { stretchForced = !stretchForced },
            stretchForced = stretchForced,
        )
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Row(modifier = Modifier.fillMaxSize()) {
            if (sidebarVisible) sidebar(Modifier.fillMaxHeight())

            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                if (!granted) {
                    // La richiesta di consenso si apre sullo schermo VERO del telefono (mai su questo, lo schermo
                    // dell'auto: in modalità diretta è un display nostro, Android rifiuta di aprirci sopra un'altra
                    // attività), quindi qui non si vede nulla finché l'utente non risponde sul telefono
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(color = Color.White)
                        Text(
                            text = stringResource(R.string.vapp_mirror_waiting_consent),
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 16.dp, start = 32.dp, end = 32.dp),
                        )
                    }
                } else {
                    val density = LocalDensity.current
                    // L'aspetto della vista segue sempre quello vero del telefono, mai solo "riempi tutto": da sola
                    // (fillMaxSize) la TextureView allunga il contenuto in modo diverso sui due assi quando il pannello
                    // (stretto, nello schermo diviso) non ha le proporzioni del telefono, e il bordo di quell'allungamento
                    // è la causa più probabile del tocco scostato segnalato dall'utente (29/11/2026) nel pannello
                    // verticale. Centrata (Alignment.Center), bande nere sui lati o sopra/sotto se il pannello non ha
                    // esattamente le stesse proporzioni
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val (targetW, targetH, targetDpi) = ScreenMirror.mirrorSizeFor(context, rotation)
                            ?: Triple(
                                context.resources.displayMetrics.widthPixels,
                                context.resources.displayMetrics.heightPixels,
                                context.resources.displayMetrics.densityDpi,
                            )
                        val boxWidthPx = with(density) { maxWidth.toPx() }
                        val boxHeightPx = with(density) { maxHeight.toPx() }
                        val scale = if (targetW > 0 && targetH > 0 && boxWidthPx > 0 && boxHeightPx > 0) {
                            minOf(boxWidthPx / targetW, boxHeightPx / targetH)
                        } else 1f
                        val renderedWidth = with(density) { (targetW * scale).toDp() }
                        val renderedHeight = with(density) { (targetH * scale).toDp() }
                        // Il display CONDIVISO manda i fotogrammi nelle proporzioni vere del telefono finché non
                        // gli si chiede altro: senza questo, «Forza lo stretch» cambiava solo le misure della
                        // `TextureView` e l'immagine restava proporzionata (spazio nero spostato, non sparito:
                        // segnalato dall'utente, 07/12/2026, sia qui che nella Wide, stesso meccanismo condiviso)
                        LaunchedEffect(stretchForced, boxWidthPx, boxHeightPx, targetW, targetH, targetDpi) {
                            if (stretchForced && boxWidthPx > 0 && boxHeightPx > 0) {
                                ScreenMirror.resizeMirror(boxWidthPx.toInt(), boxHeightPx.toInt(), targetDpi)
                            } else {
                                ScreenMirror.resizeMirror(targetW, targetH, targetDpi)
                            }
                        }
                        // «Forza lo stretch» (tasto della barra): riempie tutto il pannello invece delle proporzioni
                        // vere del telefono, a costo di deformare l'immagine — utile quando un video a schermo intero
                        // sullo smartphone lascia bordi neri per via delle proporzioni diverse dell'auto. Il tocco
                        // resta corretto comunque (sotto, `phonePoint` scala sempre sulle misure vere della vista)
                        val textureModifier = if (stretchForced) {
                            Modifier.fillMaxSize()
                        } else {
                            Modifier.align(Alignment.Center).width(renderedWidth).height(renderedHeight)
                        }
                        AndroidView(
                            modifier = textureModifier,
                            factory = { ctx ->
                            TextureView(ctx).apply {
                                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                                        // Mai le misure del contesto di qui (`context.resources.displayMetrics`): in auto la
                                        // Main gira sul SUO display virtuale (quello del video o quello della proiezione di
                                        // Android Auto classico), quindi sarebbero le misure di QUELLO schermo, non del
                                        // telefono — causa vera del tocco "scalibrato" segnalato dall'utente (29/11/2026):
                                        // il mirroring veniva creato e il tocco mappato sulle misure dell'auto
                                        val (w, h, dpi) = ScreenMirror.mirrorSizeFor(context, rotation)
                                            ?: Triple(
                                                context.resources.displayMetrics.widthPixels,
                                                context.resources.displayMetrics.heightPixels,
                                                context.resources.displayMetrics.densityDpi,
                                            )
                                        ScreenMirror.attachMirror(Surface(texture), w, h, dpi)
                                    }

                                    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {}

                                    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                                        // Solo stacca la superficie: il display virtuale condiviso resta (si può creare una
                                        // volta sola) e riprende da sé se un'altra scheda lo usa (cambio scheda, rotazione)
                                        ScreenMirror.detachMirror()
                                        return true
                                    }

                                    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}
                                }
                                // Tap, trascinamento o pizzico a due dita, in diretta durante il movimento
                                // (MirrorTouchTracker + ScreenMirrorAccessibilityService.moveFingers, che continua lo
                                // stesso gesto con GestureDescription.continueStroke): mai più una riga dritta rifatta
                                // al rilascio con una durata indovinata, che non seguiva un trascinamento lento (il
                                // tocco-e-trascina di Maps per lo zoom, segnalato dall'utente, 29/11/2026) né il
                                // pizzico (due dita viste una alla volta, mai insieme).
                                val tracker = MirrorTouchTracker(android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat())
                                var lastTouchTime = 0L
                                fun phonePoint(view: android.view.View, event: MotionEvent, index: Int): Pair<Float, Float> {
                                    val (w, h, _) = ScreenMirror.mirrorSizeFor(context, rotation) ?: return 0f to 0f
                                    // Un dito può uscire dai bordi della vista durante uno scorrimento: un gesto fuori
                                    // dai limiti veri dello schermo fa crashare GestureDescription ("Path bounds must
                                    // not be negative", visto nel registro dell'utente, 29/11/2026)
                                    val x = (event.getX(index) * w / view.width).coerceIn(0f, (w - 1).toFloat())
                                    val y = (event.getY(index) * h / view.height).coerceIn(0f, (h - 1).toFloat())
                                    return x to y
                                }
                                setOnTouchListener { view, event ->
                                    if (ScreenMirrorAccessibilityService.isRunning()) {
                                        when (event.actionMasked) {
                                            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                                                val index = event.actionIndex
                                                val (x, y) = phonePoint(view, event, index)
                                                tracker.down(event.getPointerId(index), x, y)
                                                lastTouchTime = event.eventTime
                                            }
                                            MotionEvent.ACTION_MOVE -> {
                                                val points = (0 until event.pointerCount).associate { i ->
                                                    event.getPointerId(i) to phonePoint(view, event, i)
                                                }
                                                val segments = tracker.move(points)
                                                if (segments.isNotEmpty()) {
                                                    val duration = (event.eventTime - lastTouchTime).coerceIn(16L, 200L)
                                                    ScreenMirrorAccessibilityService.moveFingers(segments, duration)
                                                }
                                                lastTouchTime = event.eventTime
                                            }
                                            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                                                when (val result = tracker.up(event.getPointerId(event.actionIndex))) {
                                                    is MirrorTouchTracker.UpResult.Tap -> ScreenMirrorAccessibilityService.tap(result.x, result.y)
                                                    is MirrorTouchTracker.UpResult.EndDrag ->
                                                        ScreenMirrorAccessibilityService.moveFingers(listOf(result.segment), 16L)
                                                    null -> Unit
                                                }
                                            }
                                            MotionEvent.ACTION_CANCEL -> tracker.cancelAll()
                                        }
                                    }
                                    true
                                }
                            }
                        },
                        )
                    }
                    if (!ScreenMirrorAccessibilityService.isRunning() && !viewOnlyNoticeDismissed) {
                        Text(
                            text = stringResource(R.string.vapp_mirror_view_only),
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 16.dp)
                                .background(Color(0xCC000000), RoundedCornerShape(12.dp))
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

// Minimo, non 0: su alcuni telefoni dava problemi (come ScreenMirror.setBrightnessPercent)
private const val MIRROR_DIM_PERCENT = 1

/** Superficie della vista: serve alla scheda quando torna scelta. */
private class TextureInfo {
    var surface: Surface? = null
    var view: TextureView? = null
    var width = 0
    var height = 0
}

// Stretta: i tasti da 40 dp bastano e all'app resta più spazio
private val SIDEBAR_WIDTH = 44.dp

@Composable
private fun VirtualAppSidebar(
    modifier: Modifier,
    split: Boolean,
    onToggleSplit: () -> Unit,
    onBack: () -> Unit,
    onApps: () -> Unit,
    onClose: () -> Unit,
    // Niente display virtuale di Shizuku nel mirroring: "Home" (la schermata Home del telefono sul display) e la
    // tastiera (che trova il campo di testo sul display) non si applicano, e spariscono dalla barra
    onHome: (() -> Unit)? = null,
    onKeyboard: (() -> Unit)? = null,
    onToggleTabBar: (() -> Unit)? = null,
    tabBarHidden: Boolean = false,
    // Solo col display virtuale di Shizuku: rimette subito la schermata di attesa sul telefono
    onStandby: (() -> Unit)? = null,
    // Solo nel mirroring: i tasti di navigazione di Android (Home sopra riusa onHome, Recenti qui) con l'Accessibilità,
    // e ruota/luminosità vere del telefono ("Modifica impostazioni di sistema")
    onRecents: (() -> Unit)? = null,
    onRotate: (() -> Unit)? = null,
    onBrightness: (() -> Unit)? = null,
    // Solo nel mirroring: forza il riempimento del pannello quando le proporzioni vere del telefono lasciano bordi
    // neri (un video a schermo intero sullo smartphone, per esempio)
    onToggleStretch: (() -> Unit)? = null,
    stretchForced: Boolean = false,
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(SIDEBAR_WIDTH)
            .background(Color(0xE61E1E1E))
            // I tocchi sulla barra non arrivano all'app sotto, nemmeno fra un tasto e l'altro
            .pointerInput(Unit) {}
            .padding(vertical = 6.dp),
        verticalArrangement = Arrangement.SpaceEvenly,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Schermo diviso: il browser accanto all'app, o l'app a schermo intero; acceso (azzurro) quando è diviso
        SidebarButton(
            Icons.Default.VerticalSplit,
            if (split) R.string.vapp_split_off else R.string.vapp_split_on,
            onToggleSplit,
            tint = if (split) Color(0xFF8AB4F8) else Color.White
        )
        SidebarButton(Icons.AutoMirrored.Filled.ArrowBack, R.string.vapp_back, onBack)
        // La schermata Home del telefono sul display: da lì si aprono le app che si vogliono (se il telefono lo permette)
        if (onHome != null) SidebarButton(Icons.Default.Home, R.string.home_button, onHome)
        if (onRecents != null) SidebarButton(Icons.Default.Window, R.string.vapp_mirror_recents, onRecents)
        SidebarButton(Icons.Default.Apps, R.string.apps_title, onApps)
        if (onKeyboard != null) SidebarButton(Icons.Default.Keyboard, R.string.vapp_keyboard, onKeyboard)
        if (onStandby != null) SidebarButton(Icons.Default.DarkMode, R.string.vapp_standby_now, onStandby)
        if (onRotate != null) SidebarButton(Icons.Default.ScreenRotation, R.string.vapp_mirror_rotate, onRotate)
        if (onBrightness != null) SidebarButton(Icons.Default.Brightness6, R.string.vapp_mirror_brightness, onBrightness)
        if (onToggleStretch != null) {
            SidebarButton(
                Icons.Default.AspectRatio,
                if (stretchForced) R.string.vapp_mirror_stretch_off else R.string.vapp_mirror_stretch_on,
                onToggleStretch,
                tint = if (stretchForced) Color(0xFF8AB4F8) else Color.White
            )
        }
        // La barra delle schede della Main: nascosta (azzurro) per dare più spazio all'app
        if (onToggleTabBar != null) {
            SidebarButton(
                Icons.Default.Tab,
                if (tabBarHidden) R.string.vapp_tabbar_show else R.string.vapp_tabbar_hide,
                onToggleTabBar,
                tint = if (tabBarHidden) Color(0xFF8AB4F8) else Color.White
            )
        }
        SidebarButton(Icons.Default.Close, R.string.vapp_close, onClose)
    }
}

@Composable
private fun SidebarButton(icon: ImageVector, label: Int, onClick: () -> Unit, tint: Color = Color.White) {
    IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) {
        Icon(imageVector = icon, contentDescription = stringResource(label), tint = tint, modifier = Modifier.size(24.dp))
    }
}

/** Mentre l'app parte, o se non riesce: lo spiega (Shizuku spento o senza permesso, app non apribile) e propone cosa fare. */
@Composable
private fun VirtualAppStatus(session: VirtualAppSession, onClose: () -> Unit, inCar: Boolean) {
    val problem = session.problem
    when {
        session.phase == VirtualAppSession.Phase.RUNNING -> Unit
        problem == null -> Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            CircularProgressIndicator(color = Color.White)
            // Il passo (n/3) dice dove si ferma l'apertura, se non parte: 1 vista pronta, 2 display, 3 app
            Text(
                text = stringResource(R.string.vapp_starting) + if (session.step > 0) " (${session.step}/3)" else "",
                color = Color.White,
                modifier = Modifier.padding(top = 12.dp)
            )
        }

        else -> Column(
            modifier = Modifier
                .fillMaxSize()
                // 72 dp per lato era pensato per un'app a schermo intero: nel pannello stretto dello schermo diviso (fino a
                // 240 dp) non restava posto per i pulsanti, e «Chiudi l'app» finiva scritto una lettera per riga (segnalato
                // il 29/11/2026, screenshot)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = when (problem.kind) {
                    VirtualAppSession.Kind.SHIZUKU_MISSING -> stringResource(R.string.vapp_error_missing)
                    VirtualAppSession.Kind.SHIZUKU_STOPPED -> stringResource(R.string.vapp_error_stopped)
                    VirtualAppSession.Kind.SHIZUKU_PERMISSION -> stringResource(R.string.vapp_error_permission)
                    VirtualAppSession.Kind.NO_APP -> stringResource(R.string.vapp_error_no_app)
                    VirtualAppSession.Kind.FAILED -> stringResource(R.string.vapp_error_failed, problem.detail)
                },
                color = Color.White,
                textAlign = TextAlign.Center
            )
            Row(modifier = Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (problem.kind == VirtualAppSession.Kind.SHIZUKU_PERMISSION) {
                    Button(onClick = { ShizukuManager.requestPermission() }) {
                        Text(stringResource(R.string.apps_authorize), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Button(onClick = session::retry) {
                    Text(stringResource(R.string.vapp_retry), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                // In auto il browser del telefono non si apre: il link e il QR sono nella pagina Altre App
                if (!inCar && (problem.kind == VirtualAppSession.Kind.SHIZUKU_MISSING || problem.kind == VirtualAppSession.Kind.SHIZUKU_STOPPED)) {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    OutlinedButton(onClick = { com.fcaronte.aabrowser.pages.AppsApi.openShizukuReleases(context) }) {
                        Text(stringResource(R.string.apps_shizuku_releases), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                OutlinedButton(onClick = onClose) {
                    Text(stringResource(R.string.vapp_close), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (problem.kind != VirtualAppSession.Kind.NO_APP && problem.kind != VirtualAppSession.Kind.FAILED) {
                Text(
                    text = stringResource(R.string.apps_shizuku_required) + " " + stringResource(R.string.apps_hint_phone),
                    color = Color(0xFFBDC1C6),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 12.dp)
                )
            }
        }
    }
}
