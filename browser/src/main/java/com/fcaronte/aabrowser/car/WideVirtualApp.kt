package com.fcaronte.aabrowser.car

import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.SystemClock
import com.fcaronte.aabrowser.utils.DiagnosticLog as Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.car.app.CarContext
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.smartphone.BlackFrame
import com.fcaronte.aabrowser.smartphone.MirrorMotionBridge
import com.fcaronte.aabrowser.smartphone.MirrorTouchTracker
import com.fcaronte.aabrowser.smartphone.ScreenMirror
import com.fcaronte.aabrowser.smartphone.ScreenMirrorAccessibilityService
import com.fcaronte.aabrowser.smartphone.ScreenMirrorDimOverlay
import com.fcaronte.aabrowser.smartphone.ShizukuManager
import com.fcaronte.aabrowser.smartphone.VirtualAppSession
import com.fcaronte.aabrowser.smartphone.VirtualApps
import com.fcaronte.aabrowser.smartphone.VirtualScreenPower
import com.fcaronte.aabrowser.smartphone.VirtualSplit
import com.fcaronte.aabrowser.smartphone.VirtualTouch
import kotlin.math.abs

/**
 * Lo schermo virtuale della Wide: un'app del telefono sul suo display, mostrata in una TextureView dentro la Presentation,
 * sopra la pagina web (che resta com'è, nascosta). La Wide ha un'app aperta alla volta (due se affiancate, WideAppPair); uscendo (home, un'altra pagina)
 * l'app continua a girare in secondo plano finché non la si chiude o non se ne apre un'altra.
 *
 * Android Auto non passa tocchi veri: [VirtualTouch] rifà tocchi, scorrimenti, fling e pizzico da quello che manda l'host.
 * La barra dell'app (schermo diviso, Indietro, Altre App, Tastiera, Chiudi) sta sul bordo della vista, accanto alla sidebar
 * della Wide se c'è, sempre accanto all'app e mai sopra (il display si restringe, niente è coperto), e si mostra o nasconde
 * con il tasto in alto a destra della Wide, che con l'app aperta prende il posto dello scudo dell'AdBlock
 * (WideScreen.onGetTemplate): serve a non restare chiusi nell'app.
 *
 * Schermo diviso ([isSplit], VirtualSplit): la vista occupa solo il pannello dell'app (lo decide la Wide, che gli dà i margini)
 * e la pagina resta visibile e toccabile nell'altro. L'host non dà la posizione del dito per scorrimenti e pizzico: vanno al
 * pannello toccato per ultimo ([receivesGestures]). Il display è sempre in verticale.
 *
 * **Senza Shizuku** (`ShizukuManager.status` non pronto, controllato a ogni [open]): mirroring invece del display virtuale
 * per app, con la stessa barra e la stessa logica della scheda "Altre App" della Main (`VirtualAppTab.MirrorAppContent`,
 * richiesta dell'utente, 06/12/2026). [VirtualTouch] rifà comunque tocco/scorrimento/fling/pizzico da quello che manda
 * l'host, ma con [touch] che punta al telefono vero ([ScreenMirror.mirrorSizeFor], non al display virtuale): i suoi eventi
 * sintetici, già in quello spazio, vanno a [MirrorTouchTracker] via [MirrorMotionBridge], esattamente come i tocchi veri
 * della Main. Nessun display virtuale, nessuna sessione Shizuku: il mirroring è un oggetto condiviso con la Main
 * ([ScreenMirror]), un consenso vale per tutte le app aperte dopo (sulla Main o sulla Wide). Non ancora provato in auto.
 */
class WideVirtualApp(
    private val carContext: CarContext,
    private val handler: Handler,
    private val strings: () -> Context,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        /** L'app si mostra o si nasconde: il template (tasto in alto a destra) e la pagina sotto vanno aggiornati. */
        fun onShownChanged(shown: Boolean)

        /** Lo schermo diviso si accende o si spegne (tasto della barra): la pagina torna visibile accanto all'app, o sparisce. */
        fun onSplitChanged()

        /** Il tasto dello schermo diviso: true se se ne occupa la Wide (due app, o diviso da «Affianca»). */
        fun onSplitButton(): Boolean

        /** L'app chiusa dal tasto Chiudi della sua barra. */
        fun onClosedByUser()

        /** Il tasto «Inverti» della barra (con due app affiancate). */
        fun onSwap()

        /** Il tasto "Altre App" della barra. */
        fun openAppsPage()

        fun message(text: String)

        /** Lingua scritta da destra a sinistra: la barra sta a destra e l'app comincia prima. */
        fun barOnRight(): Boolean

        /** Nello schermo diviso cambia il pannello che riceve scorrimenti e Indietro: il segno sul pannello si sposta. */
        fun onFocusChanged()
    }

    private var session: VirtualAppSession? = null
    private var layer: FrameLayout? = null

    /** Il rettangolo del pannello sulla superficie, o null senza vista. */
    val bounds: Rect? get() = layer?.let { Rect(it.left, it.top, it.right, it.bottom) }
    private var textureView: TextureView? = null
    private val blackSampler = BlackFrame.Sampler()
    private var surface: Surface? = null
    private var sidebar: LinearLayout? = null
    private var statusView: TextView? = null
    private var touch: VirtualTouch? = null

    // La barra sta sempre accanto all'app (il display si restringe e niente è coperto)
    private var barWidth = 0
    private var splitButton: ImageButton? = null
    private var swapButton: ImageButton? = null
    private var swapVisible = false
    private var homeButton: ImageButton? = null
    private var keyboardButton: ImageButton? = null
    private var standbyButton: ImageButton? = null
    private var recentsButton: ImageButton? = null
    private var rotateButton: ImageButton? = null
    private var brightnessButton: ImageButton? = null
    private var soloAudioButton: ImageButton? = null

    // Dove comincia il display nella vista: dopo la barra (a sinistra) e, nello schermo diviso, dopo la banda nera che centra
    // il display in verticale. Serve a rifare le coordinate dei tocchi (solo display virtuale Shizuku: il mirroring legge
    // direttamente la posizione vera della TextureView, bande comprese, vedi mirrorTouchPoint)
    private var appOffset = 0

    // Schermo diviso: l'host non dà la posizione del dito per scorrimenti e pizzico, quindi vanno al pannello toccato per ultimo
    private var focusOnApp = true

    // Il telefono si spegne o si riaccende (tasto di blocco): lo stato sullo schermo dell'auto si aggiorna
    private val powerListener: () -> Unit = { handler.post { updateStatus() } }

    // Shizuku che si accende o dà il permesso mentre si guarda l'errore: l'apertura riprova da sola (solo display virtuale)
    private var removeShizukuListeners: (() -> Unit)? = null

    // Shizuku fermo o senza permesso: l'app che aspetta dietro l'avviso, e l'avviso con i suoi tasti
    private var waitingPackage: String? = null
    private var notice: LinearLayout? = null
    private var noticeText: TextView? = null
    private var noticeAuthorize: Button? = null

    // L'app è quella davanti (anche se le viste non ci sono ancora: la Presentation si può ricreare)
    private var wantShown = false
        set(value) {
            field = value
            // La scheda della svolta tace se l'app di navigazione è davanti (vedi NavCard.visible)
            com.fcaronte.aabrowser.phone.NavCard.changed()
        }
    /** Il pacchetto dell'app mostrata adesso, o null. */
    val frontPackage: String? get() = if (wantShown) packageName else null
    private var sidebarVisible = true
    private var dpi = 160
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var left = 0
    private var top = 0
    private var right = 0
    private var bottom = 0

    // ------------------------------------------------------------------ mirroring (senza Shizuku)

    // Vero dall'apertura in corso (o dall'ultima): deciso in open(), non cambia da solo finché l'app non si chiude e si
    // riapre (Shizuku che si accende o si spegne a metà sessione non sposta l'app già aperta da una modalità all'altra)
    private var mirroring = false
    private var mirrorPackageName: String? = null
    private var mirrorGranted = false
    private var mirrorTracker: MirrorTouchTracker? = null
    private val mirrorBridgeState = MirrorMotionBridge.State()
    private var mirrorRotation = Surface.ROTATION_90
    private var mirrorBrightnessDimmed = false
    // L'avviso "solo visione" sparisce da solo dopo qualche secondo invece di restare per sempre (come nella Main)
    private var viewOnlyNoticeDismissed = false

    val isShown: Boolean get() = wantShown && layer != null
    val packageName: String? get() = waitingPackage ?: if (mirroring) mirrorPackageName else session?.packageName

    /** Due app affiancate (WideAppPair): lo schermo è diviso anche con l'impostazione spenta. */
    var forcedSplit = false

    private val splitWanted: Boolean get() = forcedSplit || AppSettings.virtualSplitEnabled.value

    /** Schermo diviso con l'app davanti: la pagina resta visibile accanto, la vista è il pannello dell'app. */
    val isSplit: Boolean get() = isShown && splitWanted

    /** La seconda app, nel pannello grande: lo riempie tutto invece di stare in verticale come quella del pannello laterale. */
    var fillsPane = false
        set(value) {
            if (field == value) return
            field = value
            applyDock()
        }

    /** Schermo alto: i pannelli stanno uno sopra l'altro e quello dell'app è largo e basso (display orizzontale, a tutto il pannello). */
    var stacked = false

    /** A chi vanno i gesti senza posizione (scorrimento, fling, pizzico, Indietro): all'app, o nello schermo diviso al pannello toccato per ultimo. */
    fun receivesGestures(): Boolean = isShown && (!isSplit || focusOnApp)

    /** Nello schermo diviso: il pannello che riceve scorrimenti e Indietro è quello dell'app (altrimenti è quello del browser). */
    val focusedOnApp: Boolean get() = focusOnApp

    // ------------------------------------------------------------------ viste

    private var colors = SidebarColors.DARK

    /** I colori della barra, gli stessi del dock. */
    internal fun setColors(new: SidebarColors) {
        colors = new
        val bar = sidebar as? android.view.ViewGroup ?: return
        bar.setBackgroundColor(new.background)
        for (i in 0 until bar.childCount) (bar.getChildAt(i) as? ImageButton)?.setColorFilter(new.icon)
        applyMirrorToggleTint()
        applySplitButton()
    }

    /** Il tasto «Inverti» c'è solo con due app affiancate. */
    fun setSwapVisible(visible: Boolean) {
        swapVisible = visible
        swapButton?.visibility = if (visible) View.VISIBLE else View.GONE
    }

    /** Crea le viste (nascoste) nella Presentation: la Wide le aggiunge a [FrameLayout] sopra pagina e menu fisso. */
    fun install(ctx: Context, sidebarWidthPx: Int): FrameLayout {
        dpi = ctx.resources.displayMetrics.densityDpi
        val frame = FrameLayout(ctx).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        val texture = TextureView(ctx)
        texture.surfaceTextureListener = textureListener
        frame.addView(texture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val pad = (24 * ctx.resources.displayMetrics.density).toInt()
        val status = TextView(ctx).apply {
            gravity = Gravity.CENTER
            textSize = 20f
            setTextColor(Color.WHITE)
            val right = callbacks.barOnRight()
            setPadding(if (right) pad else pad + sidebarWidthPx, pad, if (right) pad + sidebarWidthPx else pad, pad)
            visibility = View.GONE
        }
        frame.addView(status, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))

        installNotice(ctx, frame, sidebarWidthPx)

        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.background)
            // I tocchi sulla barra non passano all'app sotto (quelli di Android Auto li instrada onClick)
            isClickable = true
            visibility = if (sidebarVisible) View.VISIBLE else View.GONE
        }
        val s = strings()
        barWidth = sidebarWidthPx
        splitButton = addButton(ctx, bar, R.drawable.ic_vapp_split, s.getString(R.string.vapp_split_on), sidebarWidthPx) { toggleSplit() }
        swapButton = addButton(ctx, bar, R.drawable.ic_vapp_swap, s.getString(R.string.vapp_swap), sidebarWidthPx) { callbacks.onSwap() }
        swapButton?.visibility = if (swapVisible) View.VISIBLE else View.GONE
        addButton(ctx, bar, R.drawable.ic_vapp_back, s.getString(R.string.vapp_back), sidebarWidthPx) { back() }
        homeButton = addButton(ctx, bar, R.drawable.ic_vapp_home, s.getString(R.string.home_button), sidebarWidthPx) { homeAction() }
        recentsButton = addButton(ctx, bar, R.drawable.ic_vapp_recents, s.getString(R.string.vapp_mirror_recents), sidebarWidthPx) {
            navAction { ScreenMirrorAccessibilityService.recents() }
        }
        addButton(ctx, bar, R.drawable.ic_apps, s.getString(R.string.apps_title), sidebarWidthPx) { callbacks.openAppsPage() }
        keyboardButton = addButton(ctx, bar, R.drawable.ic_vapp_keyboard, s.getString(R.string.vapp_keyboard), sidebarWidthPx) { toggleKeyboard() }
        // La schermata di attesa sul telefono da subito (come nella barra della Main)
        standbyButton = addButton(ctx, bar, R.drawable.ic_vapp_standby, s.getString(R.string.vapp_standby_now), sidebarWidthPx) {
            VirtualScreenPower.requestStandby()
        }
        rotateButton = addButton(ctx, bar, R.drawable.ic_vapp_rotate, s.getString(R.string.vapp_mirror_rotate), sidebarWidthPx) { toggleMirrorRotation() }
        brightnessButton = addButton(ctx, bar, R.drawable.ic_vapp_brightness, s.getString(R.string.vapp_mirror_brightness), sidebarWidthPx) { toggleMirrorBrightness() }
        soloAudioButton = addButton(ctx, bar, R.drawable.ic_vapp_solo_audio, s.getString(R.string.vapp_solo_audio), sidebarWidthPx) {
            com.fcaronte.aabrowser.smartphone.AppAudioFocus.toggleManual(carContext, mirrorPackageName?.takeIf { it != VirtualApps.HOME }) { applyMirrorToggleTint() }
        }
        addButton(ctx, bar, R.drawable.ic_vapp_close, s.getString(R.string.vapp_close), sidebarWidthPx) {
            com.fcaronte.aabrowser.smartphone.VirtualAppResume.closedByUser(carContext, packageName)
            close()
            callbacks.onClosedByUser()
        }
        frame.addView(bar, FrameLayout.LayoutParams(sidebarWidthPx, ViewGroup.LayoutParams.MATCH_PARENT, barGravity()))

        layer = frame
        textureView = texture
        sidebar = bar
        statusView = status
        // mirroring decide a ogni evento se usare session?.touch (display virtuale) o dispatchMirrorEvent (Accessibilità)
        touch = VirtualTouch(handler) { event -> if (mirroring) dispatchMirrorEvent(event) else session?.touch(event) }
        // Il pannello cambia misura (schermo diviso, sidebar, fasce dell'host): il display si rimette in verticale e centrato
        frame.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) frame.post { applyDock() }
        }
        applyMirrorButtonVisibility()
        applyMirrorToggleTint()
        applyDock()
        applySplitButton()
        VirtualScreenPower.addListener(powerListener)
        if (wantShown) show()
        return frame
    }

    /** L'avviso di Shizuku fermo: i tocchi arrivano solo da Android Auto, quindi i tasti li preme [onClick]. */
    private fun installNotice(ctx: Context, frame: FrameLayout, sidebarWidthPx: Int) {
        val density = ctx.resources.displayMetrics.density
        val pad = (12 * density).toInt()
        val s = strings()
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.BLACK)
            val right = callbacks.barOnRight()
            setPadding(if (right) pad else pad + sidebarWidthPx, pad, if (right) pad + sidebarWidthPx else pad, pad)
            visibility = View.GONE
        }
        fun text(size: Float, color: Int) = TextView(ctx).apply {
            gravity = Gravity.CENTER
            textSize = size
            setTextColor(color)
            setPadding(0, 0, 0, pad)
            box.addView(this)
        }
        fun button(label: Int, action: () -> Unit) = Button(ctx).apply {
            this.text = s.getString(label)
            setOnClickListener { action() }
            minimumWidth = (NOTICE_BUTTON_DP * density).toInt()
            box.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        noticeText = text(18f, Color.WHITE)
        text(14f, Color.LTGRAY).text = s.getString(R.string.vapp_shizuku_notice_hint)
        noticeAuthorize = button(R.string.apps_authorize) {
            if (ShizukuManager.requestPermission()) callbacks.message(strings().getString(R.string.apps_hint_phone))
        }
        button(R.string.vapp_retry) { retryShizuku(tell = true) }
        button(R.string.vapp_use_mirroring) {
            val pkg = waitingPackage ?: return@button
            ShizukuManager.useMirroring = true
            open(pkg)
        }
        frame.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        notice = box
    }

    /** Il tocco di Android Auto sull'avviso: il tasto più vicino in verticale, se il dito è abbastanza vicino. */
    private fun clickNotice(localX: Float, localY: Float) {
        val box = notice ?: return
        var best: View? = null
        var distance = Float.MAX_VALUE
        for (i in 0 until box.childCount) {
            val child = box.getChildAt(i)
            if (child !is Button || child.visibility != View.VISIBLE) continue
            if (localX < box.left + child.left || localX >= box.left + child.right) continue
            val d = abs(localY - box.top - (child.top + child.bottom) / 2f)
            if (d < distance && d < child.height) {
                distance = d
                best = child
            }
        }
        best?.performClick()
    }

    /** Shizuku si è avviato o ha dato il permesso: l'app si apre. Con [tell], se non è cambiato niente lo si dice. */
    private fun retryShizuku(tell: Boolean = false) {
        val pkg = waitingPackage ?: return
        val status = ShizukuManager.status(carContext)
        if (status == ShizukuManager.Status.READY) {
            open(pkg)
            return
        }
        updateStatus()
        if (!tell) return
        val text = if (status == ShizukuManager.Status.NO_PERMISSION) R.string.apps_shizuku_permission else R.string.apps_shizuku_stopped
        callbacks.message(strings().getString(text))
    }

    // Il permesso dato dall'app di Shizuku non avvisa nessuno: finché l'avviso è in vista si ricontrolla
    private val shizukuCheck = object : Runnable {
        override fun run() {
            if (waitingPackage == null) return
            if (wantShown) retryShizuku()
            if (waitingPackage != null) handler.postDelayed(this, SHIZUKU_CHECK_MS)
        }
    }

    private fun addButton(ctx: Context, bar: LinearLayout, icon: Int, description: String, width: Int, action: () -> Unit): ImageButton {
        val button = ImageButton(ctx).apply {
            setImageResource(icon)
            setColorFilter(colors.icon)
            background = null
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = description
            val padding = width / 5
            setPadding(padding, padding, padding, padding)
            setOnClickListener { action() }
        }
        bar.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return button
    }

    /** Solo nel mirroring: tastiera (niente display virtuale dove trovare un campo) sparisce, recenti/ruota/luminosità/stretch compaiono. */
    private fun applyMirrorButtonVisibility() {
        keyboardButton?.visibility = if (mirroring) View.GONE else View.VISIBLE
        standbyButton?.visibility = if (mirroring) View.GONE else View.VISIBLE
        recentsButton?.visibility = if (mirroring) View.VISIBLE else View.GONE
        rotateButton?.visibility = if (mirroring) View.VISIBLE else View.GONE
        brightnessButton?.visibility = if (mirroring) View.VISIBLE else View.GONE
        soloAudioButton?.visibility = if (mirroring) View.VISIBLE else View.GONE
    }

    private fun applyMirrorToggleTint() {
        brightnessButton?.setColorFilter(if (mirrorBrightnessDimmed) colors.active else colors.icon)
        val solo = com.fcaronte.aabrowser.smartphone.AppAudioFocus.manualHeld.value
        soloAudioButton?.setColorFilter(if (solo) colors.active else colors.icon)
    }

    /** La Presentation sparisce: le viste vanno via, l'app resta aperta (si riattacca alla vista nuova). */
    fun release() {
        if (mirroring) ScreenMirror.detachMirror() else session?.detach()
        VirtualScreenPower.removeListener(powerListener)
        textureView?.surfaceTextureListener = null
        surface?.release()
        surface = null
        layer = null
        textureView = null
        sidebar = null
        statusView = null
        notice = null
        noticeText = null
        noticeAuthorize = null
        splitButton = null
        swapButton = null
        homeButton = null
        standbyButton = null
        keyboardButton = null
        recentsButton = null
        rotateButton = null
        brightnessButton = null
        touch = null
    }

    /** La Wide si chiude: chiude anche l'app e il suo display (o il mirroring, tornando alla home del telefono). */
    fun shutdown() {
        release()
        if (mirroring) {
            closeMirror()
            ScreenMirrorAccessibilityService.home()
        } else {
            session?.close()
            session = null
        }
        wantShown = false
        stopWaiting()
        removeShizukuListeners?.invoke()
        removeShizukuListeners = null
    }

    /** Dove sta la vista nella superficie dell'host: l'area libera, senza le fasce dei tasti di Android Auto. */
    fun layout(leftPx: Int, topPx: Int, rightPx: Int, bottomPx: Int) {
        if (leftPx == left && topPx == top && rightPx == right && bottomPx == bottom && layer?.layoutParams is FrameLayout.LayoutParams) return
        left = leftPx
        top = topPx
        right = rightPx
        bottom = bottomPx
        val view = layer ?: return
        val params = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        params.leftMargin = left
        params.topMargin = top
        params.rightMargin = right
        params.bottomMargin = bottom
        view.layoutParams = params
    }

    // ------------------------------------------------------------------ apertura e chiusura

    /** Apre l'app davanti (o la riporta davanti se è già quella): la vista si mostra e il display (o il mirroring) ci disegna. */
    fun open(packageName: String, link: String? = null) {
        val status = ShizukuManager.status(carContext)
        // Un mirroring già in corso per quest'app resta com'è: l'avviso serve prima di partire
        if (ShizukuManager.needsNotice(status) && !(mirroring && mirrorPackageName == packageName)) {
            waitForShizuku(packageName)
            return
        }
        stopWaiting()
        val nowMirroring = status != ShizukuManager.Status.READY
        if (nowMirroring != mirroring) {
            // Cambio di modalità da un'apertura all'altra (Shizuku si accende o si spegne fra due aperture): si chiude
            // quello che c'era dell'altra modalità prima di aprire con quella nuova
            Log.i(TAG, "open: mode switch mirroring=$mirroring -> $nowMirroring")
            if (mirroring) closeMirror() else { session?.close(); session = null }
            mirroring = nowMirroring
            applyMirrorButtonVisibility()
        }
        if (mirroring) openMirror(packageName) else openSession(packageName, link)
    }

    private fun waitForShizuku(packageName: String) {
        if (mirroring) closeMirror() else { session?.close(); session = null }
        mirroring = false
        applyMirrorButtonVisibility()
        waitingPackage = packageName
        listenToShizuku()
        handler.removeCallbacks(shizukuCheck)
        handler.postDelayed(shizukuCheck, SHIZUKU_CHECK_MS)
        wantShown = true
        focusOnApp = true
        show()
    }

    private fun stopWaiting() {
        waitingPackage = null
        handler.removeCallbacks(shizukuCheck)
        notice?.visibility = View.GONE
    }

    private fun listenToShizuku() {
        if (removeShizukuListeners != null) return
        val changed: () -> Unit = { handler.post { if (waitingPackage != null) retryShizuku() else session?.retry() } }
        removeShizukuListeners = ShizukuManager.registerListeners(
            onPermissionResult = { _, _ -> changed() },
            onBinderReceived = changed
        )
    }

    private fun openSession(packageName: String, link: String? = null) {
        val current = session
        if (current == null || current.packageName != packageName) {
            session?.close()
            session = VirtualAppSession(carContext, packageName, inCar = true).also { created ->
                created.stateListener = { handler.post { updateStatus() } }
                // Un'app che resta tutta nera (banche, finestre protette): si dice perché, invece di lasciare il nero senza parole
                created.frameProbe = { blackSampler.sample(textureView) }
                created.onNotice = { notice ->
                    if (notice == VirtualAppSession.Notice.LOOKS_BLACK) {
                        handler.post { callbacks.message(strings().getString(R.string.vapp_black_notice)) }
                    }
                }
            }
        }
        if (link != null) session?.pendingLink = link
        listenToShizuku()
        wantShown = true
        focusOnApp = true
        show()
    }

    /**
     * Come [MirrorAppContent][com.fcaronte.aabrowser.ui.VirtualAppTab] della Main: apre per davvero l'app sul telefono
     * (il mirroring specchia tutto lo schermo, non una sola app), chiede o riusa il consenso di condivisione schermo e,
     * una volta dato, attacca la superficie al display condiviso di [ScreenMirror]. Orizzontale a schermo intero,
     * verticale nel pannello, come il tasto Ruota può sempre cambiare dopo.
     */
    private fun openMirror(packageName: String) {
        // Solo il valore, mai la chiamata vera (sotto, in onMirrorGranted/toggle...): ruotare il telefono VERO mentre
        // la finestra di sistema del consenso è ancora in attesa di risposta la fa ricreare, e il consenso viene
        // chiesto una seconda volta anche se l'utente l'ha già dato (segnalato dall'utente, 06/12/2026: "mi chiede
        // di dare il consenso anche se lo do non compare l'app... ricompare un'altra richiesta di mirroring")
        mirrorRotation = if (AppSettings.virtualSplitEnabled.value) Surface.ROTATION_0 else Surface.ROTATION_90
        if (mirrorPackageName != packageName) {
            mirrorPackageName = packageName
            mirrorGranted = com.fcaronte.aabrowser.direct.ProjectionAudio.isActive()
            viewOnlyNoticeDismissed = false
            mirrorTracker = MirrorTouchTracker(ViewConfiguration.get(carContext).scaledTouchSlop.toFloat())
            // L'app si apre sul telefono solo in onMirrorGranted(), DOPO il consenso: aprirla prima correva il
            // rischio che la sua transizione interna (es. una schermata di avvio che torna avanti da sola, qualche
            // centinaio di ms dopo) nascondesse la finestra di sistema del consenso ancora senza risposta, facendo
            // arrivare il tocco su "Consenti" all'app invece che al vero dialogo (visto con Waze, log del 05/12/2026)
            ScreenMirror.requestMirroring(carContext)
            if (mirrorGranted) onMirrorGranted() else pollMirrorConsent()
        } else if (mirrorGranted) {
            // Riapertura della stessa app già specchiata (il consenso c'era già): applica subito l'eventuale nuova rotazione
            ScreenMirror.forceRotation(carContext, mirrorRotation)
            refreshMirrorTouchArea()
        }
        wantShown = true
        focusOnApp = true
        applyDock()
        show()
    }

    /** Il consenso è un'attività di sistema a parte: nessun modo diretto di saperlo finito da qui, si controlla ogni 300 ms. */
    private fun pollMirrorConsent() {
        if (!mirroring || mirrorPackageName == null || mirrorGranted) return
        if (com.fcaronte.aabrowser.direct.ProjectionAudio.isActive()) {
            onMirrorGranted()
        } else {
            handler.postDelayed({ pollMirrorConsent() }, 300)
        }
    }

    private fun onMirrorGranted() {
        mirrorGranted = true
        // L'app va aperta per davvero sul telefono SOLO ora, col consenso già dato (il mirroring specchia tutto lo
        // schermo, non una sola app; senza, lo schermo del telefono resta su CarWeb stessa: segnalato dall'utente,
        // 29/11/2026). "Home" (tasto Home della barra) non ha un'app da aprire: resta quello che c'era
        mirrorPackageName?.takeIf { it != VirtualApps.HOME }?.let { ScreenMirror.launchAppOnPhone(carContext, it) }
        updateStatus()
        // Niente senza il permesso "Visualizza sopra altre app" (controllato dentro start); richiamarla con la finestra già aperta non fa niente
        ScreenMirrorDimOverlay.start(carContext)
        // L'avviso "solo visione" (senza l'Accessibilità) sparisce da solo dopo 6 s, come nella Main
        handler.postDelayed({ viewOnlyNoticeDismissed = true; updateStatus() }, 6000)
        // Solo ora, col consenso già dato: prima avrebbe fatto ricreare la finestra di sistema del consenso (vedi openMirror)
        ScreenMirror.forceRotation(carContext, mirrorRotation)
        refreshMirrorTouchArea()
        val ready = surface
        if (ready != null && ready.isValid) attachMirrorSurface()
        applyDock()
    }

    /** Il permesso dato una volta deve bastare per le app aperte dopo (richiesta dell'utente, 29/11/2026): si stacca solo la superficie. */
    private fun closeMirror() {
        mirrorPackageName = null
        mirrorGranted = false
        mirrorTracker = null
        mirrorBrightnessDimmed = false
        ScreenMirror.restoreBrightness(carContext)
        ScreenMirror.restoreRotation(carContext)
        com.fcaronte.aabrowser.smartphone.AppAudioFocus.releaseManual(carContext)
        applyMirrorToggleTint()
    }

    private fun show() {
        val view = layer ?: return
        view.visibility = View.VISIBLE
        updateStatus()
        // Con la vista già pronta (app riaperta) il display si riattacca subito; altrimenti ci pensa la texture quando arriva
        val ready = surface
        if (mirroring) {
            if (ready != null && ready.isValid && mirrorGranted) attachMirrorSurface()
        } else if (ready != null && ready.isValid && surfaceWidth > 0) {
            session?.attach(ready, surfaceWidth, surfaceHeight, dpi)
            session?.bringToFront()
        }
        callbacks.onShownChanged(true)
    }

    /**
     * Lo schermo diviso si accende con un'app che gira ma è nascosta (ci si era andati su un'altra pagina quando era spento):
     * torna accanto alla pagina, come un'app che resta (utente, 15/11/2026: lo schermo diviso «dovrebbe essere persistente»).
     * Senza un'app aperta, o se è già davanti, non fa niente.
     */
    fun reshowIfRunning() {
        if (wantShown || layer == null) return
        if (packageName == null) return
        wantShown = true
        focusOnApp = true
        show()
    }

    /** L'app esce di scena (home, un'altra pagina): la vista sparisce, il display (o il mirroring) si ferma e l'app resta aperta. */
    fun hide() {
        if (!wantShown && layer?.visibility != View.VISIBLE) return
        wantShown = false
        layer?.visibility = View.GONE
        touch?.cancel()
        if (mirroring) ScreenMirror.detachMirror() else session?.detach()
        callbacks.onShownChanged(false)
    }

    /** Auto scollegata (vedi CarGone): l'app o il mirroring di questo pannello si chiudono come con il tasto Chiudi. */
    fun closeForCarGone() {
        if (packageName == null) return
        close()
        callbacks.onClosedByUser()
    }

    /** Chiude l'app e il suo display (il tasto Chiudi della barra), o ferma il mirroring di questa scheda e torna alla home del telefono. */
    fun close() {
        hide()
        stopWaiting()
        if (mirroring) {
            closeMirror()
            ScreenMirrorAccessibilityService.home()
        } else {
            session?.close()
            session = null
        }
    }

    /**
     * La barra dell'app si mostra o si nasconde insieme al dock della Wide (il tasto in alto a destra li comanda tutti e due:
     * prima nascondeva solo la barra dell'app e il menu restava), e all'apertura segue lo stato del dock.
     */
    fun setSidebarVisible(visible: Boolean) {
        sidebarVisible = visible
        sidebar?.visibility = if (sidebarVisible) View.VISIBLE else View.GONE
        applyDock()
    }

    /**
     * Il tasto obbligatorio di Android Auto è a sinistra (DPI bassi) e la barra gli sta sotto: i tasti si abbassano come quelli
     * del dock della Wide, per non finirgli sotto. [topPx] = 0 quando non serve.
     */
    fun setTopOffset(topPx: Int) {
        val bar = sidebar ?: return
        if (bar.paddingTop != topPx) bar.setPadding(bar.paddingLeft, topPx, bar.paddingRight, bar.paddingBottom)
    }

    /** Il primo tasto della barra: schermo diviso con la pagina, o l'app a schermo intero. Il display cambia misura. */
    private fun toggleSplit() {
        if (callbacks.onSplitButton()) return
        AppSettings.setVirtualSplitEnabled(carContext, !AppSettings.virtualSplitEnabled.value)
        focusOnApp = true
        applySplitButton()
        if (mirroring) {
            mirrorRotation = if (AppSettings.virtualSplitEnabled.value) Surface.ROTATION_0 else Surface.ROTATION_90
            if (mirrorGranted) {
                ScreenMirror.forceRotation(carContext, mirrorRotation)
                refreshMirrorTouchArea()
            }
        }
        callbacks.onSplitChanged()
    }

    /** Il tasto dello schermo diviso: azzurro quando è diviso; dice cosa farebbe se lo si tocca. */
    private fun applySplitButton() {
        val on = splitWanted
        splitButton?.setColorFilter(if (on) colors.active else colors.icon)
        splitButton?.contentDescription = strings().getString(if (on) R.string.vapp_split_off else R.string.vapp_split_on)
    }

    /** L'impostazione dello schermo diviso è cambiata da fuori (Impostazioni): il tasto e il display si aggiornano. */
    fun onSettingsChanged() {
        applySplitButton()
        applyDock()
    }

    private fun applyDock() {
        if (mirroring) applyMirrorDock() else applySessionDock()
    }

    // La barra sta sempre accanto all'app: il display comincia dopo di lei (a destra della barra; a sinistra in RTL). Nello
    // schermo diviso è in verticale (VirtualSplit.displayWidth): un pannello largo lascia bande nere ai lati e il display sta in mezzo
    private fun applySessionDock() {
        val texture = textureView ?: return
        val params = texture.layoutParams as? FrameLayout.LayoutParams ?: return
        val offset = if (sidebarVisible) barWidth else 0
        val available = ((layer?.width ?: 0) - offset).coerceAtLeast(0)
        val height = layer?.height ?: 0
        val split = splitWanted && !fillsPane
        val width = if (split && !stacked && available > 0 && height > 0) VirtualSplit.displayWidth(available, height) else ViewGroup.LayoutParams.MATCH_PARENT
        // Il display sta attaccato alla barra: l'eventuale banda nera resta sul bordo dello schermo e non in mezzo (utente, foto dello
        // schermo diviso, 15/11/2026). Con la barra a destra, a specchio
        val right = callbacks.barOnRight()
        placeBar()
        val gravity = if (width == ViewGroup.LayoutParams.MATCH_PARENT) FrameLayout.LayoutParams.UNSPECIFIED_GRAVITY
        else if (right) Gravity.RIGHT else Gravity.LEFT
        if (params.sideMargin(right) != offset || params.width != width || params.height != ViewGroup.LayoutParams.MATCH_PARENT || params.gravity != gravity) {
            params.setSideMargin(right, offset)
            params.width = width
            params.height = ViewGroup.LayoutParams.MATCH_PARENT
            params.gravity = gravity
            texture.layoutParams = params
        }
        // Nei tocchi: l'app comincia dopo la barra solo se la barra sta a sinistra, e dopo la banda nera che la centra
        val shift = if (width == ViewGroup.LayoutParams.MATCH_PARENT || !right) 0 else available - width
        appOffset = (if (right) 0 else offset) + shift
    }

    private fun barGravity(): Int = if (callbacks.barOnRight()) Gravity.RIGHT else Gravity.LEFT

    /** La barra dell'app dal lato della sidebar (il lato di guida può arrivare dopo che la vista è nata). */
    private fun placeBar() {
        val bar = sidebar ?: return
        val params = bar.layoutParams as? FrameLayout.LayoutParams ?: return
        if (params.gravity != barGravity()) {
            params.gravity = barGravity()
            bar.layoutParams = params
        }
    }

    private fun FrameLayout.LayoutParams.sideMargin(right: Boolean): Int = if (right) rightMargin else leftMargin

    // Assoluti (mai marginStart, che segue la lingua): il margine va dal lato della barra, l'altro si azzera
    private fun FrameLayout.LayoutParams.setSideMargin(right: Boolean, margin: Int) {
        leftMargin = if (right) 0 else margin
        rightMargin = if (right) margin else 0
    }

    /**
     * Come la Main (`BoxWithConstraints` di `MirrorAppContent`): la vista segue le proporzioni VERE del telefono
     * ([ScreenMirror.mirrorSizeFor]), centrata nell'area libera, bande nere sui lati o sopra/sotto se non coincidono.
     * Il tocco resta corretto comunque: [mirrorTouchPoint] e [mirrorScale] leggono sempre la misura vera della
     * TextureView al momento del tocco, mai una misura calcolata qui e magari non più attuale.
     */
    private fun applyMirrorDock() {
        val texture = textureView ?: return
        val params = texture.layoutParams as? FrameLayout.LayoutParams ?: return
        val right = callbacks.barOnRight()
        placeBar()
        val offset = if (sidebarVisible) barWidth else 0
        val availableW = ((layer?.width ?: 0) - offset).coerceAtLeast(0)
        val availableH = (layer?.height ?: 0).coerceAtLeast(0)
        if (availableW <= 0 || availableH <= 0) {
            if (params.sideMargin(right) != offset || params.width != ViewGroup.LayoutParams.MATCH_PARENT || params.height != ViewGroup.LayoutParams.MATCH_PARENT) {
                params.setSideMargin(right, offset)
                params.width = ViewGroup.LayoutParams.MATCH_PARENT
                params.height = ViewGroup.LayoutParams.MATCH_PARENT
                params.gravity = Gravity.TOP or Gravity.LEFT
                texture.layoutParams = params
            }
            return
        }
        val (targetW, targetH, _) = ScreenMirror.mirrorSizeFor(carContext, mirrorRotation) ?: Triple(availableW, availableH, dpi)
        val scale = if (targetW > 0 && targetH > 0) minOf(availableW.toFloat() / targetW, availableH.toFloat() / targetH) else 1f
        val width = (targetW * scale).toInt().coerceAtLeast(1).coerceAtMost(availableW)
        val height = (targetH * scale).toInt().coerceAtLeast(1).coerceAtMost(availableH)
        if (params.sideMargin(right) != offset || params.width != width || params.height != height || params.gravity != Gravity.CENTER) {
            params.setSideMargin(right, offset)
            params.width = width
            params.height = height
            params.gravity = Gravity.CENTER
            texture.layoutParams = params
        }
    }

    /**
     * Nello schermo diviso dice quale pannello riceve scorrimenti e Indietro, dal punto toccato o pizzicato dall'utente
     * (l'host non dà la posizione del dito per il resto). La Wide chiama solo per i punti dentro un pannello: un tocco sulla
     * sidebar o sotto un video a schermo intero non sposta niente.
     */
    fun setFocus(onApp: Boolean) {
        if (!isSplit || focusOnApp == onApp) return
        focusOnApp = onApp
        callbacks.onFocusChanged()
    }

    /** Il punto (coordinate della superficie dell'host) sta sulla vista dell'app: la sidebar fissa della Wide ne è fuori. */
    fun contains(x: Float, y: Float): Boolean {
        val view = layer ?: return false
        return x >= view.left && x < view.right && y >= view.top && y < view.bottom
    }

    /** Indietro dentro l'app (tasto della barra, tasto Indietro di Wide e dell'auto). */
    fun back() {
        if (mirroring) navAction { ScreenMirrorAccessibilityService.back() } else session?.key(KeyEvent.KEYCODE_BACK)
    }

    private fun homeAction() {
        if (mirroring) navAction { ScreenMirrorAccessibilityService.home() } else session?.openHome()
    }

    /**
     * Indietro, Home e Recenti passano dall'Accessibilità di Android: senza il permesso dato a mano nelle Impostazioni di
     * Accessibilità non fanno nulla, in silenzio. Un avviso lo dice, invece di lasciare il tasto muto (come la Main, 06/12/2026).
     */
    private fun navAction(action: () -> Unit) {
        if (ScreenMirrorAccessibilityService.isRunning()) action() else callbacks.message(strings().getString(R.string.vapp_mirror_nav_needs_accessibility))
    }

    private fun toggleKeyboard() {
        val current = session ?: return
        current.toggleKeyboard { result ->
            val s = strings()
            when {
                result == "no field" -> callbacks.message(s.getString(R.string.vapp_keyboard_no_field))
                result == "old android" -> callbacks.message(s.getString(R.string.vapp_keyboard_old))
                result.startsWith("error") -> callbacks.message(s.getString(R.string.vapp_keyboard_error, result.removePrefix("error: ")))
            }
        }
    }

    private fun toggleMirrorRotation() {
        mirrorRotation = if (mirrorRotation == Surface.ROTATION_90) Surface.ROTATION_0 else Surface.ROTATION_90
        // La barra è visibile anche in attesa del consenso: mai ruotare il telefono prima (vedi openMirror)
        if (mirrorGranted) {
            ScreenMirror.forceRotation(carContext, mirrorRotation)
            refreshMirrorTouchArea()
        }
        applyDock()
    }

    private fun toggleMirrorBrightness() {
        mirrorBrightnessDimmed = !mirrorBrightnessDimmed
        if (mirrorGranted) {
            if (mirrorBrightnessDimmed) ScreenMirror.setBrightnessPercent(carContext, MIRROR_DIM_PERCENT) else ScreenMirror.restoreBrightness(carContext)
        }
        applyMirrorToggleTint()
    }

    private fun updateStatus() {
        val view = statusView ?: return
        notice?.visibility = if (waitingPackage != null) View.VISIBLE else View.GONE
        if (waitingPackage != null) {
            view.visibility = View.GONE
            val noPermission = ShizukuManager.status(carContext) == ShizukuManager.Status.NO_PERMISSION
            noticeText?.text = strings().getString(
                if (noPermission) R.string.vapp_shizuku_notice_permission else R.string.vapp_shizuku_notice_stopped
            )
            noticeAuthorize?.visibility = if (noPermission) View.VISIBLE else View.GONE
            return
        }
        if (mirroring) {
            updateMirrorStatus(view)
            return
        }
        val current = session
        val s = strings()
        val problem = current?.problem
        val text = when {
            // Il telefono dorme (tasto di blocco): il display è fermo e l'auto resta nera. Lo si dice, e un tocco lo riaccende
            current != null && VirtualScreenPower.asleep -> s.getString(R.string.vapp_phone_asleep)
            current?.onPhone == true -> s.getString(R.string.vapp_on_phone)
            current == null || current.phase == VirtualAppSession.Phase.RUNNING -> null
            problem != null -> VirtualApps.problemMessage(s, problem)
            // Il passo (n/3) dice dove si ferma l'apertura, se non parte: 1 vista pronta, 2 display, 3 app
            else -> s.getString(R.string.vapp_starting) + if (current.step > 0) " (${current.step}/3)" else ""
        }
        view.text = text
        // Sotto resterebbe l'ultima immagine dell'app
        view.setBackgroundColor(if (current?.onPhone == true) Color.BLACK else Color.TRANSPARENT)
        view.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    /** Stato del mirroring: in attesa del consenso, poi l'avviso "solo visione" finché non si dà l'Accessibilità (6 s, poi sparisce comunque). */
    private fun updateMirrorStatus(view: TextView) {
        val s = strings()
        val text = when {
            !mirrorGranted -> s.getString(R.string.vapp_mirror_waiting_consent)
            !ScreenMirrorAccessibilityService.isRunning() && !viewOnlyNoticeDismissed -> s.getString(R.string.vapp_mirror_view_only)
            else -> null
        }
        view.text = text
        view.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    // ------------------------------------------------------------------ superficie

    private val textureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
            surface?.release()
            surface = Surface(surfaceTexture)
            surfaceWidth = width
            surfaceHeight = height
            if (mirroring) {
                if (mirrorGranted) attachMirrorSurface()
            } else {
                touch?.area(width, height, dpi)
                if (wantShown) surface?.let { session?.attach(it, width, height, dpi) }
            }
        }

        override fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
            surfaceWidth = width
            surfaceHeight = height
            if (mirroring) {
                if (mirrorGranted) attachMirrorSurface()
            } else {
                touch?.area(width, height, dpi)
                if (wantShown) surface?.let { session?.attach(it, width, height, dpi) }
            }
        }

        override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
            if (mirroring) ScreenMirror.detachMirror() else session?.detach()
            surface?.release()
            surface = null
            return true
        }

        override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) {}
    }

    /** Dà la superficie al display del mirroring condiviso, nelle misure VERE del telefono (mai quelle della TextureView: sarebbero quelle dell'auto). */
    private fun attachMirrorSurface() {
        val s = surface ?: return
        val (w, h, d) = ScreenMirror.mirrorSizeFor(carContext, mirrorRotation) ?: Triple(surfaceWidth, surfaceHeight, dpi)
        ScreenMirror.attachMirror(s, w, h, d)
    }

    /** [VirtualTouch.area] deve restare sulle misure vere del telefono: diverse da quelle della TextureView, che segue il pannello. */
    private fun refreshMirrorTouchArea() {
        val (w, h, d) = ScreenMirror.mirrorSizeFor(carContext, mirrorRotation) ?: return
        touch?.area(w, h, d)
    }

    // Conferma che il gesto arriva fin qui (il solo punto di passaggio di ogni tocco sintetico del mirroring, prima
    // del ponte verso l'Accessibilità): utile a distinguere "il gesto non parte nemmeno" da "parte e si blocca dopo"
    // (segnalato dall'utente, 06/12/2026: il tocco si blocca ancora dopo un pizzico, anche col margine dal bordo).
    // Il tetto a 60 di prima tagliava via proprio gli ultimi secondi di un trascinamento lungo (visto nel log dello
    // stesso giorno: l'ultima riga era quasi un secondo prima della cancellazione del sistema) senza mai mostrare le
    // coordinate vere al momento del blocco: ogni MOVE conta ma si scrive solo ogni 4, i DOWN/UP/CANCEL sempre, fino
    // a un tetto molto più alto che una sola prova non può raggiungere.
    private var mirrorEventsLogged = 0
    private var mirrorMoveCount = 0

    /** Un `MotionEvent` sintetico di [VirtualTouch] (già nello spazio del telefono): alla stessa strada della Main. */
    private fun dispatchMirrorEvent(event: MotionEvent) {
        val tracker = mirrorTracker ?: return
        val action = event.actionMasked
        val isMove = action == MotionEvent.ACTION_MOVE
        if (isMove) mirrorMoveCount++
        if (mirrorEventsLogged < 2000 && (!isMove || mirrorMoveCount % 4 == 0)) {
            mirrorEventsLogged++
            Log.i(TAG, "mirror event action=$action pointers=${event.pointerCount} x=${event.getX(0).toInt()} y=${event.getY(0).toInt()}")
        }
        MirrorMotionBridge.dispatch(tracker, event, mirrorBridgeState)
    }

    /**
     * Il punto della superficie dell'host dentro la vista dell'app, scalato nello spazio del telefono: legge la misura
     * VERA della TextureView al momento del tocco (mai una calcolata altrove, che potrebbe non essere più quella giusta
     * dopo un cambio di misura). Null se il tocco è fuori dalla TextureView (bande nere di `applyMirrorDock`) o se le
     * misure non si conoscono ancora.
     */
    private fun mirrorTouchPoint(hostX: Float, hostY: Float): Pair<Float, Float>? {
        val view = textureView ?: return null
        if (view.width <= 0 || view.height <= 0) return null
        val localX = hostX - left - view.left
        val localY = hostY - top - view.top
        if (localX < 0f || localY < 0f || localX >= view.width || localY >= view.height) return null
        val (w, h, _) = ScreenMirror.mirrorSizeFor(carContext, mirrorRotation) ?: return null
        return (localX * w / view.width) to (localY * h / view.height)
    }

    /** Fattore (x, y) per passare una distanza o una velocità dai pixel della superficie dell'host a quelli del telefono. */
    private fun mirrorScale(): Pair<Float, Float>? {
        val view = textureView ?: return null
        if (view.width <= 0 || view.height <= 0) return null
        val (w, h, _) = ScreenMirror.mirrorSizeFor(carContext, mirrorRotation) ?: return null
        return (w.toFloat() / view.width) to (h.toFloat() / view.height)
    }

    // ------------------------------------------------------------------ gesti di Android Auto

    /** Tocco di Android Auto (coordinate della superficie dell'host): la barra, oppure l'app. */
    fun onClick(x: Float, y: Float) {
        VirtualScreenPower.touchOnCar()
        val localX = x - left
        val localY = y - top
        val bar = sidebar
        if (sidebarVisible && bar != null && bar.visibility == View.VISIBLE && localX >= bar.left && localX < bar.right) {
            // Sempre il tasto più vicino in verticale: sull'auto il dito non centra i tasti
            var best: View? = null
            var distance = Float.MAX_VALUE
            for (i in 0 until bar.childCount) {
                val child = bar.getChildAt(i)
                if (child.visibility != View.VISIBLE) continue
                val d = abs(localY - (child.top + child.bottom) / 2f)
                if (d < distance) {
                    distance = d
                    best = child
                }
            }
            best?.performClick()
            return
        }
        if (waitingPackage != null) {
            clickNotice(localX, localY)
            return
        }
        if (mirroring) {
            mirrorTouchPoint(x, y)?.let { (px, py) ->
                touch?.click(px, py)
                lastClickAt = SystemClock.uptimeMillis()
                lastClickPoint = px to py
            }
        } else if (session?.onPhone == true) {
            session?.bringToFront()
        } else {
            touch?.click(localX - appOffset, localY)
        }
    }

    // Niente pizzico sintetico nel mirroring (tolto il 06/12/2026): un doppio tocco seguito da un trascinamento
    // verticale, senza alzare il dito, lo imita con un solo dito (lo stesso gesto che molte app di mappe già
    // riconoscono): se lo scorrimento comincia entro [DOUBLE_TAP_ZOOM_MS] da un tocco, resta giù nello stesso punto
    // invece di spostarsi (pan), finché gli scorrimenti si fermano per un momento.
    private var lastClickAt = 0L
    private var lastClickPoint: Pair<Float, Float>? = null
    private var zoomDragActive = false
    private val zoomDragEnd = Runnable {
        zoomDragActive = false
        touch?.releaseHeld()
    }

    fun onScroll(distanceX: Float, distanceY: Float) {
        VirtualScreenPower.touchOnCar()
        if (mirroring) {
            val (sx, sy) = mirrorScale() ?: return
            if (!zoomDragActive && SystemClock.uptimeMillis() - lastClickAt < DOUBLE_TAP_ZOOM_MS) {
                lastClickPoint?.let { (px, py) ->
                    zoomDragActive = true
                    touch?.pressAndHold(px, py)
                }
            }
            if (zoomDragActive) {
                handler.removeCallbacks(zoomDragEnd)
                touch?.moveHeld(0f, -distanceY * sy)
                handler.postDelayed(zoomDragEnd, DOUBLE_TAP_ZOOM_END_MS)
            } else {
                touch?.scroll(distanceX * sx, distanceY * sy)
            }
        } else {
            touch?.scroll(distanceX, distanceY)
        }
    }

    fun onFling(velocityX: Float, velocityY: Float) {
        VirtualScreenPower.touchOnCar()
        if (zoomDragActive) {
            handler.removeCallbacks(zoomDragEnd)
            zoomDragEnd.run()
        }
        if (mirroring) {
            val (sx, sy) = mirrorScale() ?: return
            touch?.fling(velocityX * sx, velocityY * sy)
        } else {
            touch?.fling(velocityX, velocityY)
        }
    }

    // Pizzico nel mirroring: niente dito per dito nel tempo (quello rompe la coda dei gesti dell'Accessibilità,
    // 06/12/2026: "i tocchi singoli e swipe funzionano sempre... dopodiché non funziona più nulla finché non riavvio
    // il telefono", provati tutti i tempi senza esito). Letto il codice di un'app concorrente di mirroring
    // (decompilata dall'utente lo stesso giorno, `MirrorAccessibilityService`): anche lei non segue mai un pizzico
    // vero dito per dito, spara solo un colpo sintetico fisso, una volta, senza mai continuarlo. Qui si accumulano i
    // fattori del pizzico vero (`pinchAccum`) finché superano una soglia, poi si spara UN colpo di
    // [ScreenMirrorAccessibilityService.pinchBurst] nella direzione giusta e si riparte da 1, con un tempo minimo fra
    // un colpo e l'altro (altrimenti un pizzico lungo del dito vero ne spara decine di fila).
    private var pinchAccum = 1f
    private var lastPinchBurstAt = 0L

    fun onScale(focusX: Float, focusY: Float, factor: Float) {
        // Il doppio tocco dell'host arriva come un salto brusco (2.0 o 0.5): un pizzico vero cambia poco a ogni passo
        if (abs(factor - 1f) > 0.35f) return
        if (mirroring) {
            mirrorTouchPoint(focusX, focusY)?.let { (px, py) ->
                pinchAccum *= factor
                val now = SystemClock.uptimeMillis()
                if (now - lastPinchBurstAt < PINCH_BURST_COOLDOWN_MS) return
                if (pinchAccum > PINCH_BURST_THRESHOLD || pinchAccum < 1f / PINCH_BURST_THRESHOLD) {
                    val (sx, _) = mirrorScale() ?: return
                    ScreenMirrorAccessibilityService.pinchBurst(px, py, PINCH_BURST_SPAN_PX * sx, pinchAccum > 1f)
                    pinchAccum = 1f
                    lastPinchBurstAt = now
                }
            }
            return
        }
        touch?.scale(focusX - left - appOffset, focusY - top, factor)
    }

    companion object {
        private const val TAG = "WideVirtualApp"
        private const val MIRROR_DIM_PERCENT = 1
        private const val SHIZUKU_CHECK_MS = 2000L
        private const val NOTICE_BUTTON_DP = 200
        private const val DOUBLE_TAP_ZOOM_MS = 350L
        private const val DOUBLE_TAP_ZOOM_END_MS = 200L
        private const val PINCH_BURST_THRESHOLD = 1.15f
        private const val PINCH_BURST_COOLDOWN_MS = 500L
        private const val PINCH_BURST_SPAN_PX = 160f
    }
}
