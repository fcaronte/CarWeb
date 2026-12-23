package com.fcaronte.aabrowser.ui
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.fcaronte.aabrowser.web.DesktopSpoofScripts
import com.fcaronte.aabrowser.web.MediaCommandScripts
import com.fcaronte.aabrowser.web.SpotifyScripts
import com.fcaronte.aabrowser.web.SpotifyResumer
import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.net.http.SslError
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.key
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.fcaronte.aabrowser.mediaservice.MediaSessionManager
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.adblock.AdBlockHost
import com.fcaronte.aabrowser.smartphone.VirtualApps
import com.fcaronte.aabrowser.utils.AppLog
import com.fcaronte.aabrowser.web.DaznManager
import com.fcaronte.aabrowser.web.DaznProxy
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.adblock.PopupGuard
import com.fcaronte.aabrowser.web.SitePermissionPrompts
import com.fcaronte.aabrowser.web.SslErrorPrompts
import com.fcaronte.aabrowser.web.UrlUtils
import com.fcaronte.aabrowser.player.MediaVoice
import com.fcaronte.aabrowser.voice.ResumeGate
import com.fcaronte.aabrowser.voice.VoiceCommandRouter
import com.fcaronte.aabrowser.voice.VoiceCommands
import com.fcaronte.aabrowser.web.WebViewScriptRouter
import com.fcaronte.aabrowser.web.YouTubeManager
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * The WebViewClient of a Main tab: remembers the page, applies the user agent and theme at page start, decides which links open
 * (virtual apps, intents, PopupGuard, DAZN, store links), answers some requests itself (local player, AdBlock, DAZN CORS), reports
 * SSL errors and render crashes, and injects the page scripts when the page is done. What lives in the composable's state is
 * reached through the small functions passed in.
 */
@SuppressLint("MissingOnRenderProcessGone")
internal class BrowserWebViewClient(
    private val context: Context,
    private val tabId: String,
    private val pageHost: AtomicReference<String?>,
    private val popupAttempts: PopupGuard.Attempts,
    private val mediaSessionManager: MediaSessionManager?,
    private val sslPrompts: SslErrorPrompts,
    private val sitePrompts: SitePermissionPrompts,
    private val syntheticTap: AtomicBoolean,
    private val lastRenderCrashAt: AtomicLong,
    private val isAppDark: Boolean,
    private val isTabActive: Boolean,
    private val inCar: Boolean,
    private val actualDisplayScale: Float,
    private val actualDesktopScale: Float,
    private val currentIsTabActive: () -> Boolean,
    private val currentOpenVirtualApp: (String) -> Unit,
    private val daznDesktopForced: () -> Boolean,
    private val setDaznDesktopForced: (Boolean) -> Unit,
    private val cancelJsDialog: () -> Unit,
    private val updateMediaCapabilities: (String?) -> Unit,
    private val isDaznUrl: (String?) -> Boolean,
    private val needsDesktopForUrl: (String?) -> Boolean,
    private val autoplayMedia: () -> Boolean,
    private val darkPages: () -> Boolean,
    private val isYouTubeAdBlockEnabled: () -> Boolean,
    private val forceMaxYouTubeQuality: () -> Boolean,
    private val youtubeQuality: () -> String,
    private val onPageFinished: (String) -> Unit,
    private val setLastReportedUrl: (String?) -> Unit,
    private val clearWebViewReference: () -> Unit,
    private val bumpWebViewGeneration: () -> Unit,
) : WebViewClient() {
    // Comando vocale "metti …" su questa scheda: su YouTube il video parte anche con l'autoplay spento
    private var voiceAutoplay = false

    // YouTube cambia pagina senza ricaricare: l'URL vero serve al ricordo della ripresa
    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
        if (!url.isNullOrEmpty()) liveTabUrls[tabId] = url
        super.doUpdateVisitedHistory(view, url, isReload)
    }

    override fun onPageStarted(
        view: WebView?,
        url: String?,
        favicon: android.graphics.Bitmap?
    ) {
        pageHost.set(url?.let { Uri.parse(it).host })

        // Nuova pagina: il media della precedente non esiste più
        mediaSessionManager?.releaseMediaFocus()
        updateMediaCapabilities(url)
        // e neanche le sue richieste in attesa di un avviso di certificato o di un permesso
        sslPrompts.cancelAll()
        sitePrompts.onPageStarted(url)
        cancelJsDialog()

        if (!VoiceCommands.isYouTubeUrl(url)) voiceAutoplay = false
        // Video condiviso dal telefono con "Condividi su CarWeb": parte da solo, come con "metti …"
        if (currentIsTabActive() &&
            VoiceCommandRouter.consumeAutoplay(VoiceCommandRouter.Target.MAIN, url)
        ) {
            voiceAutoplay = true
        }
        // Ripresa all'apertura della Main (video di YouTube, YouTube Music, Spotify): niente tocco richiesto
        if (currentIsTabActive() && ResumeGate.mayResume(inCar) && VoiceCommandRouter.isResumeTarget(VoiceCommandRouter.Target.MAIN, url)) {
            voiceAutoplay = true
        }
        // Chiesto dall'utente (a voce, o un video condiviso): parte anche se suona la Wide
        if (voiceAutoplay) mediaSessionManager?.userTookOver()
        // Le pagine di CarWeb Media partono solo se glielo si chiede (tocco o comando vocale)
        view?.settings?.mediaPlaybackRequiresUserGesture =
            !autoplayMedia() && !isDaznUrl(url) && !voiceAutoplay && !LocalPlayer.isPlayerUrl(url)
        if (needsDesktopForUrl(url)) {
            view?.let { webView ->
                val ua = setDesktopUserAgent(webView, context)
                val chromeVersionRegex = Regex("Chrome/([0-9.]+)")
                val chromeVersion = chromeVersionRegex.find(ua)?.groups?.get(1)?.value ?: "152.0.0.0"
                webView.evaluateJavascript(DesktopSpoofScripts.getDesktopSpoofScript(chromeVersion), null)
            }
        } else {
            view?.let { setMobileUserAgent(it, context) }
        }

        // Re-applichiamo i settings del tema ad ogni cambio pagina per sicurezza
        view?.let {
            if (isAppDark) {
                if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
                    WebSettingsCompat.setForceDark(it.settings, WebSettingsCompat.FORCE_DARK_ON)
                }
                if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                    WebSettingsCompat.setAlgorithmicDarkeningAllowed(it.settings, darkPages())
                }
            }
        }
    }

    override fun shouldOverrideUrlLoading(
        view: WebView?,
        request: WebResourceRequest?
    ): Boolean {
        val uri = request?.url?.toString() ?: ""
        // Altre App: l'app scelta si apre sul display virtuale. Solo dalla pagina "Altre App" di CarWeb
        // e dopo un tocco: da un sito qualunque non si aprono app del telefono
        if (uri.startsWith(VirtualApps.SCHEME)) {
            if (request?.isForMainFrame == true && request.hasGesture() && LocalPlayer.isAppsUrl(view?.url)) {
                VirtualApps.packageOf(uri)?.let { currentOpenVirtualApp(it) }
            }
            return true
        }
        if (com.fcaronte.aabrowser.phone.PhoneCalls.fromLink(
                context, uri, request?.isForMainFrame == true, request?.hasGesture() == true
            )
        ) return true
        if (uri.startsWith("intent://")) {
            // Solo dalla pagina principale e solo verso indirizzi web: un iframe (es. una
            // pubblicità) con ripiego "javascript:" faceva eseguire il suo codice nella pagina
            if (request?.isForMainFrame != true) return true
            UrlUtils.intentFallbackUrl(uri)?.let { targetUrl ->
                if (targetUrl.contains("dazn.com", ignoreCase = true)) {
                    setDaznDesktopForced(true)
                    view?.let { setDesktopUserAgent(it, context) }
                }
                view?.loadUrl(targetUrl)
            }
            return true
        }
        // Pagine pubblicitarie, e la pagina che va altrove subito dopo un pop-up: si resta qui
        if (request?.isForMainFrame == true && !PopupGuard.allowsNavigation(
                uri, pageHost.get(), request.hasGesture(), request.isRedirect, popupAttempts
            )
        ) {
            return true
        }
        if (uri.contains("dazn.com", ignoreCase = true) && (uri.contains("/watch/") || uri.contains("/event/") || uri.contains("/video/"))) {
            if (!daznDesktopForced()) {
                setDaznDesktopForced(true)
                view?.let { setDesktopUserAgent(it, context) }
                view?.loadUrl(uri)
                return true
            }
        }
        if (UrlUtils.isStoreUrl(uri)) {
            AppLog.d("BrowserScreen", "Blocked store link: $uri")
            return true
        }
        return false
    }

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?
    ): WebResourceResponse? {
        // Prima che la pagina nuova esegua i suoi script (onPageStarted arriva dopo)
        if (request?.isForMainFrame == true) pageHost.set(request.url?.host)

        // Lettore locale dell'app (https://player.local/): pagina e file della cartella scelta
        LocalPlayer.intercept(context, request)?.let { return it }

        val urlString = request?.url?.toString() ?: ""
        if (AdBlockHost.shouldBlock(urlString, pageHost.get())) {
            return AdBlockHost.blockedResponse(request)
        }

        // DAZN: risposta alle richieste CORS "OPTIONS" delle sue chiamate: solo DAZN, col dominio esatto (DaznProxy)
        DaznProxy.preflightResponse(request)?.let { return it }

        return super.shouldInterceptRequest(view, request)
    }

    override fun onReceivedHttpError(
        view: WebView?,
        request: WebResourceRequest?,
        errorResponse: WebResourceResponse?
    ) {
        val requestUrl = request?.url ?: return
        if (
            requestUrl.host.equals("api.playback.indazn.com", ignoreCase = true) &&
            requestUrl.path.equals("/v5/Playback", ignoreCase = true)
        ) {
            val safeHeaders = errorResponse?.responseHeaders.orEmpty()
                .filterKeys { key ->
                    key.equals("Server", ignoreCase = true) ||
                            key.equals("X-Cache", ignoreCase = true) ||
                            key.equals("X-Amz-Cf-Pop", ignoreCase = true) ||
                            key.equals("X-Amz-Cf-Id", ignoreCase = true)
                }
            AppLog.e(
                "DaznPlayback",
                "WebView playback HTTP error status=${errorResponse?.statusCode} " +
                        "headers=${JSONObject(safeHeaders)}"
            )
        }
        super.onReceivedHttpError(view, request, errorResponse)
    }

    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
        if (handler == null || error == null) {
            handler?.cancel()
            return
        }
        sslPrompts.onSslError(handler, error)
    }

    override fun onRenderProcessGone(
        view: WebView?,
        detail: android.webkit.RenderProcessGoneDetail?
    ): Boolean {
        AppLog.e("##BrowserScreen", "Render process gone (crash=${detail?.didCrash()}): tab $tabId")
        val now = SystemClock.uptimeMillis()
        val again = now - lastRenderCrashAt.getAndSet(now) < RENDER_CRASH_RETRY_MS
        // La pagina non c'è più: con lei il player e le richieste in attesa
        mediaSessionManager?.releaseMediaFocus()
        sslPrompts.cancelAll()
        sitePrompts.cancelAll()
        cancelJsDialog()
        view?.let {
            (it.parent as? ViewGroup)?.removeView(it)
            it.destroy()
        }
        clearWebViewReference()
        if (!again) bumpWebViewGeneration()
        return true
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        if (url != null) {
            // La WebView chiama questo metodo anche per una navigazione annullata, con il suo
            // indirizzo (indietro toccato prima che la pagina rispondesse, link bloccato): la
            // scheda annota solo la pagina che la WebView sta davvero mostrando
            if (view?.url == url) {
                if (LocalPlayer.isPlayerUrl(url)) com.fcaronte.aabrowser.pages.UiScale.apply(view, AppSettings.uiScale.value, force = true)
                setLastReportedUrl(url)
                com.fcaronte.aabrowser.utils.StartupClock.pageFinished()
                // Niente updateMediaCapabilities qui: i tasti predefiniti li mette onPageStarted
                // e a pagina caricata li aggiorna la pagina stessa (Media Session, playlist YouTube)
                onPageFinished(url)
            }
            AppLog.d("##BrowserScreen", "onPageFinished: ${safeUrlForLog(url)}")

            view?.let { webView ->
                if (url.contains("dazn.com", ignoreCase = true)) {
                    webView.evaluateJavascript(
                        DaznManager.getClickInterceptorScript(),
                        null
                    )
                }
                // Ripristina la velocità YouTube salvata lato Android
                if (url.contains("youtube.com", ignoreCase = true) &&
                    !url.contains("music.youtube.com", ignoreCase = true)) {
                    val savedSpeed = AppSettings.getYouTubeSpeed(context)
                    webView.evaluateJavascript(
                        "localStorage.setItem('yt-custom-speed', '$savedSpeed');",
                        null
                    )
                    AppLog.d("YouTubeSpeed", "Restored playback speed = $savedSpeed")
                }
                // Ripresa all'apertura: la pagina è pronta, si preme play (due tentativi: Spotify è lento)
                if (currentIsTabActive() && LocalPlayer.isPlayerUrl(url) &&
                    VoiceCommandRouter.isResumeTarget(VoiceCommandRouter.Target.MAIN, url)
                ) {
                    // La pagina di CarWeb Media riprende da sola (MediaVoice): niente tasto play premuto da fuori
                    VoiceCommandRouter.finishResume(VoiceCommandRouter.Target.MAIN)
                } else if (currentIsTabActive() && ResumeGate.mayResume(inCar) &&
                    runCatching { java.net.URI(url).host }.getOrNull() == "open.spotify.com" &&
                    VoiceCommandRouter.takeResume(VoiceCommandRouter.Target.MAIN, url)
                ) {
                    // Spotify: l'audio parte solo con un tocco vero sul tasto play della barra (un click da script non basta)
                    SpotifyResumer.start(webView, if (inCar) "car" else "phone") { synthetic -> syntheticTap.set(synthetic) }
                    webView.postDelayed({ VoiceCommandRouter.finishResume(VoiceCommandRouter.Target.MAIN) }, 16000)
                } else if (currentIsTabActive() && ResumeGate.mayResume(inCar) &&
                    VoiceCommandRouter.takeResume(VoiceCommandRouter.Target.MAIN, url)
                ) {
                    // Non più 3000/7000 ms (04/12/2026, richiesta dell'utente): quell'attesa era pensata per
                    // Spotify (quando condivideva questo ramo), che ora ha il suo ramo a parte qui sopra con i
                    // suoi tempi. Su un video o un sito normale la pagina è già pronta a onPageFinished, e
                    // aspettare di più regalava inutilmente qualche secondo alla ripresa automatica di sistema
                    // di Android Auto, che nel frattempo avvia un altro lettore (es. Spotify)
                    webView.settings.mediaPlaybackRequiresUserGesture = false
                    val script = MediaCommandScripts.PLAY_SCRIPT.trimIndent()
                    webView.postDelayed({ webView.evaluateJavascript(script, null) }, 500)
                    webView.postDelayed({
                        webView.evaluateJavascript(script, null)
                        VoiceCommandRouter.finishResume(VoiceCommandRouter.Target.MAIN)
                    }, 2500)
                }
                // Ricerca su Spotify: il testo si scrive nel campo (la pagina non lo prende dall'indirizzo)
                if (currentIsTabActive()) {
                    VoiceCommandRouter.consumeSearchFill(VoiceCommandRouter.Target.MAIN, url)?.let { (query, play) ->
                        if (play) mediaSessionManager?.userTookOver()
                        webView.evaluateJavascript(SpotifyScripts.getFillSearchScript(query, play), null)
                        com.fcaronte.aabrowser.web.SpotifyTap.watch(webView, { synthetic -> syntheticTap.set(synthetic) })
                        for (delay in longArrayOf(4000, 12000, 25000)) {
                            webView.postDelayed({
                                webView.evaluateJavascript(SpotifyScripts.SPOTIFY_STATE_SCRIPT) { state ->
                                    android.util.Log.i("SpotifyFill", "after ${delay / 1000} s: $state")
                                }
                            }, delay)
                        }
                    }
                }
                // Ricerca del comando vocale "metti …": parte il primo risultato
                if (currentIsTabActive() && VoiceCommandRouter.consumePlayFirstResult(
                        VoiceCommandRouter.Target.MAIN, url
                    )
                ) {
                    voiceAutoplay = true
                    mediaSessionManager?.userTookOver()
                    webView.settings.mediaPlaybackRequiresUserGesture = false
                    webView.evaluateJavascript(YouTubeManager.getPlayFirstResultScript(), null)
                }
                WebViewScriptRouter.routeAndInject(
                    webView = webView,
                    urlString = url,
                    isYouTubeAdBlockEnabled = isYouTubeAdBlockEnabled(),
                    forceMaxYouTubeQuality = forceMaxYouTubeQuality(),
                    youtubeQuality = youtubeQuality(),
                    autoplayMedia = autoplayMedia() || voiceAutoplay,
                    displayScale = actualDisplayScale,
                    desktopScale = actualDesktopScale,
                    isDesktopMode = needsDesktopForUrl(url),
                    isTabActive = isTabActive
                )
            }
        }
    }
}
