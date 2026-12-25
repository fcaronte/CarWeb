// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.ui

import androidx.compose.foundation.layout.Box
import com.fcaronte.aabrowser.model.TabManager
import com.fcaronte.aabrowser.input.DrivingState
import androidx.compose.ui.platform.LocalContext
import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import android.graphics.SurfaceTexture
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.VerticalSplit
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import aap_protobuf.service.inputsource.message.PointerActionOuterClass.PointerAction
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.direct.HeadUnitScreen
import com.fcaronte.aabrowser.direct.HeadUnitSession
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.settings.TabBarMode
import com.fcaronte.aabrowser.smartphone.VirtualApps
import kotlinx.coroutines.delay

/** Android Auto dentro CarWeb: una scheda della Main come quelle delle app del telefono, quindi anche nello schermo diviso. */
object HeadUnitState {
    /** Il «pacchetto» della scheda: non è un'app installata, solo il nome che la distingue. */
    const val PACKAGE = "carweb.androidauto"
    val URL = VirtualApps.urlFor(PACKAGE)

    /** Il pacchetto di Android Auto sul telefono: la sua icona si legge da lì, senza portarla nell'app (è un marchio di Google). */
    private const val ANDROID_AUTO_PACKAGE = "com.google.android.projection.gearhead"

    /** L'icona di Android Auto installata sul telefono, oppure quella disegnata da CarWeb se non c'è o non si legge. */
    fun icon(context: Context): Any =
        VirtualApps.icon(context, ANDROID_AUTO_PACKAGE) ?: com.fcaronte.aabrowser.R.drawable.ic_tile_android_auto

    /**
     * Il server l'ha acceso CarWeb (non l'utente a mano): alla fine della sessione o alla chiusura della scheda lo spegne lui.
     * Si ricorda anche se l'app viene riavviata nel frattempo (registro del 12/12/2026: il processo moriva dopo «Esci»); il file
     * `direct_aa` è fuori dai backup.
     */
    @Volatile private var startedByUs = false
    private const val PREFS = "direct_aa"
    private const val KEY_STARTED = "headunit_server_started_by_us"

    fun markStarted(context: Context, started: Boolean) {
        startedByUs = started
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_STARTED, started).apply()
    }

    // Lo spegnimento col tocco di menu dura una decina di secondi, e il servizio di Shizuku muore con il processo di CarWeb: uscire
    // (killProcess) a metà lo interrompeva (registro del 12/12/2026: «stopping the server» e dopo 9 s il processo ucciso)
    private var stopping = false
    private val afterStop = mutableListOf<() -> Unit>()
    private const val STOP_WAIT_MS = 25_000L

    private fun runAfterStopActions() {
        val actions = afterStop.toList()
        afterStop.clear()
        actions.forEach { it() }
    }

    /** Lo spegne se l'ha acceso CarWeb e Shizuku c'è (stesso tocco di menu dell'avvio, non chiude Android Auto). */
    fun stopIfStartedByUs(context: Context, fast: Boolean = false) {
        if (stopping) return
        val remembered = startedByUs ||
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_STARTED, false)
        val app = context.applicationContext
        val woken = com.fcaronte.aabrowser.direct.DirectAndroidAuto.woken(app)
        if (!remembered && !woken) {
            Log.i("HeadUnitTab", "server stop skipped: not started by CarWeb")
            return
        }
        markStarted(context, false)
        if (com.fcaronte.aabrowser.smartphone.ShizukuManager.hasPermission()) {
            stopping = true
            // Se era sospeso torna sospeso, dopo lo spegnimento del server (che ha bisogno di Android Auto sveglio)
            val sleep = {
                com.fcaronte.aabrowser.direct.DirectAndroidAuto.sleepAgain(app) {
                    stopping = false
                    runAfterStopActions()
                }
            }
            val done: (Boolean, String) -> Unit = { _, _ -> sleep() }
            if (!remembered) sleep()
            else {
                Log.i("HeadUnitTab", "stopping the server (started by CarWeb${if (fast) ", force-stop" else ""})")
                // All'uscita: arresto forzato di Android Auto (subito) invece del tocco di menu (una decina di secondi)
                if (fast) com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.forceStopHeadUnitServer(app, done)
                else com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.setHeadUnitServer(app, false, done)
            }
        }
    }

    /**
     * Esegue [action] (l'uscita da CarWeb) quando il server si è fermato: se serve lo spegne prima, e aspetta la fine dello
     * spegnimento già in corso, al massimo [STOP_WAIT_MS]. Sul thread principale.
     */
    fun afterServerStop(context: Context, onWait: () -> Unit = {}, action: () -> Unit) {
        stopIfStartedByUs(context, fast = true)
        if (!stopping) {
            action()
            return
        }
        Log.i("HeadUnitTab", "exit waits for the server to stop")
        onWait()
        afterStop += action
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (afterStop.isNotEmpty()) {
                Log.i("HeadUnitTab", "exit: the stop took too long")
                runAfterStopActions()
            }
        }, STOP_WAIT_MS)
    }

    /**
     * Android Auto a schermo intero al posto della Main sullo schermo della modalità diretta (mai nella Main che gira dentro
     * Android Auto: quella è CarWeb da usare). Legge stati di Compose: chi la chiama si ridisegna quando cambiano.
     */
    fun directKioskWanted(): Boolean = AppSettings.headUnitEnabled.value && AppSettings.headUnitAutostart.value &&
        com.fcaronte.aabrowser.direct.DirectState.active.value

    // Android Auto accetta un solo collegamento: le schede sono condivise tra la Main della modalità diretta e la CarWeb aperta
    // dentro Android Auto, e due viste che si collegavano insieme bloccavano il server (registro del 12/12/2026)
    private var holder: Any? = null

    fun acquire(token: Any): Boolean {
        if (holder != null && holder !== token) return false
        holder = token
        return true
    }

    fun release(token: Any) {
        if (holder === token) holder = null
    }

    /** I tasti (codice, premuto) per la sessione collegata: Indietro e Home del trackpad, il tasto di Google dell'auto. */
    var keys: ((Int, Boolean) -> Boolean)? = null

    /** Vero mentre lo schermo della modalità diretta mostra solo Android Auto. */
    var kioskShown = false

}

// La misura deve stare ferma un attimo prima di rifare il collegamento; poi quello vecchio ha il tempo di chiudersi
private const val RESIZE_SETTLE_MS = 800L
private const val RESIZE_MAX_WAIT_MS = 8000L
private const val RECONNECT_MS = 2500L
private const val RETRIES = 3
private const val RETRY_MS = 2000L
private const val EARLY_START_MS = 6_000L
private const val EARLY_START_RETRY_MS = 15_000L
private const val EARLY_START_TRIES = 3
private const val VIEW_WAIT_MS = 5000L

@Composable
fun HeadUnitTab(
    context: Context,
    split: Boolean,
    sidebarVisible: Boolean,
    kiosk: Boolean,
    onToggleSplit: () -> Unit,
    onClose: () -> Unit,
    onPhone: Boolean = false,
) {
    // Le schede sono condivise: con la modalità diretta questa è sullo schermo dell'auto. Aprendo CarWeb sul telefono la sua copia si
    // collegava con la forma del telefono e la toglieva all'auto (registro del 12/12/2026)
    val direct by com.fcaronte.aabrowser.direct.DirectState.active
    LaunchedEffect(onPhone, direct) {
        com.fcaronte.aabrowser.utils.DiagnosticLog.i("HeadUnitTab", "on screen: kiosk=$kiosk phone=$onPhone direct=$direct")
    }
    if (onPhone && direct) {
        Box(Modifier.fillMaxSize().background(Color.Black).padding(24.dp), contentAlignment = Alignment.Center) {
            Text(context.getString(R.string.headunit_elsewhere), color = Color.White, textAlign = TextAlign.Center)
        }
        return
    }
    var attempt by remember { mutableIntStateOf(0) }
    // Sospeso: si risveglia per mostrarlo (anche con «Riprova» dopo «Esci», che l'aveva risospeso)
    LaunchedEffect(attempt) { com.fcaronte.aabrowser.direct.DirectAndroidAuto.wake(context) }
    DisposableEffect(Unit) { onDispose { TabBarToggle.hidden.value = false } }
    var starting by remember { mutableStateOf(false) }
    var retries by remember { mutableIntStateOf(0) }
    var elsewhere by remember { mutableStateOf(false) }
    // A telefono bloccato il menu di Android Auto non compare e il server non parte (registro del 19/12/2026): lo si dice e, allo
    // sblocco, si riprova
    val keyguard = remember { context.getSystemService(android.app.KeyguardManager::class.java) }
    var locked by remember { mutableStateOf(false) }
    var retryOnUnlock by remember { mutableStateOf(false) }
    // Com'è la sessione che sta bussando (aggiornato più sotto) e quando il server è stato acceso l'ultima volta: servono a non
    // chiudere a metà una sessione che sta per collegarsi (architettorei, 23/12/2026 12:07, build 43: dopo ogni riavvio «server on»
    // la vista veniva ricreata e la sessione che aveva già fatto la stretta di mano finiva con «discovery never asked»)
    var sessionState by remember { mutableStateOf(HeadUnitSession.State.CONNECTING) }
    var serverOnAt by remember { mutableStateOf(0L) }
    // [restart]: il server bloccato (collegato ma muto) si riprende solo chiudendo Android Auto e riaccendendolo
    // [keepSession]: la sessione che bussa alla porta è ancora viva (avvio anticipato): non va rifatta, altrimenti si chiude a metà
    // della stretta di mano proprio quando il server si apre, e il server di Android Auto, che serve un collegamento solo, resta muto
    fun startServer(restart: Boolean, keepSession: Boolean = false) {
        if (starting) return
        starting = true
        val app = context.applicationContext
        val start = {
            com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.setHeadUnitServer(app, true) { ok, text ->
                if (ok && text.startsWith("server on")) HeadUnitState.markStarted(context, true)
                if (ok) retryOnUnlock = false
                if (ok) serverOnAt = android.os.SystemClock.elapsedRealtime()
                // -92: la schermata di Android Auto non esiste perché Android Auto è spento o sospeso: lo si riaccende subito
                if (!ok && text.contains("-92")) com.fcaronte.aabrowser.direct.DirectAndroidAuto.reviveForTab(app)
                starting = false
                retries = 0
                // La sessione che bussa alla porta (CONNECTING: aspetta fino a 75 s) si collega da sola appena il server risponde:
                // rifarla qui la chiuderebbe a metà della stretta di mano e il server, che serve un solo collegamento, resterebbe muto
                if (!keepSession && sessionState != HeadUnitSession.State.CONNECTING) attempt++
            }
        }
        if (restart) {
            Log.i("HeadUnitTab", "restarting the server")
            com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.forceStopHeadUnitServer(app) { _, _ -> start() }
        } else start()
    }

    Row(Modifier.fillMaxSize().background(Color.Black)) {
        if (sidebarVisible) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(SIDEBAR_WIDTH)
                    .background(Color(LocalSidebarColors.current.background).copy(alpha = 0.9f))
                    .pointerInput(Unit) {}
                    .padding(vertical = 6.dp),
                verticalArrangement = Arrangement.SpaceEvenly,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SidebarButton(
                    Icons.Default.VerticalSplit,
                    if (split) R.string.vapp_split_off else R.string.vapp_split_on,
                    onToggleSplit,
                    tint = sidebarTint(split),
                )
                SidebarButton(Icons.Default.Refresh, R.string.headunit_retry, { attempt++ })
                if (!elsewhere && com.fcaronte.aabrowser.smartphone.ShizukuManager.hasPermission()) {
                    SidebarButton(Icons.Default.RestartAlt, R.string.headunit_server_restart, { startServer(true) })
                }
                if (AppSettings.tabBarMode.value != TabBarMode.OFF) {
                    val hidden = TabBarToggle.hidden.value
                    SidebarButton(
                        Icons.Default.Tab,
                        if (hidden) R.string.vapp_tabbar_show else R.string.vapp_tabbar_hide,
                        { TabBarToggle.hidden.value = !hidden },
                        tint = sidebarTint(hidden),
                    )
                }
                SidebarButton(Icons.Default.Close, R.string.vapp_close, onClose)
            }
        }

        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            // La forma dichiarata ad Android Auto è quella del riquadro al collegamento. Se poi il riquadro cambia (schermo diviso,
            // barre, rotazione) l'immagine si adatta subito con bande nere, e dopo un attimo ci si ricollega UNA volta con la forma
            // nuova: mai a metà di un collegamento, e mai più di uno alla volta (registro dell'11/12/2026: due collegamenti chiusi
            // di fila e Android Auto non rispondeva più fino al riavvio del suo server)
            var size by remember { mutableStateOf<IntSize?>(null) }
            var live by remember { mutableStateOf(HeadUnitSession.State.CONNECTING) }
            LaunchedEffect(attempt) {
                live = HeadUnitSession.State.CONNECTING
                size = IntSize(width, height)
            }
            LaunchedEffect(width, height) {
                val new = IntSize(width, height)
                val old = size
                if (old == null || old == new) return@LaunchedEffect
                delay(RESIZE_SETTLE_MS)
                Log.i("HeadUnitTab", "resized ${old.width}x${old.height} -> ${new.width}x${new.height}: reconnecting")
                var waited = 0L
                while (live == HeadUnitSession.State.CONNECTING && waited < RESIZE_MAX_WAIT_MS) {
                    delay(200)
                    waited += 200
                }
                live = HeadUnitSession.State.CONNECTING
                size = null
                delay(RECONNECT_MS)
                size = new
            }
            var state by remember(attempt, size) { mutableStateOf(HeadUnitSession.State.CONNECTING) }
            sessionState = state
            // Senza Shizuku il server lo accende l'utente: si dice subito di farlo e intanto si continua a provare, così ci si
            // collega da soli appena è acceso, senza uscire né ricollegare l'auto
            var waitingServer by remember { mutableStateOf(false) }
            // Finita una sessione Android Auto ci mette qualche secondo a rimettersi in ascolto (registro dell'11/12/2026): prima
            // di dire «server spento» si riprova tre volte
            // Con Shizuku il server si accende da solo, una volta per apertura della scheda (se non va resta il tasto per riprovare)
            var autoStarted by remember { mutableStateOf(false) }
            // I tentativi dell'avvio anticipato contano per tutta l'apertura: ricreare la sessione (ogni «Read timed out») non li azzera
            // (architettorei, 23/12/2026: 15 giri di fila, sempre «try 1»)
            var earlyTries by remember { mutableIntStateOf(0) }
            // E se si blocca si riavvia da solo, una volta finché non si rivede il video
            var restarted by remember { mutableStateOf(false) }
            val lending by com.fcaronte.aabrowser.direct.DirectAndroidAuto.lending
            val shizuku = com.fcaronte.aabrowser.smartphone.ShizukuManager.hasPermission()
            val stuck = state == HeadUnitSession.State.BUSY || state == HeadUnitSession.State.FAILED
            LaunchedEffect(state == HeadUnitSession.State.SHOWING) {
                while (state != HeadUnitSession.State.SHOWING) {
                    locked = keyguard.isKeyguardLocked
                    if (locked) retryOnUnlock = true
                    delay(1000)
                }
                locked = false
                retryOnUnlock = false
            }
            LaunchedEffect(locked, starting) {
                if (!locked && !starting && retryOnUnlock && shizuku && state != HeadUnitSession.State.SHOWING) {
                    retryOnUnlock = false
                    // Un secondo sblocco subito dopo (lo schermo si è rispento da solo e l'utente ha sbloccato di nuovo) non deve
                    // fermare un server appena acceso (registro 12:07:16: riavvio a un secondo dall'accensione)
                    val sinceOn = android.os.SystemClock.elapsedRealtime() - serverOnAt
                    if (serverOnAt != 0L && sinceOn < 45_000L) {
                        Log.i("HeadUnitTab", "phone unlocked again: the server was started ${sinceOn / 1000} s ago, left as it is")
                        return@LaunchedEffect
                    }
                    // Con il telefono bloccato Android Auto accetta il collegamento ma non parte (visto da architettorei, 23/12/2026:
                    // «sblocca il telefono per avviare Android Auto», poi 12 s dopo il riavvio il video): allo sblocco si riavvia
                    Log.i("HeadUnitTab", "phone unlocked: ${if (state == HeadUnitSession.State.SERVER_OFF) "starting" else "restarting"} the server")
                    startServer(state != HeadUnitSession.State.SERVER_OFF)
                }
            }
            // Con Shizuku non si aspettano tutti i SERVER_WAIT_MS della sessione (75 s) prima di accendere il server: se dopo
            // EARLY_START_MS la porta non risponde ancora si accende subito (architettorei, 22/12/2026 18:40: server acceso solo dopo
            // 84 s, a fine attesa). Accenderlo è innocuo se si sta già accendendo da solo («already on»).
            LaunchedEffect(attempt, size) {
                // Fino a tre tentativi (10 s, poi ogni 15 s): subito dopo l'arresto forzato di Android Auto per l'USB il suo menu può non
                // essere ancora pronto (registro 22/12/2026 19:13: «the menu item was tapped but the server did not change»)
                while (earlyTries < EARLY_START_TRIES) {
                    delay(if (earlyTries == 0) EARLY_START_MS else EARLY_START_RETRY_MS)
                    while (starting) delay(500)
                    if (state != HeadUnitSession.State.CONNECTING || !shizuku || lending) return@LaunchedEffect
                    // A telefono bloccato si prova una volta sola: con «Avvia Android Auto con il telefono bloccato» (impostazione di
                    // Android Auto, che non si legge) il server parte lo stesso (architettorei, 23/12/2026: acceso a telefono bloccato
                    // dopo 75 s, 88 s in tutto); senza, il menu non compare e allo sblocco si riavvia comunque
                    if (locked && earlyTries >= 1) return@LaunchedEffect
                    earlyTries++
                    val tries = earlyTries
                    Log.i("HeadUnitTab", "the server does not answer after ${EARLY_START_MS / 1000} s: starting it now (try $tries${if (locked) ", phone locked" else ""})")
                    startServer(false, keepSession = true)
                    while (starting) delay(500)
                }
            }
            LaunchedEffect(state, lending) {
                elsewhere = state == HeadUnitSession.State.ELSEWHERE
                // Android Auto ha restituito lo schermo («Esci»): a schermo intero si torna a CarWeb
                if (kiosk && state == HeadUnitSession.State.ENDED) onClose()
                // «Esci» di Android Auto (visto nel registro del 12/12/2026: il server restava acceso, la scheda aspettava il tasto Chiudi):
                // se l'ha acceso CarWeb lo spegne subito, e «Riprova» lo riaccende da solo
                if (state == HeadUnitSession.State.ENDED) {
                    HeadUnitState.stopIfStartedByUs(context)
                    autoStarted = false
                }
                if (state != HeadUnitSession.State.CONNECTING) {
                    waitingServer = state == HeadUnitSession.State.SERVER_OFF && !shizuku
                }
                if (state == HeadUnitSession.State.SHOWING) {
                    retries = 0
                    restarted = false
                    com.fcaronte.aabrowser.direct.DirectState.refocusAfterFirstFrame?.invoke()
                } else if (state == HeadUnitSession.State.SERVER_OFF && !autoStarted && shizuku) {
                    // Appena riattivato per questa sessione: si aspetta che ci sia
                    if (!lending) {
                        autoStarted = true
                        startServer(false)
                    }
                } else if (state == HeadUnitSession.State.SERVER_OFF && !shizuku) {
                    delay(RETRY_MS)
                    attempt++
                } else if (state == HeadUnitSession.State.SERVER_OFF && retries < RETRIES) {
                    delay(RETRY_MS)
                    retries++
                    attempt++
                } else if (stuck && shizuku) {
                    // Server acceso che accetta il collegamento ma tace (BUSY = «Read timed out»): un secondo tentativo senza riavviare
                    // non l'ha mai sbloccato (architettorei, 23/12/2026, avvii a caldo: ogni volta altri 12 s di attesa persi), quindi si
                    // riavvia subito. Per gli altri errori (FAILED) resta un tentativo in più.
                    if (retries < 1 && state != HeadUnitSession.State.BUSY) {
                        delay(RETRY_MS)
                        retries++
                        attempt++
                    } else if (!restarted) {
                        restarted = true
                        startServer(true)
                    }
                }
            }
            val retrying = (state == HeadUnitSession.State.SERVER_OFF && shizuku && retries < RETRIES) || (stuck && shizuku && !restarted)
            val shown = when {
                retrying -> HeadUnitSession.State.CONNECTING
                waitingServer && state == HeadUnitSession.State.CONNECTING -> HeadUnitSession.State.SERVER_OFF
                else -> state
            }
            val current = size
            // In auto è rimasta la scritta senza che il riquadro del video nascesse, quindi senza nessun tentativo (registro del
            // 12/12/2026): se dopo un po' non c'è, lo si rifà
            var viewReady by remember(attempt, current) { mutableStateOf(false) }
            LaunchedEffect(attempt, current) {
                delay(VIEW_WAIT_MS)
                if (!viewReady) {
                    com.fcaronte.aabrowser.utils.DiagnosticLog.i("HeadUnitTab", "no video view after ${VIEW_WAIT_MS / 1000} s (pane ${width}x$height, declared $current): again")
                    attempt++
                }
            }
            if (current != null) {
                val screen = remember(current) {
                    HeadUnitScreen.forView(current.width, current.height, AppSettings.headUnitResolution.value, AppSettings.headUnitDpi.value)
                }
                // La vista è più grande del riquadro di quanto sono i margini dichiarati: quelli restano fuori, tagliati
                // Il riquadro visibile sta dentro quello di ora, della sua forma (bande nere se è diversa)
                val fit = minOf(width.toFloat() / screen.visibleWidth, height.toFloat() / screen.visibleHeight)
                val viewWidth = with(LocalDensity.current) { (screen.videoWidth * fit).toDp() }
                val viewHeight = with(LocalDensity.current) { (screen.videoHeight * fit).toDp() }
                key(screen, attempt) {
                    AndroidView(
                        factory = { headUnitView(it, screen, waitingServer, { viewReady = true }) { new -> state = new; live = new } },
                        modifier = Modifier.align(Alignment.Center).requiredSize(viewWidth, viewHeight),
                    )
                }
            }

            if (shown != HeadUnitSession.State.SHOWING || starting) {
                // Fondo nero pieno: la vista del video resta con l'ultimo fotogramma di Android Auto e il messaggio, bianco, non si leggeva
                Column(
                    modifier = Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {}.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                ) {
                    val message = when {
                        locked && shizuku && shown != HeadUnitSession.State.SHOWING -> R.string.headunit_unlock
                        starting -> R.string.headunit_server_starting
                        shown == HeadUnitSession.State.NO_CERTIFICATE -> R.string.headunit_no_cert
                        shown == HeadUnitSession.State.SERVER_OFF -> R.string.headunit_server_off
                        // In modalità diretta non c'è un'altra autoradio: è il server che non risponde, va spento e riacceso
                        shown == HeadUnitSession.State.BUSY && direct && !shizuku -> R.string.headunit_failed
                        shown == HeadUnitSession.State.BUSY -> R.string.headunit_busy
                        shown == HeadUnitSession.State.FAILED -> R.string.headunit_failed
                        shown == HeadUnitSession.State.ELSEWHERE -> R.string.headunit_elsewhere
                        shown == HeadUnitSession.State.ENDED -> R.string.headunit_ended
                        else -> R.string.headunit_connecting
                    }
                    var dots by remember { mutableIntStateOf(0) }
                    if (starting) LaunchedEffect(Unit) { while (true) { delay(400); dots = (dots + 1) % 4 } }
                    if (starting) {
                        // Un solo testo, i puntini subito dopo l'ultima parola; quelli che mancano sono spazi larghi come un punto,
                        // così la lunghezza non cambia e la scritta centrata non balla
                        Text(
                            context.getString(message) + ".".repeat(dots) + "\u2008".repeat(3 - dots),
                            color = Color.White, textAlign = TextAlign.Center,
                        )
                    } else {
                        Text(context.getString(message), color = Color.White, textAlign = TextAlign.Center)
                    }
                    if (shown != HeadUnitSession.State.CONNECTING && !starting) {
                        // Con Shizuku il server si accende da solo (Android Auto non lo permette da fuori: tocca la sua voce di menu su uno schermo invisibile)
                        if (shown == HeadUnitSession.State.SERVER_OFF && com.fcaronte.aabrowser.smartphone.ShizukuManager.hasPermission()) {
                            Button(onClick = { startServer(false) }) { Text(context.getString(R.string.headunit_server_start)) }
                        }
                        if ((shown == HeadUnitSession.State.BUSY || shown == HeadUnitSession.State.FAILED) && shizuku) {
                            Button(onClick = { startServer(true) }) { Text(context.getString(R.string.headunit_server_restart)) }
                        }
                        Button(onClick = { attempt++ }) { Text(context.getString(R.string.headunit_retry)) }
                        // A schermo intero non c'è la barra con Chiudi: senza questo tasto non si tornerebbe a CarWeb
                        if (kiosk || shown == HeadUnitSession.State.ENDED) Button(onClick = onClose) { Text(context.getString(R.string.vapp_close)) }
                    }
                }
            }
        }
    }
}

/** La vista del video: la sessione vive quanto la sua superficie, e i tocchi le tornano nelle misure del riquadro visibile. */
@SuppressLint("ClickableViewAccessibility")
private fun headUnitView(context: Context, screen: HeadUnitScreen, quiet: Boolean, onReady: () -> Unit, onState: (HeadUnitSession.State) -> Unit): TextureView {
    val view = TextureView(context)
    var session: HeadUnitSession? = null
    var surface: Surface? = null
    var keys: ((Int, Boolean) -> Boolean)? = null
    view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
            if (!HeadUnitState.acquire(view)) {
                com.fcaronte.aabrowser.utils.DiagnosticLog.i("HeadUnitTab", "another view holds the connection")
                view.post { onState(HeadUnitSession.State.ELSEWHERE) }
                return
            }
            onReady()
            if (!quiet) com.fcaronte.aabrowser.utils.DiagnosticLog.i("HeadUnitTab", "video view ready ${width}x$height")
            val target = Surface(texture).also { surface = it }
            val new = HeadUnitSession(context.applicationContext, screen, target, quiet) { state -> view.post { onState(state) } }
            session = new
            new.start()
            keys = new::key
            HeadUnitState.keys = keys
        }

        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit

        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
            session?.stop()
            session = null
            HeadUnitState.release(view)
            if (HeadUnitState.keys === keys) HeadUnitState.keys = null
            surface?.release()
            surface = null
            return true
        }

        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
    }
    view.setOnTouchListener { v, event ->
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> PointerAction.ACTION_DOWN
            MotionEvent.ACTION_MOVE -> PointerAction.ACTION_MOVED
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> PointerAction.ACTION_UP
            MotionEvent.ACTION_POINTER_DOWN -> PointerAction.ACTION_POINTER_DOWN
            MotionEvent.ACTION_POINTER_UP -> PointerAction.ACTION_POINTER_UP
            else -> null
        }
        if (action != null && v.width > 0 && v.height > 0) {
            val pointers = (0 until event.pointerCount).map { i ->
                val x = (event.getX(i) * screen.videoWidth / v.width - screen.marginWidth / 2).toInt()
                val y = (event.getY(i) * screen.videoHeight / v.height - screen.marginHeight / 2).toInt()
                Triple(event.getPointerId(i), x.coerceIn(0, screen.visibleWidth - 1), y.coerceIn(0, screen.visibleHeight - 1))
            }
            session?.touch(action, event.actionIndex, pointers)
        }
        true
    }
    return view
}

/**
 * Lo schermo della modalità diretta con «Android Auto a schermo intero»: solo Android Auto, senza la Main sotto. Prima era una
 * scheda della Main: aprendo CarWeb dentro Android Auto, la sua Main mostrava le stesse schede, quindi di nuovo Android Auto
 * invece di CarWeb, e chiuderla spegneva tutto (registro del 12/12/2026). In movimento vale la copertura di guida della Main.
 */
@Composable
fun HeadUnitKiosk(onClose: () -> Unit) {
    val context = LocalContext.current
    val themeMode by AppSettings.themeMode
    val moving by DrivingState.moving
    val passengerMode by AppSettings.passengerMode
    // La scheda di Android Auto lasciata aperta altrove non deve ricomparire nella CarWeb di dentro
    LaunchedEffect(Unit) {
        TabManager.tabs.indices.reversed().filter { TabManager.tabs[it].url == HeadUnitState.URL }.forEach { TabManager.closeTab(it) }
    }
    DisposableEffect(Unit) {
        HeadUnitState.kioskShown = true
        onDispose { HeadUnitState.kioskShown = false }
    }
    AABrowserTheme(themeMode = themeMode) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            HeadUnitTab(
                context = context,
                split = false,
                sidebarVisible = false,
                kiosk = true,
                onToggleSplit = {},
                onClose = {
                    HeadUnitState.stopIfStartedByUs(context)
                    onClose()
                },
            )
            if (moving == true && !passengerMode) DriveLockCover()
            BtCursorOverlay()
        }
    }
}
