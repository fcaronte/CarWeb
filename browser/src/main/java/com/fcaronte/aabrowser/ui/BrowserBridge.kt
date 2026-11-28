package com.fcaronte.aabrowser.ui
import android.app.Activity
import androidx.lifecycle.LifecycleOwner
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.mediaservice.MediaSessionManager
import com.fcaronte.aabrowser.model.TabManager
import com.fcaronte.aabrowser.settings.AdBlockSettings
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.smartphone.VirtualAppAudio
import com.fcaronte.aabrowser.utils.AppLog
import com.fcaronte.aabrowser.input.BtInputRouter
import com.fcaronte.aabrowser.web.DaznProxy
import com.fcaronte.aabrowser.web.GoogleLoginManager
import com.fcaronte.aabrowser.player.IptvSources
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.adblock.PopupGuard
import com.fcaronte.aabrowser.web.SponsorBlock
import com.fcaronte.aabrowser.web.UrlUtils
import com.fcaronte.aabrowser.web.WebViewScriptRouter
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * The `AndroidBridge` that the pages of a Main tab can call (media state, metadata, new tabs and popups, DAZN, SponsorBlock...).
 * Every method is reachable from any page and frame: the checks (recent tap, page host, PopupGuard) stay here. What lives in the
 * composable's state is reached through the small functions passed in; [webView] is the page this bridge belongs to.
 */
internal class BrowserBridge(
    private val webView: WebView,
    private val context: Context,
    private val tabId: String,
    private val activity: Activity?,
    private val lifecycleOwner: LifecycleOwner,
    private val mediaSessionManager: MediaSessionManager?,
    private val fileChooser: WebFileChooser,
    private val pageHost: AtomicReference<String?>,
    private val popupAttempts: PopupGuard.Attempts,
    private val lastTouchAt: AtomicLong,
    private val isTabActive: Boolean,
    private val currentIsTabActive: () -> Boolean,
    private val currentIsGlobalSearchActive: () -> Boolean,
    private val isYouTubeAdBlockEnabled: () -> Boolean,
    private val onOpenMediaLists: (IptvSources.Section) -> Unit,
    private val webViewReference: () -> WebView?,
    private val daznDesktopForced: () -> Boolean,
    private val setDaznDesktopForced: (Boolean) -> Unit,
    private val passengerField: () -> Pair<String, String>?,
    private val suppressInputPopupUntil: () -> Long,
    private val showInputPopup: () -> Unit,
    private val setPopupUrl: (String?) -> Unit,
    private val setPopupWebView: (WebView?) -> Unit,
) {
    @JavascriptInterface
    @Suppress("unused")
    fun onVideoStarted(time: Float) {
        AppLog.d("BrowserScreenBridge", "onVideoStarted time=$time, tabId=$tabId, isTabActive=${currentIsTabActive()}")
        @Suppress("DEPRECATION")
        mediaSessionManager?.updatePlaybackState(
            PlaybackStateCompat.STATE_PLAYING,
            (time * 1000).toLong(),
            1.0f,
            isPlaybackStart = true
        )
    }

    @JavascriptInterface
    @Suppress("unused")
    fun onMediaTimeUpdate(time: Float, speed: Float, isPlaying: Boolean) {
        AppLog.d("BrowserScreenBridge", "onMediaTimeUpdate time=$time, speed=$speed, isPlaying=$isPlaying, tabId=$tabId")
        // Il punto d'ascolto si aggiorna ogni ~5 s: l'URL della pagina può essere noto solo dopo il primo avvio
        if (isPlaying) rememberResumePoint(context, tabId, true, time, lifecycleOwner.lifecycle.currentState, 5000L)
        @Suppress("DEPRECATION")
        mediaSessionManager?.updatePlaybackState(
            if (isPlaying) {
                PlaybackStateCompat.STATE_PLAYING
            } else {
                PlaybackStateCompat.STATE_PAUSED
            },
            (time * 1000).toLong(),
            speed
        )
    }

    @JavascriptInterface
    @Suppress("unused")
    fun onMediaStatusChanged(isPlaying: Boolean, time: Float, speed: Float) {
        AppLog.d("BrowserScreenBridge", "onMediaStatusChanged isPlaying=$isPlaying, time=$time, speed=$speed, tabId=$tabId")
        rememberResumePoint(context, tabId, isPlaying, time, lifecycleOwner.lifecycle.currentState)
        @Suppress("DEPRECATION")
        mediaSessionManager?.updatePlaybackState(
            if (isPlaying) {
                PlaybackStateCompat.STATE_PLAYING
            } else {
                PlaybackStateCompat.STATE_PAUSED
            },
            (time * 1000).toLong(),
            speed,
            isPlaybackStart = isPlaying
        )
    }

    @JavascriptInterface
    @Suppress("unused")
    fun updateMediaMetadata(
        title: String,
        artist: String,
        albumArtUrl: String,
        duration: Float,
    ) {
        AppLog.d("BrowserScreenBridge", "updateMediaMetadata title='$title', artist='$artist', duration=$duration, tabId=$tabId")
        mediaSessionManager?.updateMetadata(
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
            // Trucco upscaling: forza la risoluzione alta della cover di Spotify
            coverUrl = coverUrl.replace("00004851", "0000b273")

            AppLog.d("SpotifyDebug", "recMediaStatus -> $title - $artist (Playing: $isPlaying, Cover: $coverUrl)")
            android.util.Log.i("SpotifyState", "playing=$isPlaying position=${position / 1000}s duration=${duration / 1000}s src=${json.optString("src")}")

            val lowerTitle = title.lowercase()
            val ignoredTitles = listOf("buonasera", "buongiorno", "buon pomeriggio", "good evening", "good morning", "spotify", "home", "search", "cerca")
            if (title.isNotEmpty() && !ignoredTitles.any { lowerTitle.contains(it) }) {
                mediaSessionManager?.updateMetadata(title, artist, coverUrl, duration)
                mediaSessionManager?.updatePlaybackState(
                    if (isPlaying) PlaybackStateCompat.STATE_PLAYING
                    else PlaybackStateCompat.STATE_PAUSED,
                    position,
                    1.0f
                )
            }
        } catch (e: Exception) {
            AppLog.e("SpotifyBridge", "Error parsing media status", e)
        }
    }

    @JavascriptInterface
    @Suppress("unused")
    fun onMetadataUpdated(title: String, faviconUrl: String, currentUrl: String) {
        webView.post {
            TabManager.updateTabTitle(tabId, title)
            val isInvalidFavicon = faviconUrl.isBlank() ||
                    faviconUrl.contains("google.com", ignoreCase = true) ||
                    currentUrl.contains("accounts.google.com", ignoreCase = true)
            if (!isInvalidFavicon) {
                TabManager.updateTabFavicon(tabId, faviconUrl)
            }
        }
    }

    // "Aggiungi una lista" nelle pagine di TV e Radio; false in auto, dove le liste non si
    // aggiungono: la pagina avvisa di farlo dal telefono
    // La TV chiede se un'altra app suona, prima di riprendere da sola dopo una pausa non voluta: solo le
    // pagine dell'app lo sanno
    @JavascriptInterface
    @Suppress("unused")
    fun otherAudioPlaying(): Boolean =
        LocalPlayer.isPlayerHost(pageHost.get()) && VirtualAppAudio.otherAudioPlaying(context)

    // Un tocco sulla scritta rossa «Shizuku non è avviato» (pagina Altre App): sul telefono apre l'app di
    // Shizuku per avviarla e dice true; in auto false, e la pagina non fa niente
    @JavascriptInterface
    @Suppress("unused")
    fun openShizukuApp(): Boolean {
        if (activity == null || !LocalPlayer.isPlayerHost(pageHost.get())) return false
        return com.fcaronte.aabrowser.smartphone.ShizukuManager.openApp(context)
    }

    // «Apri le release di Shizuku Next» nella pagina Altre App: sul telefono apre il link e dice true; in auto
    // false, e la pagina mostra il codice QR
    @JavascriptInterface
    @Suppress("unused")
    fun openShizukuReleases(): Boolean {
        if (activity == null || !LocalPlayer.isPlayerHost(pageHost.get())) return false
        return com.fcaronte.aabrowser.pages.AppsApi.openShizukuReleases(context)
    }

    @JavascriptInterface
    @Suppress("unused")
    fun openMediaLists(section: String): Boolean {
        if (activity == null || !LocalPlayer.isPlayerHost(pageHost.get())) return false
        val target = IptvSources.Section.entries
            .firstOrNull { it.name.equals(section, ignoreCase = true) } ?: return false
        webView.post { onOpenMediaLists(target) }
        return true
    }

    @JavascriptInterface
    @Suppress("unused")
    fun onDaznEventClicked(url: String) {
        webView.post {
            val currentWebView = webViewReference()
            if (!daznDesktopForced() && currentWebView != null) {
                setDaznDesktopForced(true)
                setDesktopUserAgent(currentWebView, context)
                AppLog.d("Dazn", "DAZN event click detected; switching to desktop mode and loading: $url")
                if (!url.isNullOrBlank() && url.startsWith("http")) {
                    currentWebView.loadUrl(url)
                } else {
                    currentWebView.reload()
                }
            }
        }
    }

    @JavascriptInterface
    @Suppress("unused")
    fun onStartAdBlock() {
        webView.post {
            AppLog.d("##BrowserScreen", "AdBlock request, YouTube enabled: ${isYouTubeAdBlockEnabled()}")
            val currentUrl = webViewReference()?.url ?: ""
            WebViewScriptRouter.injectYouTubeAdBlockIfNeeded(webViewReference(), currentUrl, isYouTubeAdBlockEnabled(), isTabActive)
        }
    }

    @JavascriptInterface
    @Suppress("unused")
    fun updateMediaCapabilities(canSeek: Boolean, canSkipNext: Boolean, canSkipPrevious: Boolean) {
        webView.post {
            mediaSessionManager?.setPlaybackCapabilities(canSeek, canSkipNext, canSkipPrevious)
        }
    }

    @JavascriptInterface
    @Suppress("unused")
    fun onStartInput() {
        AppLog.d("##BrowserScreen", "onStartInput called, isTabActive: ${currentIsTabActive()}, isGlobalSearch: ${currentIsGlobalSearchActive()}")
        if (currentIsTabActive() && !currentIsGlobalSearchActive()) {
            webView.post {
                // Non sopra la tastiera passeggero, né subito dopo che ha scritto nel campo, né con una
                // tastiera Bluetooth del telefono già pronta a scriverci (BtInputActivity aperta)
                if (passengerField() == null && SystemClock.uptimeMillis() >= suppressInputPopupUntil() &&
                    !BtInputRouter.capturing
                ) {
                    showInputPopup()
                }
            }
        }
    }

    @JavascriptInterface
    @Suppress("unused")
    fun onFolderInputClicked() {
        fileChooser.onFolderInputClicked()
    }

    // window.open delle pagine (GoogleLoginManager): [tappedLink] = il link toccato, se c'era
    @JavascriptInterface
    @Suppress("unused")
    fun openInNewTab(url: String, tappedLink: String) {
        // Solo pagine web: dalle pagine non devono arrivare file://, content://, intent://...
        if (!UrlUtils.isWebUrl(url) || !hasRecentTouch("openInNewTab")) return
        if (!PopupGuard.allowsPopup(url, pageHost.get(), tappedLink, popupAttempts, isWindow = true)) return
        webView.post {
            AppLog.d("##BrowserScreen", "openInNewTab requested for host=${safeUrlForLog(url)}")
            TabManager.openOrSwitchTo(url = url)
        }
    }

    @JavascriptInterface
    @Suppress("unused")
    fun openLinkInNewTab(url: String) {
        if (!hasRecentTouch("openLinkInNewTab")) return
        webView.post {
            val uri = Uri.parse(url)
            if ((uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank()) {
                AppLog.d("##BrowserScreen", "Long-pressed link opened in new tab: ${safeUrlForLog(url)}")
                TabManager.addTab(url = uri.toString())
            } else {
                AppLog.w("##BrowserScreen", "Ignoring invalid URL for new tab: ${safeUrlForLog(url)}")
            }
        }
    }

    @JavascriptInterface
    @Suppress("unused")
    fun openPopup(url: String, tappedLink: String) {
        // Solo pagine web, e solo subito dopo un tocco
        if (!UrlUtils.isWebUrl(url) || !hasRecentTouch("openPopup")) return
        if (!PopupGuard.allowsPopup(url, pageHost.get(), tappedLink, popupAttempts, isWindow = true)) return
        webView.post {
            AppLog.d("##BrowserScreen", "openPopup requested for host=${safeUrlForLog(url)}")
            setPopupUrl(url)
            val popup = createPopupWebView(
                context,
                url,
                webViewReference()?.settings?.userAgentString,
                onPageChanged = { setPopupUrl(it) }
            ) { setPopupWebView(null) }
            setPopupWebView(popup)
        }
    }

    private fun hasRecentTouch(action: String): Boolean {
        val recent = SystemClock.uptimeMillis() - lastTouchAt.get() <= USER_GESTURE_MS
        if (!recent) AppLog.w("##BrowserScreen", "$action ignored: no recent tap on the page")
        return recent
    }

    @JavascriptInterface
    @Suppress("unused")
    fun proxyFetch(
        urlString: String,
        method: String,
        headersJson: String,
        body: String?,
        requestUserAgent: String
    ): String = DaznProxy.proxyFetch(
        context, pageHost.get(), urlString, method, headersJson, body, requestUserAgent
    )

    @JavascriptInterface
    @Suppress("unused")
    fun saveYouTubeSpeed(speed: Float) {
        AppSettings.setYouTubeSpeed(context, speed)
        AppLog.d("YouTubeSpeed", "Saved playback speed = $speed")
    }

    // Lo chiede lo script dei dati del player di YouTube all'inizio della pagina
    @JavascriptInterface
    @Suppress("unused")
    fun isYouTubeAdPruneOn(): Boolean = AdBlockSettings.isYouTubePruneOn(pageHost.get())

    // Window.open e link cliccati da uno script: si aprono? (PopupGuard)
    @JavascriptInterface
    @Suppress("unused")
    fun allowsPopup(url: String, tappedLink: String): Boolean =
        PopupGuard.allowsPopup(url, pageHost.get(), tappedLink, popupAttempts, isWindow = false)

    // Lo script di SponsorBlock all'inizio delle pagine di YouTube: cosa saltare e il messaggio
    @JavascriptInterface
    @Suppress("unused")
    fun sponsorBlockCategories(): String = SponsorBlock.categoriesJson()

    @JavascriptInterface
    @Suppress("unused")
    fun sponsorBlockMessage(): String = context.getString(R.string.sponsorblock_skipped)

    @JavascriptInterface
    @Suppress("unused")
    fun getAudioBoostDb(): Float = AppSettings.audioBoostDb.value
}
