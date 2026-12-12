// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.ui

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
        if (!remembered) {
            Log.i("HeadUnitTab", "server stop skipped: not started by CarWeb")
            return
        }
        markStarted(context, false)
        if (com.fcaronte.aabrowser.smartphone.ShizukuManager.hasPermission()) {
            Log.i("HeadUnitTab", "stopping the server (started by CarWeb${if (fast) ", force-stop" else ""})")
            stopping = true
            val done: (Boolean, String) -> Unit = { _, _ ->
                stopping = false
                runAfterStopActions()
            }
            // All'uscita: arresto forzato di Android Auto (subito) invece del tocco di menu (una decina di secondi)
            if (fast) com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.forceStopHeadUnitServer(context.applicationContext, done)
            else com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.setHeadUnitServer(context.applicationContext, false, done)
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

    /** Chiesto dalle Impostazioni o dalla home: la Main apre la scheda. */
    val requested = mutableStateOf(false)

    /** Modalità Android Auto a schermo intero (in auto con la modalità diretta): senza barre, esce da sola a fine sessione. */
    val kiosk = mutableStateOf(false)
}

// La misura deve stare ferma un attimo prima di rifare il collegamento; poi quello vecchio ha il tempo di chiudersi
private const val RESIZE_SETTLE_MS = 800L
private const val RESIZE_MAX_WAIT_MS = 8000L
private const val RECONNECT_MS = 1000L
private const val RETRIES = 3
private const val RETRY_MS = 2000L

@Composable
fun HeadUnitTab(
    context: Context,
    split: Boolean,
    sidebarVisible: Boolean,
    kiosk: Boolean,
    onToggleSplit: () -> Unit,
    onClose: () -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) { onDispose { TabBarToggle.hidden.value = false } }

    Row(Modifier.fillMaxSize().background(Color.Black)) {
        if (sidebarVisible) {
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(SIDEBAR_WIDTH)
                    .background(Color(0xE61E1E1E))
                    .pointerInput(Unit) {}
                    .padding(vertical = 6.dp),
                verticalArrangement = Arrangement.SpaceEvenly,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SidebarButton(
                    Icons.Default.VerticalSplit,
                    if (split) R.string.vapp_split_off else R.string.vapp_split_on,
                    onToggleSplit,
                    tint = if (split) Color(0xFF8AB4F8) else Color.White,
                )
                SidebarButton(Icons.Default.Refresh, R.string.headunit_retry, { attempt++ })
                if (AppSettings.tabBarMode.value != TabBarMode.OFF) {
                    val hidden = TabBarToggle.hidden.value
                    SidebarButton(
                        Icons.Default.Tab,
                        if (hidden) R.string.vapp_tabbar_show else R.string.vapp_tabbar_hide,
                        { TabBarToggle.hidden.value = !hidden },
                        tint = if (hidden) Color(0xFF8AB4F8) else Color.White,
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
            // Finita una sessione Android Auto ci mette qualche secondo a rimettersi in ascolto (registro dell'11/12/2026): prima
            // di dire «server spento» si riprova tre volte
            var retries by remember { mutableIntStateOf(0) }
            var starting by remember { mutableStateOf(false) }
            // Con Shizuku il server si accende da solo, una volta per apertura della scheda (se non va resta il tasto per riprovare)
            var autoStarted by remember { mutableStateOf(false) }
            LaunchedEffect(state) {
                // Android Auto ha restituito lo schermo («Esci»): a schermo intero si torna a CarWeb
                if (kiosk && state == HeadUnitSession.State.ENDED) onClose()
                // «Esci» di Android Auto (visto nel registro del 12/12/2026: il server restava acceso, la scheda aspettava il tasto Chiudi):
                // se l'ha acceso CarWeb lo spegne subito, e «Riprova» lo riaccende da solo
                if (state == HeadUnitSession.State.ENDED) {
                    HeadUnitState.stopIfStartedByUs(context)
                    autoStarted = false
                }
                if (state == HeadUnitSession.State.SHOWING) retries = 0
                else if (state == HeadUnitSession.State.SERVER_OFF && !autoStarted &&
                    com.fcaronte.aabrowser.smartphone.ShizukuManager.hasPermission()
                ) {
                    autoStarted = true
                    starting = true
                    com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.setHeadUnitServer(context.applicationContext, true) { ok, text ->
                        if (ok && text.startsWith("server on")) HeadUnitState.markStarted(context, true)
                        starting = false
                        retries = 0
                        attempt++
                    }
                } else if (state == HeadUnitSession.State.SERVER_OFF && retries < RETRIES) {
                    delay(RETRY_MS)
                    retries++
                    attempt++
                }
            }
            val shown = if (state == HeadUnitSession.State.SERVER_OFF && retries < RETRIES) HeadUnitSession.State.CONNECTING else state
            val current = size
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
                        factory = { headUnitView(it, screen) { new -> state = new; live = new } },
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
                        starting -> R.string.headunit_server_starting
                        shown == HeadUnitSession.State.NO_CERTIFICATE -> R.string.headunit_no_cert
                        shown == HeadUnitSession.State.SERVER_OFF -> R.string.headunit_server_off
                        shown == HeadUnitSession.State.BUSY -> R.string.headunit_busy
                        shown == HeadUnitSession.State.FAILED -> R.string.headunit_failed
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
                            Button(onClick = {
                                starting = true
                                com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.setHeadUnitServer(context.applicationContext, true) { ok, text ->
                        if (ok && text.startsWith("server on")) HeadUnitState.markStarted(context, true)
                                    starting = false
                                    retries = 0
                                    attempt++
                                }
                            }) { Text(context.getString(R.string.headunit_server_start)) }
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
private fun headUnitView(context: Context, screen: HeadUnitScreen, onState: (HeadUnitSession.State) -> Unit): TextureView {
    val view = TextureView(context)
    var session: HeadUnitSession? = null
    var surface: Surface? = null
    view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
            val target = Surface(texture).also { surface = it }
            session = HeadUnitSession(context.applicationContext, screen, target) { state -> view.post { onState(state) } }
                .also { it.start() }
        }

        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit

        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
            session?.stop()
            session = null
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
