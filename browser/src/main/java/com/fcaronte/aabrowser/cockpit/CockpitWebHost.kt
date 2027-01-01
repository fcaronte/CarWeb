// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.cockpit

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.fcaronte.aabrowser.adblock.AdBlockHost
import com.fcaronte.aabrowser.adblock.PopupGuard
import com.fcaronte.aabrowser.mediaservice.MediaSessionManager
import com.fcaronte.aabrowser.saver.SaverScreen
import com.fcaronte.aabrowser.saver.addSaverYouTubeScripts
import com.fcaronte.aabrowser.settings.AdBlockSettings
import com.fcaronte.aabrowser.settings.AppLocale
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.voice.VoiceCommands
import com.fcaronte.aabrowser.web.DaznProxy
import com.fcaronte.aabrowser.web.MediaCommandScripts
import com.fcaronte.aabrowser.web.PageBridge
import com.fcaronte.aabrowser.web.UrlUtils
import com.fcaronte.aabrowser.web.VideoCover
import com.fcaronte.aabrowser.web.WebViewScriptRouter
import com.fcaronte.aabrowser.web.addCommonPageScripts
import com.fcaronte.aabrowser.utils.DiagnosticLog as Log
import org.json.JSONObject
import org.json.JSONTokener
import com.fcaronte.aabrowser.pages.LocalPlayer

/**
 * "Invia al cockpit": una WebView su un display virtuale che scrive nella [Surface] del cluster di Android Auto (o nel
 * codificatore della modalità diretta), con la stessa tecnica della Wide. È una pagina come le altre (stessi script, stesso
 * ponte, stesso AdBlock, stessi comandi di play e pausa): in più ha solo `cockpit-player.js`, perché qui nessuno può toccare lo
 * schermo e il video deve prenderselo tutto da sé. Il ponte non ha la sessione del player: i tasti al volante restano alla
 * Main o alla Wide. La WebView è sua e non di una scheda della Main: questa non compone niente quando è dietro. Solo thread
 * principale.
 */
class CockpitWebHost(
    private val context: Context,
    /** Fuori da Android Auto (modalità diretta) la finestra è di tipo presentazione privata, come quella della Main. */
    private val privateWindow: Boolean = false,
    /** Android Auto classico: durante una navigazione il cockpit a riposo non disegna. In modalità diretta il quadro è nostro e resta
     *  sempre libero, con le indicazioni (utente, 23/12/2026): lì la protezione è spenta. */
    private val navigationGuard: Boolean = true,
    /** Modalità diretta: con il quadro a riposo (ora e data o salvaschermo) la svolta di Maps/Waze si disegna sopra, in grande
     *  (utente, 23/12/2026). Un video mandato dall'utente resta sopra a tutto. */
    private val showNavigation: Boolean = false,
) {
    private var display: VirtualDisplay? = null
    private var presentation: Presentation? = null
    private var webView: WebView? = null
    private var shownGeneration = -1
    private var startedGeneration = -1
    private var pageHost: String? = null
    private val popups = PopupGuard.Attempts()
    private val main = Handler(Looper.getMainLooper())
    private val onCommand: (CockpitSource.Command) -> Unit = { command -> main.post { run(command) } }

    // Titolo e stato per la barra delle home, finché c'è un video
    private val readState = object : Runnable {
        override fun run() {
            val view = webView ?: return
            if (CockpitSource.url == null) return
            view.evaluateJavascript(STATE_SCRIPT) { result ->
                runCatching {
                    val state = JSONObject(JSONTokener(result).nextValue() as String)
                    if (CockpitSource.url != null) {
                        CockpitSource.report(
                            state.optString("title").removeSuffix(" - YouTube").take(120),
                            state.optBoolean("playing"),
                            VoiceCommands.isYouTubeUrl(view.url)
                        )
                    }
                }
            }
            main.postDelayed(this, 1000)
        }
    }

    // Navigazione in corso e nessun video mandato: il cockpit non disegna, così non copre la navigazione (utente, 23/12/2026)
    private var surface: Surface? = null
    private var suspendedForNavigation = false
    private val navListener: () -> Unit = { main.post { applyNavigationGuard(); updateNavCard() } }

    private var navCard: android.widget.LinearLayout? = null
    private var navArrow: android.widget.ImageView? = null
    private var navDistance: android.widget.TextView? = null
    private var navStreet: android.widget.TextView? = null
    private var navShown = false
    private var navCardWidthPx = 0
    private var navCardHeightPx = 0

    private fun buildNavCard(ctx: Context, width: Int, height: Int): android.widget.LinearLayout {
        navCardWidthPx = width
        navCardHeightPx = height
        val h = height.toFloat()
        val card = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            visibility = android.view.View.GONE
            isClickable = false
            isFocusable = false
            val pad = (h * 0.025f).toInt()
            setPadding(pad * 2, pad, pad * 3, pad)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xE6202124.toInt())
                cornerRadius = h * 0.04f
            }
        }
        // La freccia di Maps è un disegno scuro su fondo trasparente: bianca per leggersi sul fondo scuro della scheda
        val arrow = android.widget.ImageView(ctx).apply { setColorFilter(android.graphics.Color.WHITE, android.graphics.PorterDuff.Mode.SRC_IN) }
        val texts = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.VERTICAL }
        val distance = android.widget.TextView(ctx).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, h * 0.062f)
            setTextColor(android.graphics.Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = (width * 0.62f).toInt()
        }
        val street = android.widget.TextView(ctx).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, h * 0.046f)
            setTextColor(0xFFBDC1C6.toInt())
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = (width * 0.62f).toInt()
        }
        texts.addView(distance)
        texts.addView(street)
        val size = (h * 0.15f).toInt()
        card.addView(arrow, android.widget.LinearLayout.LayoutParams(size, size).apply { rightMargin = (h * 0.03f).toInt() })
        card.addView(texts)
        navArrow = arrow
        navDistance = distance
        navStreet = street
        return card
    }

    /** La scheda della svolta si vede solo a riposo (nessun video mandato) e con una navigazione in corso. */
    private fun updateNavCard() {
        val card = navCard ?: return
        (card.layoutParams as? FrameLayout.LayoutParams)?.let {
            it.gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
            val verticalMargin = (navCardHeightPx * 0.05f).toInt()
            it.leftMargin = 0
            it.rightMargin = 0
            it.topMargin = verticalMargin
            it.bottomMargin = 0
            card.layoutParams = it
        }
        val now = com.fcaronte.aabrowser.phone.NavCard.info.value
        val show = showNavigation && CockpitSource.url == null && now != null
        if (show && now != null) {
            navDistance?.text = now.distance
            navDistance?.visibility = if (now.distance.isBlank()) android.view.View.GONE else android.view.View.VISIBLE
            navStreet?.text = now.street
            navStreet?.visibility = if (now.street.isBlank()) android.view.View.GONE else android.view.View.VISIBLE
            navArrow?.visibility = if (now.arrow == null) android.view.View.GONE else android.view.View.VISIBLE
            now.arrow?.let { navArrow?.setImageBitmap(it) }
            card.visibility = android.view.View.VISIBLE
        } else {
            card.visibility = android.view.View.GONE
        }
        if (show != navShown) {
            navShown = show
            Log.i(TAG, if (show) "navigation on the cockpit: the turn card is drawn" else "navigation card off the cockpit")
        }
    }

    private fun applyNavigationGuard() {
        if (!navigationGuard) return
        val idleDuringNavigation = CockpitSource.url == null &&
            com.fcaronte.aabrowser.phone.NavCard.info.value != null
        val target = display ?: return
        if (idleDuringNavigation && !suspendedForNavigation) {
            suspendedForNavigation = true
            runCatching { target.surface = null }
            Log.i(TAG, "navigation on: the idle cockpit stops drawing")
        } else if (!idleDuringNavigation && suspendedForNavigation) {
            suspendedForNavigation = false
            surface?.takeIf { it.isValid }?.let { runCatching { target.surface = it } }
            Log.i(TAG, "navigation over or video sent: the cockpit draws again")
        }
    }

    /** La superficie del cluster è disponibile (o ha cambiato misure): crea tutto, o la riattacca. */
    fun attach(surface: Surface, width: Int, height: Int, dpi: Int) {
        if (!surface.isValid || width <= 0 || height <= 0) return
        this.surface = surface
        com.fcaronte.aabrowser.phone.NavCard.unlisten(navListener)
        com.fcaronte.aabrowser.phone.NavCard.listen(navListener)
        val existing = display
        if (existing != null) {
            runCatching {
                existing.surface = if (suspendedForNavigation) null else surface
                existing.resize(width, height, dpi)
            }.onFailure { Log.w(TAG, "attach: swap failed, recreating: $it") }.onSuccess { return }
            release()
        }
        val manager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val vd = manager.createVirtualDisplay(
            "CarWebCockpit", width, height, dpi, surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION
        )
        display = vd
        val target = vd.display ?: return
        presentation = object : Presentation(context, target) {
            override fun onCreate(savedInstanceState: Bundle?) {
                super.onCreate(savedInstanceState)
                if (privateWindow) window?.setType(WindowManager.LayoutParams.TYPE_PRIVATE_PRESENTATION)
                // Il contesto della presentazione (non quello di chi ci chiama): è quello che sta sul suo display
                val frame = FrameLayout(this.context)
                val view = buildWebView(this.context)
                webView = view
                frame.addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                if (showNavigation) {
                    val card = buildNavCard(this.context, width, height)
                    navCard = card
                    frame.addView(card, FrameLayout.LayoutParams(-2, -2, com.fcaronte.aabrowser.phone.NavCard.Position.TOP_CENTER.gravity).apply {
                        topMargin = (height * 0.05f).toInt()
                    })
                }
                setContentView(frame)
                showCurrent()
                updateNavCard()
            }
        }.also { it.show() }
        CockpitSource.addCommandListener(onCommand)
        Log.i(TAG, "attached ${width}x$height dpi=$dpi")
        applyNavigationGuard()
    }

    /** Mostra la pagina del [CockpitSource] se c'è, altrimenti la schermata a riposo. */
    fun showCurrent() {
        val view = webView ?: return
        val url = CockpitSource.url
        val generation = if (url == null) 0 else CockpitSource.generation
        if (generation == shownGeneration && view.url != null) return
        shownGeneration = generation
        main.post { applyNavigationGuard(); updateNavCard() }
        main.removeCallbacks(readState)
        if (url != null) main.postDelayed(readState, 1000)
        if (url == null) {
            // A riposo il quadro mostra ora, data e meteo (la pagina del salvaschermo), non la sola scritta
            view.loadUrl(com.fcaronte.aabrowser.saver.SaverCockpit.idleUrl(context))
            return
        }
        com.fcaronte.aabrowser.utils.BackgroundRest.wake("the cockpit")
        // YouTube riparte dal secondo giusto con il suo indirizzo; gli altri siti dopo il caricamento
        val from = CockpitSource.startSeconds
        view.loadUrl(if (from > 2 && VoiceCommands.isYouTubeUrl(url)) UrlUtils.youTubeAt(url, from) else url)
    }

    fun detach() {
        surface = null
        runCatching { display?.surface = null }
    }

    fun release() {
        com.fcaronte.aabrowser.phone.NavCard.unlisten(navListener)
        suspendedForNavigation = false
        navCard = null
        navShown = false
        CockpitSource.removeCommandListener(onCommand)
        main.removeCallbacksAndMessages(null)
        runCatching { webView?.destroy() }
        runCatching { presentation?.dismiss() }
        runCatching { display?.release() }
        webView = null
        presentation = null
        display = null
        shownGeneration = -1
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWebView(viewContext: Context): WebView = WebView(viewContext).apply {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            loadWithOverviewMode = true
            useWideViewPort = true
            mediaPlaybackRequiresUserGesture = false
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        addCommonPageScripts(context, wide = true)
        // Il salvaschermo mostrato qui (YouTube incorporato) ha i suoi trucchi per togliere titolo e tasti
        addSaverYouTubeScripts(context, SaverScreen.MAIN)
        addJavascriptInterface(bridge(this), "AndroidBridge")
        webViewClient = client
        webChromeClient = console
    }

    private fun bridge(view: WebView) = object : PageBridge() {
        override val serviceContext: Context get() = context
        override val textContext: Context get() = AppLocale.wrap(context)
        override fun hostOfPage(): String? = pageHost
        override val guardAttempts: PopupGuard.Attempts get() = popups
        override val mediaSession: MediaSessionManager? get() = null
        override val logTag: String get() = "CockpitBridge"

        // Il cockpit non si tocca: niente schede o finestre nuove
        override fun recentTapFor(action: String): Boolean = false
        override fun openTab(url: String) = Unit
        override fun openLinkTab(url: String) = Unit
        override fun openPopupWindow(url: String) = Unit

        @JavascriptInterface
        @Suppress("unused")
        fun onStartAdBlock() {
            view.post {
                WebViewScriptRouter.injectYouTubeAdBlockIfNeeded(view, view.url, AdBlockSettings.isYouTubeEnabled.value)
            }
        }
    }

    private val client = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            if (request.isForMainFrame) pageHost = request.url.host
            // La pagina del video di CarWeb Media e i suoi file (dati col token, come nelle altre schermate)
            LocalPlayer.intercept(context, request)?.let { return it }
            if (AdBlockHost.shouldBlock(request.url.toString(), pageHost)) return AdBlockHost.blockedResponse(request)
            return DaznProxy.preflightResponse(request) ?: super.shouldInterceptRequest(view, request)
        }

        // Solo pagine web (niente app da aprire), e niente pagine pubblicitarie
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val url = request.url.toString()
            if (!UrlUtils.isWebUrl(url)) return true
            return request.isForMainFrame &&
                !PopupGuard.allowsNavigation(url, pageHost, request.hasGesture(), request.isRedirect, popups)
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            pageHost = Uri.parse(url).host
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (CockpitSource.url == null) return
            // Gli stessi script per sito delle altre schermate (AdBlock di YouTube, qualità, avvio con l'audio)
            WebViewScriptRouter.routeAndInject(
                webView = view,
                urlString = url,
                isYouTubeAdBlockEnabled = AdBlockSettings.isYouTubeEnabled.value,
                forceMaxYouTubeQuality = AppSettings.forceMaxYouTubeQuality.value,
                youtubeQuality = AppSettings.youtubeQuality.value,
                autoplayMedia = true,
                displayScale = AppSettings.displayScale.value,
                desktopScale = AppSettings.desktopScale.value,
                isDesktopMode = false,
                isTabActive = true
            )
            view.evaluateJavascript(VideoCover.script(context, CockpitSource.fit, sound = true), null)
            startPlayback(view)
        }

        // Il motore della pagina è caduto: senza questo Android chiude tutta l'app
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            Log.w(TAG, "page engine gone, crashed=${detail.didCrash()}")
            release()
            CockpitSource.stop()
            return true
        }
    }

    // Una volta per video mandato: il secondo da cui ripartire (YouTube l'ha già nell'indirizzo) e play, due volte come nella ripresa
    private fun startPlayback(view: WebView) {
        val generation = CockpitSource.generation
        if (generation == startedGeneration) return
        startedGeneration = generation
        val from = CockpitSource.startSeconds
        val seek = from > 2 && !VoiceCommands.isYouTubeUrl(view.url)
        main.postDelayed({
            if (seek) view.evaluateJavascript(MediaCommandScripts.getSeekScript((from * 1000).toLong()), null)
            view.evaluateJavascript(MediaCommandScripts.PLAY_SCRIPT.trimIndent(), null)
        }, 500)
        main.postDelayed({ view.evaluateJavascript(MediaCommandScripts.PLAY_SCRIPT.trimIndent(), null) }, 2500)
    }

    private fun run(command: CockpitSource.Command) {
        val view = webView ?: return
        when (command) {
            CockpitSource.Command.TOGGLE -> view.evaluateJavascript("!!(document.querySelector('video') || {}).paused") { paused ->
                val script = if (paused == "true") MediaCommandScripts.PLAY_SCRIPT else MediaCommandScripts.PAUSE_SCRIPT
                view.evaluateJavascript(script.trimIndent(), null)
            }
            CockpitSource.Command.PREVIOUS -> view.evaluateJavascript(MediaCommandScripts.PREVIOUS_SCRIPT.trimIndent(), null)
            CockpitSource.Command.NEXT -> view.evaluateJavascript(MediaCommandScripts.NEXT_SCRIPT.trimIndent(), null)
            CockpitSource.Command.BACK -> seekBy(view, -10)
            CockpitSource.Command.FORWARD -> seekBy(view, 10)
            CockpitSource.Command.FIT ->
                view.evaluateJavascript("window.__aabCockpit && window.__aabCockpit.fit('${CockpitSource.fit}')", null)
        }
    }

    private fun seekBy(view: WebView, seconds: Int) {
        view.evaluateJavascript("(document.querySelector('video') || {}).currentTime") { result ->
            val now = result?.toDoubleOrNull() ?: return@evaluateJavascript
            val to = ((now + seconds).coerceAtLeast(0.0) * 1000).toLong()
            view.evaluateJavascript(MediaCommandScripts.getSeekScript(to), null)
        }
    }

    private val console = object : WebChromeClient() {
        override fun onConsoleMessage(message: ConsoleMessage): Boolean {
            val text = message.message()
            if (text.startsWith(LOG_PREFIX) || text.startsWith("AABrowser AdBlock:")) Log.i(TAG, text.take(200))
            return true
        }
    }

    private companion object {
        const val TAG = "CockpitWebHost"
        const val LOG_PREFIX = "AABrowser Cockpit: "
        const val STATE_SCRIPT = "(function(){var v=document.querySelector('video[data-aab-cockpit]')||document.querySelector('video');" +
            "return JSON.stringify({title:document.title,playing:!!v&&!v.paused})})()"
        const val IDLE_PAGE = "<html><body style='margin:0;background:#101010;color:#fff;font-family:sans-serif;" +
            "display:flex;align-items:center;justify-content:center;height:100vh'>" +
            "<div style='font-size:20vh;font-weight:bold'>CarWeb</div></body></html>"
    }
}
