package com.fcaronte.aabrowser.car
import com.fcaronte.aabrowser.car.WideScreen.Companion.MAX_USER_AGENT_RELOADS
import com.fcaronte.aabrowser.car.WideScreen.Companion.IN_WIDE_SCRIPT
import com.fcaronte.aabrowser.car.WideScreen.Companion.WIDE_DESKTOP_SCALE
import com.fcaronte.aabrowser.car.WideScreen.Companion.HOME
import com.fcaronte.aabrowser.car.WideScreen.Companion.INPUT_POPUP_TIMEOUT_MS
import com.fcaronte.aabrowser.car.WideScreen.Companion.TAG
import com.fcaronte.aabrowser.car.WideScreen.Companion.WIDE_DISPLAY_SCALE
import com.fcaronte.aabrowser.web.DesktopSpoofScripts
import com.fcaronte.aabrowser.web.InputScripts
import com.fcaronte.aabrowser.web.MediaCommandScripts
import com.fcaronte.aabrowser.web.PageGestureScripts
import com.fcaronte.aabrowser.web.SpotifyScripts
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Message
import android.os.SystemClock
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.settings.AdBlockSettings
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.smartphone.VirtualAppAudio
import com.fcaronte.aabrowser.smartphone.VirtualApps
import com.fcaronte.aabrowser.adblock.AdBlockHost
import com.fcaronte.aabrowser.adblock.AdBlockJavascript
import com.fcaronte.aabrowser.utils.AppLog
import com.fcaronte.aabrowser.web.BrowserJavascript
import com.fcaronte.aabrowser.input.BtInputRouter
import com.fcaronte.aabrowser.web.DaznManager
import com.fcaronte.aabrowser.web.DaznProxy
import com.fcaronte.aabrowser.web.GoogleLoginManager
import com.fcaronte.aabrowser.web.JsDialogRequest
import com.fcaronte.aabrowser.pages.HomeApi
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.adblock.PopupGuard
import com.fcaronte.aabrowser.web.SponsorBlock
import com.fcaronte.aabrowser.update.UpdateManager
import com.fcaronte.aabrowser.web.UrlUtils
import com.fcaronte.aabrowser.web.VideoFit
import com.fcaronte.aabrowser.voice.VoiceCommandRouter
import com.fcaronte.aabrowser.voice.VoiceCommands
import com.fcaronte.aabrowser.web.WebViewScriptRouter
import com.fcaronte.aabrowser.web.YouTubeManager
import org.json.JSONObject
import java.io.ByteArrayInputStream

/** The WebView of a page of the Wide (settings, clients, bridge, downloads, popups); [secondary] is the second page of the two-page split. */
// [secondary]: la seconda pagina dello schermo diviso a due pagine (con la sua sessione multimediale)
internal fun WideScreen.buildPageWebView(ctx: Context, secondary: Boolean, popupOverlay: FrameLayout): WebView = WebView(ctx).apply {
    val msm = if (secondary) mediaSessionManagerB else mediaSessionManager
    settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        loadWithOverviewMode = true
        useWideViewPort = true
        setSupportZoom(true)
        builtInZoomControls = true
        displayZoomControls = false
        mediaPlaybackRequiresUserGesture = !AppSettings.autoplayMedia.value
        applyDarkMode(this)
    }

    CookieManager.getInstance().setAcceptCookie(true)
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

    msm.connect()
    msm.apply {
        onPlay = { evaluateJavascript(MediaCommandScripts.PLAY_SCRIPT.trimIndent(), null); postDelayed({ evaluateJavascript(SpotifyScripts.SPOTIFY_COMMAND_STATE_SCRIPT) { r -> if (r != null && r != "\"none\"" && r != "null") android.util.Log.i("SpotifyCmd", r) } }, 500) }
        onPause = { evaluateJavascript(MediaCommandScripts.PAUSE_SCRIPT.trimIndent(), null); postDelayed({ evaluateJavascript(SpotifyScripts.SPOTIFY_COMMAND_STATE_SCRIPT) { r -> if (r != null && r != "\"none\"" && r != "null") android.util.Log.i("SpotifyCmd", r) } }, 500) }
        onStop = { evaluateJavascript(MediaCommandScripts.STOP_SCRIPT.trimIndent(), null) }
        onSkipToNext = { evaluateJavascript(MediaCommandScripts.NEXT_SCRIPT.trimIndent(), null) }
        onSkipToPrevious = { evaluateJavascript(MediaCommandScripts.PREVIOUS_SCRIPT.trimIndent(), null) }
        onSeekTo = { pos -> evaluateJavascript(MediaCommandScripts.getSeekScript(pos), null) }
        singleVideoAsTracks = {
            AppSettings.youtubeVideoSkip.value && VoiceCommands.isYouTubeUrl("https://$pageHost/")
        }
    }
    // Titolo della pagina finché il sito non invia i metadati del media
    msm.fallbackTitle = { title }

    // Script all'inizio di ogni pagina. L'AdBlock di YouTube NON va qui:
    // lo inietta WebViewScriptRouter solo sui domini YouTube.
    if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
        WebViewCompat.addDocumentStartJavaScript(this, BrowserJavascript.getLifecycleAndMetadataScript(), setOf("*"))
        WebViewCompat.addDocumentStartJavaScript(this, GoogleLoginManager.getGoogleOauthFixScript(), setOf("*"))
        WebViewCompat.addDocumentStartJavaScript(this, GoogleLoginManager.getPopupInterceptorScript(), setOf("*"))
        // Prima del player di YouTube: toglie i dati delle pubblicità (riserva: lo script a pagina finita)
        WebViewCompat.addDocumentStartJavaScript(
            this,
            AdBlockJavascript.getYouTubeAdPruneScript(),
            AdBlockJavascript.YOUTUBE_ORIGINS
        )
        // Previene lo scroll/focus automatico verso la playlist in basso su piccolo schermo
        WebViewCompat.addDocumentStartJavaScript(
            this,
            YouTubeManager.getPreventPlaylistScrollScript(),
            AdBlockJavascript.YOUTUBE_ORIGINS
        )
        // SponsorBlock: salta sponsor e le altre parti scelte (chiede le categorie al ponte)
        WebViewCompat.addDocumentStartJavaScript(
            this,
            SponsorBlock.script(carContext),
            AdBlockJavascript.YOUTUBE_ORIGINS
        )
        // Le pagine di CarWeb nella Wide sanno di esserlo: la loro barra in alto lascia libero l'angolo del tasto
        // che l'host vuole per forza (player.css, .in-wide)
        WebViewCompat.addDocumentStartJavaScript(this, IN_WIDE_SCRIPT, setOf("https://player.local", "https://home.local"))
        WebViewCompat.addDocumentStartJavaScript(this, DaznManager.getAuthProxyScript(), setOf("https://www.dazn.com"))
        // Aggiungi anche lo script per salvare l'elemento attivo
        WebViewCompat.addDocumentStartJavaScript(this, InputScripts.getAutoSaveActiveElementScript(), setOf("*"))
        // Blocca il doppio tap to zoom in tutte le pagine
        WebViewCompat.addDocumentStartJavaScript(this, PageGestureScripts.getDisableDoubleTapScript(), setOf("*"))
        // Video dei siti a schermo intero: Adatta, Riempi o Allunga (VideoFit)
        WebViewCompat.addDocumentStartJavaScript(this, VideoFit.script(carContext), setOf("*"))
        // Identità desktop completa (platform, userAgentData, ...) prima degli script del sito,
        // solo sulle pagine chieste con lo user agent desktop: la Wide cambia sito nella stessa
        // WebView e da onPageStarted lo script arriva tardi (WhatsApp Web lo controlla subito)
        WebViewScriptRouter.installedChromeVersion(ctx)?.let { chromeVersion ->
            WebViewCompat.addDocumentStartJavaScript(
                this,
                DesktopSpoofScripts.getDesktopSpoofScriptForDesktopUa(chromeVersion),
                setOf("*")
            )
        }
    }

    addJavascriptInterface(
        object {
            @JavascriptInterface
            @Suppress("unused")
            fun onVideoStarted(time: Float) {
                AppLog.d("WideScreenBridge", "onVideoStarted time=$time")
                @Suppress("DEPRECATION")
                msm.updatePlaybackState(
                    PlaybackStateCompat.STATE_PLAYING,
                    (time * 1000).toLong(),
                    1.0f,
                    isPlaybackStart = true
                )
            }

            @JavascriptInterface
            @Suppress("unused")
            fun onMediaTimeUpdate(time: Float, speed: Float, isPlaying: Boolean) {
                AppLog.d("WideScreenBridge", "onMediaTimeUpdate time=$time, speed=$speed, isPlaying=$isPlaying")
                @Suppress("DEPRECATION")
                msm.updatePlaybackState(
                    if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                    (time * 1000).toLong(),
                    speed
                )
            }

            @JavascriptInterface
            @Suppress("unused")
            fun onMediaStatusChanged(isPlaying: Boolean, time: Float, speed: Float) {
                AppLog.d("WideScreenBridge", "onMediaStatusChanged isPlaying=$isPlaying, time=$time, speed=$speed")
                @Suppress("DEPRECATION")
                msm.updatePlaybackState(
                    if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                    (time * 1000).toLong(),
                    speed,
                    isPlaybackStart = isPlaying
                )
            }

            @JavascriptInterface
            @Suppress("unused")
            fun updateMediaMetadata(title: String, artist: String, albumArtUrl: String, duration: Float) {
                AppLog.d("WideScreenBridge", "updateMediaMetadata title='$title', artist='$artist', duration=$duration")
                msm.updateMetadata(
                    title,
                    artist,
                    albumArtUrl,
                    (duration * 1000).toLong()
                )
            }

            @JavascriptInterface
            @Suppress("unused")
            fun recMediaStatus(jsonStr: String) {
                try {
                    val json = JSONObject(jsonStr)
                    val title = json.optString("track", "")
                    val artist = json.optString("artist", "")
                    val position = json.optLong("position", 0L)
                    val duration = json.optLong("duration", 0L)
                    val isPlaying = json.optBoolean("playing", false)

                    var coverUrl = json.optString("cover", "")
                    coverUrl = coverUrl.replace("00004851", "0000b273")
                    android.util.Log.i("SpotifyState", "playing=$isPlaying position=${position / 1000}s duration=${duration / 1000}s src=${json.optString("src")}")

                    val lowerTitle = title.lowercase()
                    val ignoredTitles = listOf("buonasera", "buongiorno", "buon pomeriggio", "good evening", "good morning", "spotify", "home", "search", "cerca")
                    if (title.isNotEmpty() && !ignoredTitles.any { lowerTitle.contains(it) }) {
                        msm.updateMetadata(title, artist, coverUrl, duration)
                        msm.updatePlaybackState(
                            if (isPlaying) PlaybackStateCompat.STATE_PLAYING
                            else PlaybackStateCompat.STATE_PAUSED,
                            position,
                            1.0f
                        )
                    }
                } catch (e: Exception) {
                    AppLog.e("WideScreenBridge", "Error parsing media status", e)
                }
            }

            @JavascriptInterface
            @Suppress("unused")
            fun updateMediaCapabilities(canSeek: Boolean, canSkipNext: Boolean, canSkipPrevious: Boolean) {
                msm.setPlaybackCapabilities(canSeek, canSkipNext, canSkipPrevious)
            }

            @JavascriptInterface
            @Suppress("unused")
            fun onMetadataUpdated(title: String, faviconUrl: String, currentUrl: String) {}

            // DAZN: chiamate di autenticazione/playback fatte lato app (thread del ponte, bloccante)
            @JavascriptInterface
            @Suppress("unused")
            fun proxyFetch(
                urlString: String,
                method: String,
                headersJson: String,
                body: String?,
                requestUserAgent: String
            ): String = DaznProxy.proxyFetch(
                carContext, pageHost, urlString, method, headersJson, body, requestUserAgent
            )

            // Velocità di YouTube scelta dall'utente: la stessa della Main (che a ogni pagina
            // YouTube la rimette nel localStorage, condiviso tra le due WebView)
            @JavascriptInterface
            @Suppress("unused")
            fun saveYouTubeSpeed(speed: Float) {
                AppSettings.setYouTubeSpeed(carContext, speed)
            }

            // Lo chiede lo script dei dati del player di YouTube all'inizio della pagina
            @JavascriptInterface
            @Suppress("unused")
            fun isYouTubeAdPruneOn(): Boolean = AdBlockSettings.isYouTubePruneOn(pageHost)

            // DAZN: al clic su un evento passa alla modalità desktop
            @JavascriptInterface
            @Suppress("unused")
            fun onDaznEventClicked(eventUrl: String) {
                post {
                    if (!daznDesktopForced) {
                        daznDesktopForced = true
                        WebViewScriptRouter.setDesktopUserAgent(this@apply, carContext)
                        if (eventUrl.startsWith("http")) {
                            this@buildPageWebView.loadUrl(eventUrl)
                        } else {
                            this@apply.reload()
                        }
                    }
                }
            }

            // Chiamato dagli script quando serve l'AdBlock di YouTube
            @JavascriptInterface
            @Suppress("unused")
            fun onStartAdBlock() {
                post {
                    WebViewScriptRouter.injectYouTubeAdBlockIfNeeded(
                        this@apply,
                        this@apply.url,
                        AdBlockSettings.isYouTubeEnabled.value
                    )
                }
            }

            @JavascriptInterface
            @Suppress("unused")
            fun onStartInput() {
                post {
                    if (SystemClock.uptimeMillis() < suppressInputPopupUntil || isPageCovered() || BtInputRouter.capturing) return@post
                    popupOverlay.visibility = View.VISIBLE
                    isInputPopupVisible = true
                    updatePopupPosition()
                    handler.removeCallbacks(hidePopupRunnable)
                    handler.postDelayed(hidePopupRunnable, INPUT_POPUP_TIMEOUT_MS)
                }
            }

            // window.open delle pagine (GoogleLoginManager): [tappedLink] = il link toccato, se c'era
            @JavascriptInterface
            @Suppress("unused")
            fun openInNewTab(url: String, tappedLink: String) {
                // Solo pagine web: dalle pagine non devono arrivare file://, content://, intent://...
                if (UrlUtils.isWebUrl(url) && hasRecentTap("openInNewTab") &&
                    PopupGuard.allowsPopup(url, pageHost, tappedLink, popupAttempts, isWindow = true)
                ) {
                    post { this@buildPageWebView.loadUrl(url) }
                }
            }

            @JavascriptInterface
            @Suppress("unused")
            fun openLinkInNewTab(url: String) {
                if (UrlUtils.isWebUrl(url) && hasRecentTap("openLinkInNewTab")) post { this@buildPageWebView.loadUrl(url) }
            }

            @JavascriptInterface
            @Suppress("unused")
            fun openPopup(url: String, tappedLink: String) {
                if (UrlUtils.isWebUrl(url) && hasRecentTap("openPopup") &&
                    PopupGuard.allowsPopup(url, pageHost, tappedLink, popupAttempts, isWindow = true)
                ) {
                    post { this@buildPageWebView.loadUrl(url) }
                }
            }

            // Window.open e link cliccati da uno script: si aprono? (PopupGuard)
            @JavascriptInterface
            @Suppress("unused")
            fun allowsPopup(url: String, tappedLink: String): Boolean =
                PopupGuard.allowsPopup(url, pageHost, tappedLink, popupAttempts, isWindow = false)

            // Lo script di SponsorBlock all'inizio delle pagine di YouTube: cosa saltare e il messaggio
            @JavascriptInterface
            @Suppress("unused")
            fun sponsorBlockCategories(): String = SponsorBlock.categoriesJson()

            @JavascriptInterface
            @Suppress("unused")
            fun sponsorBlockMessage(): String = strings.getString(R.string.sponsorblock_skipped)

            // La TV chiede se un'altra app suona, prima di riprendere da sola dopo una pausa non voluta
            @JavascriptInterface
            @Suppress("unused")
            fun otherAudioPlaying(): Boolean =
                LocalPlayer.isPlayerHost(pageHost) && VirtualAppAudio.otherAudioPlaying(carContext)

            @JavascriptInterface
            @Suppress("unused")
            fun getAudioBoostDb(): Float = AppSettings.audioBoostDb.value
        },
        "AndroidBridge"
    )

    webChromeClient = object : WebChromeClient() {
        // Sull'auto il selettore non si apre: la pagina riceve l'ultima scelta fatta sul telefono,
        // se il sito ha il permesso
        override fun onShowFileChooser(
            webView: WebView?,
            filePathCallback: ValueCallback<Array<Uri>>?,
            fileChooserParams: FileChooserParams?
        ): Boolean = filePathCallback != null && sitePrompts.onCarFileRequest(
            webView?.url,
            filePathCallback,
            fileChooserParams?.mode ?: FileChooserParams.MODE_OPEN
        )

        override fun onCreateWindow(
            view: WebView?,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message?
        ): Boolean {
            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
            val dummyWebView = WebView(view?.context ?: return false).apply {
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        request?.url?.toString()?.let { url ->
                            loadUrl(url)
                        }
                        return true
                    }
                }
            }
            transport.webView = dummyWebView
            resultMsg.sendToTarget()
            return true
        }

        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
            if (view == null || callback == null) return
            showCustomView(view, callback)
        }

        override fun onHideCustomView() {
            hideCustomView()
        }

        // DRM sempre, microfono come scelto per il sito, fotocamera mai
        override fun onPermissionRequest(request: PermissionRequest?) {
            request?.let(sitePrompts::onPermissionRequest)
        }

        override fun onPermissionRequestCanceled(request: PermissionRequest?) {
            request?.let(sitePrompts::onPermissionRequestCanceled)
        }

        override fun onGeolocationPermissionsShowPrompt(
            origin: String?,
            callback: GeolocationPermissions.Callback?
        ) {
            sitePrompts.onGeolocationPrompt(origin, callback)
        }

        override fun onGeolocationPermissionsHidePrompt() {
            sitePrompts.onGeolocationHidePrompt()
        }

        override fun onJsAlert(view: WebView?, url: String?, message: String?, result: android.webkit.JsResult?): Boolean =
            result != null && showJsDialog(JsDialogRequest(JsDialogRequest.Kind.ALERT, url, message, null, result))

        override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: android.webkit.JsResult?): Boolean =
            result != null && showJsDialog(JsDialogRequest(JsDialogRequest.Kind.CONFIRM, url, message, null, result))

        // "Vuoi lasciare la pagina?": senza risposta la WebView, qui senza Activity, annulla e il
        // tasto indietro non fa niente
        override fun onJsBeforeUnload(view: WebView?, url: String?, message: String?, result: android.webkit.JsResult?): Boolean =
            result != null && showJsDialog(JsDialogRequest(JsDialogRequest.Kind.CONFIRM, url, message, null, result))

        // I messaggi di Android Auto non hanno un campo di testo: la pagina riceve Annulla
        override fun onJsPrompt(view: WebView?, url: String?, message: String?, defaultValue: String?, result: android.webkit.JsPromptResult?): Boolean {
            result?.cancel()
            return true
        }
    }

    webViewClient = @SuppressLint("MissingOnRenderProcessGone")
    object : WebViewClient() {
        override fun shouldInterceptRequest(
            view: WebView?,
            request: WebResourceRequest?
        ): WebResourceResponse? {
            // Prima che la pagina nuova esegua i suoi script (onPageStarted arriva dopo)
            if (request?.isForMainFrame == true) pageHost = request.url?.host

            // Lettore locale dell'app (https://player.local/), lo stesso della Main
            LocalPlayer.intercept(carContext, request)?.let { return it }

            val urlString = request?.url?.toString() ?: ""

            // La home della Wide: una pagina dell'app (HomeApi) con i colori dell'app e i preferiti modificabili
            HomeApi.intercept(carContext, request)?.let { return it }

            if (AdBlockHost.shouldBlock(urlString, pageHost)) {
                return AdBlockHost.blockedResponse(request)
            }
            // DAZN: risposta alle richieste CORS "OPTIONS" (solo per i domini DAZN, col dominio esatto: con "contiene
            // dazn.com" valeva anche per siti come notdazn.com)
            if (request != null && request.method.equals("OPTIONS", ignoreCase = true)) {
                val origin = request.requestHeaders["Origin"] ?: ""
                val isDaznRequest = DaznProxy.isDaznHost(request.url.host) ||
                        DaznProxy.isDaznHost(Uri.parse(origin).host)
                val isPlaybackPreflight =
                    request.url.host.equals("api.playback.indazn.com", ignoreCase = true) &&
                            request.url.path.equals("/v5/Playback", ignoreCase = true)
                if (isDaznRequest && !isPlaybackPreflight) {
                    val reqOrigin = origin.ifEmpty { "https://www.dazn.com" }
                    val reqHeaders = request.requestHeaders["Access-Control-Request-Headers"] ?: "*"
                    val corsHeaders = mapOf(
                        "Access-Control-Allow-Origin" to reqOrigin,
                        "Access-Control-Allow-Credentials" to "true",
                        "Access-Control-Allow-Methods" to "GET, POST, OPTIONS, PUT, DELETE",
                        "Access-Control-Allow-Headers" to reqHeaders,
                        "Access-Control-Max-Age" to "86400"
                    )
                    return WebResourceResponse(
                        "text/plain",
                        "UTF-8",
                        200,
                        "OK",
                        corsHeaders,
                        ByteArrayInputStream(ByteArray(0))
                    )
                }
            }

            return super.shouldInterceptRequest(view, request)
        }

        override fun shouldOverrideUrlLoading(
            view: WebView?,
            request: WebResourceRequest?
        ): Boolean {
            val url = request?.url?.toString() ?: ""

            // Un'app del telefono (app://pacchetto): solo dalla home e dalla pagina "Altre App" di CarWeb, dopo
            // un tocco. Da un sito qualunque no: aprirebbe app del telefono a sua scelta
            if (VirtualApps.isAppUrl(url)) {
                val trusted = view?.url?.let { it.startsWith(HomePage.BASE_URL) || LocalPlayer.isAppsUrl(it) } == true
                if (request?.isForMainFrame == true && request.hasGesture() && trusted) {
                    handler.post { this@buildPageWebView.loadUrl(url) }
                }
                return true
            }

            // Interruttori e avviso di aggiornamento valgono solo dalla home: qualunque pagina
            // poteva aprire "about:toggle_…" e chiudere la Wide
            if (url.startsWith("about:toggle_") || url.startsWith(HomePage.UPDATE_DOWNLOAD) ||
                url.startsWith(HomePage.UPDATE_DISMISS)
            ) {
                val fromHome = request?.isForMainFrame == true &&
                        view?.url?.startsWith(HomePage.BASE_URL) == true
                if (!fromHome) return true
            }

            if (url.startsWith(HomePage.UPDATE_DOWNLOAD)) {
                startUpdateDownload()
                return true
            }

            if (url.startsWith(HomePage.OPEN_MAIN)) {
                MainHandOver.openMainSoon(carContext)
                return true
            }

            // I tasti in alto della home: la lente e il microfono, come nella home della Main
            if (url.startsWith(HomePage.SEARCH)) {
                handler.post { openSearch() }
                return true
            }
            if (url.startsWith(HomePage.VOICE)) {
                handler.post { toggleVoiceCommand() }
                return true
            }

            if (url.startsWith(HomePage.UPDATE_DISMISS)) {
                UpdateManager.isBannerDismissed = true
                showHome()
                return true
            }

            // Link "intent://": usa l'indirizzo di ripiego invece di aprire un'app. Solo dalla
            // pagina principale e solo verso indirizzi web: un iframe (es. una pubblicità) con
            // ripiego "javascript:" faceva eseguire il suo codice nella pagina
            if (url.startsWith("intent://")) {
                if (request?.isForMainFrame != true) return true
                try {
                    val intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                    val target = intent.getStringExtra("browser_fallback_url")
                        ?.takeIf { UrlUtils.isWebUrl(it) }
                        ?: intent.dataString?.takeIf { it.startsWith("https://") }
                    if (target != null) {
                        if (isDazn(target)) daznDesktopForced = true
                        this@buildPageWebView.loadUrl(target)
                    }
                } catch (e: Exception) {
                    AppLog.w(TAG, "Intent parse error: ${e.javaClass.simpleName}")
                }
                return true
            }

            // Pagine pubblicitarie, e la pagina che va altrove subito dopo un pop-up: si resta qui
            if (request?.isForMainFrame == true && !PopupGuard.allowsNavigation(
                    url, pageHost, request.hasGesture(), request.isRedirect, popupAttempts
                )
            ) {
                return true
            }

            // DAZN: le pagine evento funzionano solo in modalità desktop
            if (isDazn(url) &&
                (url.contains("/watch/") || url.contains("/event/") || url.contains("/video/")) &&
                !daznDesktopForced
            ) {
                daznDesktopForced = true
                this@buildPageWebView.loadUrl(url)
                return true
            }

            val scheme = request?.url?.scheme
            val isWeb = scheme == "http" || scheme == "https"

            // Il sito vuole l'altra identità (desktop o mobile): la richiesta deve partire già con lo
            // user agent giusto, altrimenti il server manda la versione sbagliata (es. WhatsApp Web
            // aperto dalla home). Qui arrivano solo le GET: ricaricarle non perde dati
            if (isWeb && request?.isForMainFrame == true && view != null &&
                !url.startsWith(HomePage.BASE_URL) &&
                userAgentReloads < MAX_USER_AGENT_RELOADS &&
                needsDesktopForUrl(url) != WebViewScriptRouter.hasDesktopUserAgent(view)
            ) {
                userAgentReloads++
                this@buildPageWebView.loadUrl(url)
                return true
            }

            // Blocca market:// e ogni altro schema non web
            return !isWeb
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
            pageHost = url?.let { Uri.parse(it).host }
            val isHomePage = url?.startsWith(HomePage.BASE_URL) == true

            // Nuova pagina (anche la home): il media della precedente non esiste più,
            // e neanche le sue richieste in attesa di un avviso di certificato o di un permesso
            msm.releaseMediaFocus()
            sslPrompts.cancelAll()
            sitePrompts.onPageStarted(url)
            jsDialogScreen?.finish()

            // Zoom disattivato solo sulla home
            view?.settings?.setSupportZoom(!isHomePage)
            view?.settings?.builtInZoomControls = true

            // Applica modalità scura in base alle impostazioni
            view?.settings?.let { applyDarkMode(it) }

            // Autoplay: su DAZN sempre consentito, e su YouTube dopo il comando vocale "metti …"
            if (!VoiceCommands.isYouTubeUrl(url)) voiceAutoplay = false
            // Le pagine di CarWeb Media partono solo se glielo si chiede (tocco o comando vocale)
            view?.settings?.mediaPlaybackRequiresUserGesture =
                !AppSettings.autoplayMedia.value && !isDazn(url) && !voiceAutoplay &&
                        !LocalPlayer.isPlayerUrl(url)

            // Uscendo da DAZN si torna alla modalità normale
            if (!isHomePage && !isDazn(url)) daznDesktopForced = false

            if (view != null && !isHomePage) {
                applyUserAgent(view, url)
                if (needsDesktopForUrl(url)) {
                    val ua = view.settings.userAgentString.orEmpty()
                    val chromeVersion = Regex("Chrome/([0-9.]+)")
                        .find(ua)?.groups?.get(1)?.value ?: "152.0.0.0"
                    view.evaluateJavascript(
                        DesktopSpoofScripts.getDesktopSpoofScript(chromeVersion),
                        null
                    )
                }
            }
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            if (url.isNullOrEmpty()) return
            userAgentReloads = 0
            refreshDockStates()

            view?.evaluateJavascript(PageGestureScripts.getDisableDoubleTapScript(), null)

            if (url.startsWith(HomePage.BASE_URL)) {
                lastUrl = HOME
            } else {
                // Arriva anche per una navigazione annullata, con il suo indirizzo: quella non è la
                // pagina aperta
                if (view?.url == url) {
                    lastUrl = url
                    saveUrl(url)
                    scheduleLayoutCheck()
                    applyPageFlags(force = true)
                }

                // Fix e script per sito (Spotify, YouTube, chat, viewport, ...)
                view?.let {
                    if (isDazn(url)) {
                        it.evaluateJavascript(DaznManager.getClickInterceptorScript(), null)
                    }
                    // Velocità YouTube salvata lato Android, come nella Main
                    if (url.contains("youtube.com", ignoreCase = true) &&
                        !url.contains("music.youtube.com", ignoreCase = true)
                    ) {
                        val savedSpeed = AppSettings.getYouTubeSpeed(carContext)
                        it.evaluateJavascript("localStorage.setItem('yt-custom-speed', '$savedSpeed');", null)
                    }
                    // Ricerca su Spotify: il testo si scrive nel campo (la pagina non lo prende dall'indirizzo)
                    VoiceCommandRouter.consumeSearchFill(VoiceCommandRouter.Target.WIDE, url)?.let { (query, play) ->
                        it.evaluateJavascript(SpotifyScripts.getFillSearchScript(query, play), null)
                        com.fcaronte.aabrowser.web.SpotifyTap.watch(it, { synthetic -> Unit })
                        for (delay in longArrayOf(4000, 12000, 25000)) {
                            it.postDelayed({
                                it.evaluateJavascript(SpotifyScripts.SPOTIFY_STATE_SCRIPT) { state ->
                                    Log.i("SpotifyFill", "after ${delay / 1000} s: $state")
                                }
                            }, delay)
                        }
                    }
                    // Ricerca del comando vocale "metti …": parte il primo risultato
                    if (VoiceCommandRouter.consumePlayFirstResult(VoiceCommandRouter.Target.WIDE, url)) {
                        voiceAutoplay = true
                        it.settings.mediaPlaybackRequiresUserGesture = false
                        it.evaluateJavascript(YouTubeManager.getPlayFirstResultScript(), null)
                    }
                    val favorite = favoriteFor(url)
                    WebViewScriptRouter.routeAndInject(
                        webView = it,
                        urlString = url,
                        isYouTubeAdBlockEnabled = AdBlockSettings.isYouTubeEnabled.value,
                        forceMaxYouTubeQuality = AppSettings.forceMaxYouTubeQuality.value,
                        youtubeQuality = AppSettings.youtubeQuality.value,
                        autoplayMedia = AppSettings.autoplayMedia.value || voiceAutoplay,
                        displayScale = favorite?.mobileZoom ?: WIDE_DISPLAY_SCALE,
                        desktopScale = favorite?.desktopZoom ?: WIDE_DESKTOP_SCALE,
                        isDesktopMode = needsDesktopForUrl(url),
                        isTabActive = true
                    )
                }
            }
            sampleBackdrop(view)
        }

        override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
            if (handler == null || error == null) {
                handler?.cancel()
                return
            }
            sslPrompts.onSslError(handler, error)
        }

        // Se il processo di rendering muore, ricrea la WebView sulla stessa pagina
        override fun onRenderProcessGone(
            view: WebView?,
            detail: RenderProcessGoneDetail?
        ): Boolean {
            AppLog.e(TAG, "Render process gone (crash=${detail?.didCrash()})")
            val now = SystemClock.uptimeMillis()
            val recent = now - lastRenderCrash < 5000
            lastRenderCrash = now
            handler.post {
                releaseVirtualDisplay()
                if (!recent && surface?.isValid == true) {
                    createVirtualDisplayAndPresentation()
                }
            }
            return true
        }
    }
}
