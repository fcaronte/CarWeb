package com.fcaronte.aabrowser.web

import android.content.Context
import android.net.Uri
import android.support.v4.media.session.PlaybackStateCompat
import android.webkit.JavascriptInterface
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.adblock.PopupGuard
import com.fcaronte.aabrowser.cockpit.CockpitSource
import com.fcaronte.aabrowser.mediaservice.MediaSessionManager
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.player.NativeChannels
import com.fcaronte.aabrowser.player.NativeVideo
import com.fcaronte.aabrowser.player.YoutubeNative
import com.fcaronte.aabrowser.settings.AdBlockSettings
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.smartphone.VirtualAppAudio
import com.fcaronte.aabrowser.utils.AppLog
import org.json.JSONObject
import com.fcaronte.aabrowser.cockpit.CockpitMedia

/**
 * The part of the `AndroidBridge` that a Main tab ([com.fcaronte.aabrowser.ui.BrowserBridge]) and a page of the Wide answer in the
 * same way. What differs between the two screens comes in through the abstract members (where the page host, the contexts, the
 * pop-up record and the player session come from) and the small `open` ones (what the Main does besides: tab title, resume point).
 * Every method is reachable from any page and any frame, so a check added here is added to both screens.
 *
 * The methods are final on purpose: an overriding method does not keep the `@JavascriptInterface` annotation, and a page could no
 * longer call it. What a screen does differently goes in the `open` functions, never in an override of a bridge method.
 */
internal abstract class PageBridge {
    /** The context given to the services (DAZN proxy, settings, the check of another app playing). */
    protected abstract val serviceContext: Context

    /** The context that gives the texts of the app, in the language of the app. */
    protected abstract val textContext: Context

    /** The host of the page this bridge belongs to (the main frame), or null before the first page. */
    protected abstract fun hostOfPage(): String?

    /** The last window opened by a script in this page (see [PopupGuard]). */
    protected abstract val guardAttempts: PopupGuard.Attempts

    /** The session of the Android Auto player that this page feeds; null when this tab has none. */
    protected abstract val mediaSession: MediaSessionManager?

    /** The tag of the log lines of the media reports. */
    protected abstract val logTag: String

    /** What a log line of a media report adds at its end (the Main says which tab). */
    protected open fun logDetail(): String = ""

    /** Runs [block] on the thread of the page's view: the Main's tabs post it, the Wide is already there. */
    protected open fun onViewThread(block: () -> Unit) = block()

    /** true for a page of the Wide, false for a Main tab (decides where the automatic fullscreen applies). */
    protected open fun isWidePage(): Boolean = false

    /** Fullscreen-only sidebar controls: Wide overrides these, Main keeps them unavailable. */
    protected open fun fullscreenSidebarModeAvailable(): Boolean = false
    protected open fun toggleFullscreenSidebarImpl(): Boolean = false

    /** The page says it plays or stops: the Main keeps the resume point of the page, the Wide does not. */
    protected open fun rememberPlayback(isPlaying: Boolean, time: Float, minIntervalMs: Long) {}

    /** The page says its title and icon: the Main shows them on its tab, the Wide does not. */
    protected open fun onPageMetadata(title: String, faviconUrl: String, currentUrl: String) {}

    /** True when the user touched the page in the last seconds: a page can open tabs and windows only right after a tap. */
    protected abstract fun recentTapFor(action: String): Boolean

    /** The page asks for [url] in another tab (window.open, a link with target _blank): the Main opens a tab, the Wide loads it in its page. */
    protected abstract fun openTab(url: String)

    /** The same for a link kept pressed: the Main adds a tab, the Wide loads it. */
    protected abstract fun openLinkTab(url: String)

    /** The same for a sign-in or payment window: the Main shows a popup window over the tab, the Wide loads it. */
    protected abstract fun openPopupWindow(url: String)

    @JavascriptInterface
    @Suppress("unused")
    fun onVideoStarted(time: Float) {
        AppLog.d(logTag, "onVideoStarted time=$time${logDetail()}")
        @Suppress("DEPRECATION")
        mediaSession?.updatePlaybackState(
            PlaybackStateCompat.STATE_PLAYING,
            (time * 1000).toLong(),
            1.0f,
            isPlaybackStart = true
        )
    }

    @JavascriptInterface
    @Suppress("unused")
    fun onMediaTimeUpdate(time: Float, speed: Float, isPlaying: Boolean) {
        AppLog.d(logTag, "onMediaTimeUpdate time=$time, speed=$speed, isPlaying=$isPlaying${logDetail()}")
        // Il punto d'ascolto si aggiorna ogni ~5 s: l'URL della pagina può essere noto solo dopo il primo avvio
        if (isPlaying) rememberPlayback(true, time, 5000L)
        @Suppress("DEPRECATION")
        mediaSession?.updatePlaybackState(
            if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
            (time * 1000).toLong(),
            speed
        )
    }

    @JavascriptInterface
    @Suppress("unused")
    fun onMediaStatusChanged(isPlaying: Boolean, time: Float, speed: Float) {
        AppLog.d(logTag, "onMediaStatusChanged isPlaying=$isPlaying, time=$time, speed=$speed${logDetail()}")
        rememberPlayback(isPlaying, time, 0L)
        @Suppress("DEPRECATION")
        mediaSession?.updatePlaybackState(
            if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
            (time * 1000).toLong(),
            speed,
            isPlaybackStart = isPlaying
        )
    }

    @JavascriptInterface
    @Suppress("unused")
    fun updateMediaMetadata(title: String, artist: String, albumArtUrl: String, duration: Float) {
        AppLog.d(logTag, "updateMediaMetadata title='$title', artist='$artist', duration=$duration${logDetail()}")
        mediaSession?.updateMetadata(
            title,
            artist,
            albumArtUrl,
            (duration * 1000).toLong()
        )
    }

    // Spotify: lo script di SpotifyManager riferisce brano, artista, posizione e stato letti dalla pagina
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
            android.util.Log.i(
                "SpotifyState",
                "playing=$isPlaying position=${position / 1000}s duration=${duration / 1000}s src=${json.optString("src")} " +
                    "client=${System.identityHashCode(mediaSession).toString(16)} owner=${mediaSession?.isOwner()}${logDetail()}"
            )

            val lowerTitle = title.lowercase()
            val ignoredTitles = listOf("buonasera", "buongiorno", "buon pomeriggio", "good evening", "good morning", "spotify", "home", "search", "cerca")
            if (title.isNotEmpty() && !ignoredTitles.any { lowerTitle.contains(it) }) {
                mediaSession?.updateMetadata(title, artist, coverUrl, duration)
                // Spotify non ha un elemento audio che le pagine vedano: il punto d'ascolto (per riprendere alla riconnessione)
                // si salva da qui, come per YouTube e per CarWeb Media
                rememberPlayback(isPlaying, position / 1000f, if (isPlaying) 5000L else 0L)
                mediaSession?.updatePlaybackState(
                    if (isPlaying) PlaybackStateCompat.STATE_PLAYING
                    else PlaybackStateCompat.STATE_PAUSED,
                    position,
                    1.0f,
                    pauseIfUnwanted = false
                )
            }
        } catch (e: Exception) {
            AppLog.e("SpotifyBridge", "Error parsing media status", e)
        }
    }

    @JavascriptInterface
    @Suppress("unused")
    fun updateMediaCapabilities(canSeek: Boolean, canSkipNext: Boolean, canSkipPrevious: Boolean) {
        onViewThread {
            mediaSession?.setPlaybackCapabilities(canSeek, canSkipNext, canSkipPrevious)
        }
    }

    /** Read by the page at every playback, so the setting also works on pages opened before it was changed. */
    @JavascriptInterface
    @Suppress("unused")
    fun autoFullscreenAllowed(): Boolean = AutoFullscreen.applies(isWidePage())

    /** The WebView that hosts the page, where the native video is shown as a fullscreen custom view. */
    protected open fun hostWebView(): android.webkit.WebView? = null

    /** IPTV channel played by ExoPlayer instead of the page's own player (see NativeVideo). */
    @JavascriptInterface
    @Suppress("unused")
    fun playNative(id: Int): Boolean {
        val host = hostWebView() ?: return false
        val url = NativeChannels.url(id) ?: return false
        val headers = NativeChannels.headers(id)
        onViewThread {
            val step = { offset: Int -> host.evaluateJavascript("window.__aabNativeStep&&window.__aabNativeStep($offset)", null) }
            val toggle: (() -> Unit)? = if (fullscreenSidebarModeAvailable()) ({ toggleFullscreenSidebarImpl() }) else null
            val ended = { reason: String ->
                host.evaluateJavascript("window.__aabNativeEnded&&window.__aabNativeEnded('$reason')", null)
            }
            NativeVideo.play(host, url, headers, NativeChannels.kind(id), step, toggle, mediaSession, NativeChannels.name(id), NativeChannels.logo(id), ended)
        }
        return true
    }

    @JavascriptInterface
    @Suppress("unused")
    fun youtubeNativeEnabled(): Boolean = AppSettings.youtubeExoplayer.value

    /** YouTube (beta): the site's fullscreen video played by ExoPlayer. False: not enabled, the page keeps its own fullscreen. */
    @JavascriptInterface
    @Suppress("unused")
    fun playYoutubeNative(videoId: String, positionSeconds: Double, rate: Double, audioTrack: String): Boolean {
        val host = hostWebView() ?: return false
        if (!AppSettings.youtubeExoplayer.value || !videoId.matches(Regex("[\\w-]{11}"))) return false
        val startMs = (positionSeconds * 1000).toLong().coerceAtLeast(0)
        val toggle: (() -> Unit)? = if (fullscreenSidebarModeAvailable()) ({ toggleFullscreenSidebarImpl() }) else null
        val step = { offset: Int -> host.evaluateJavascript("window.__aabYtNativeStep&&window.__aabYtNativeStep($offset)", null) }
        val ended = { reason: String, ms: Long ->
            host.evaluateJavascript("window.__aabYtNativeEnded&&window.__aabYtNativeEnded('$reason',${ms / 1000.0})", null)
        }
        onViewThread {
            if (NativeVideo.resumeYoutube(host, videoId)) return@onViewThread
            Thread {
                val streams = YoutubeNative.resolve(videoId, audioTrack)
                onViewThread {
                    if (streams == null) ended("error", startMs) else NativeVideo.playYoutube(host, videoId, streams, startMs, rate.toFloat().coerceIn(0.25f, 4f), step, toggle, mediaSession, ended)
                }
            }.start()
        }
        return true
    }

    @JavascriptInterface
    @Suppress("unused")
    fun fullscreenSidebarAvailable(): Boolean = fullscreenSidebarModeAvailable()

    @JavascriptInterface
    @Suppress("unused")
    fun toggleFullscreenSidebar(): Boolean {
        onViewThread { toggleFullscreenSidebarImpl() }
        return true
    }

    @JavascriptInterface
    @Suppress("unused")
    fun onMetadataUpdated(title: String, faviconUrl: String, currentUrl: String) {
        onPageMetadata(title, faviconUrl, currentUrl)
    }

    // Solo pagine web (dalle pagine non devono arrivare file://, content://, intent://...), solo subito dopo un tocco, e solo verso
    // quello che PopupGuard lascia aprire
    private fun mayOpen(action: String, url: String, tappedLink: String): Boolean =
        UrlUtils.isWebUrl(url) && recentTapFor(action) &&
            PopupGuard.allowsPopup(url, hostOfPage(), tappedLink, guardAttempts, isWindow = true)

    // window.open delle pagine (GoogleLoginManager): [tappedLink] = il link toccato, se c'era
    @JavascriptInterface
    @Suppress("unused")
    fun openInNewTab(url: String, tappedLink: String) {
        if (mayOpen("openInNewTab", url, tappedLink)) openTab(url)
    }

    @JavascriptInterface
    @Suppress("unused")
    fun openLinkInNewTab(url: String) {
        if (UrlUtils.isWebUrl(url) && recentTapFor("openLinkInNewTab")) openLinkTab(url)
    }

    @JavascriptInterface
    @Suppress("unused")
    fun openPopup(url: String, tappedLink: String) {
        if (mayOpen("openPopup", url, tappedLink)) openPopupWindow(url)
    }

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
        serviceContext, hostOfPage(), urlString, method, headersJson, body, requestUserAgent
    )

    // Velocità di YouTube scelta dall'utente: la stessa nelle due schermate (a ogni pagina YouTube viene rimessa nel
    // localStorage, condiviso tra le WebView)
    @JavascriptInterface
    @Suppress("unused")
    fun saveYouTubeSpeed(speed: Float) {
        AppSettings.setYouTubeSpeed(serviceContext, speed)
        AppLog.d("YouTubeSpeed", "Saved playback speed = $speed")
    }

    // Lo chiede lo script dei dati del player di YouTube all'inizio della pagina
    @JavascriptInterface
    @Suppress("unused")
    fun isYouTubeAdPruneOn(): Boolean = AdBlockSettings.isYouTubePruneOn(hostOfPage())

    // Window.open e link cliccati da uno script: si aprono? (PopupGuard)
    @JavascriptInterface
    @Suppress("unused")
    fun allowsPopup(url: String, tappedLink: String): Boolean =
        PopupGuard.allowsPopup(url, hostOfPage(), tappedLink, guardAttempts, isWindow = false)

    // Lo script di SponsorBlock all'inizio delle pagine di YouTube: cosa saltare e il messaggio
    @JavascriptInterface
    @Suppress("unused")
    fun sponsorBlockCategories(): String = SponsorBlock.categoriesJson()

    @JavascriptInterface
    @Suppress("unused")
    fun sponsorBlockMessage(): String = textContext.getString(R.string.sponsorblock_skipped)

    // La TV chiede se un'altra app suona, prima di riprendere da sola dopo una pausa non voluta: solo le pagine dell'app lo sanno
    @JavascriptInterface
    @Suppress("unused")
    fun otherAudioPlaying(): Boolean =
        LocalPlayer.isPlayerHost(hostOfPage()) && VirtualAppAudio.otherAudioPlaying(serviceContext)

    /** Come [otherAudioPlaying] senza i lettori di questa app: lo chiede la TV mentre continua muta (il suo flusso è aperto). */
    @JavascriptInterface
    fun otherAudioPlayingNotMine(): Boolean =
        LocalPlayer.isPlayerHost(hostOfPage()) && VirtualAppAudio.otherAudioPlaying(serviceContext, ignoreOwn = true)

    @JavascriptInterface
    @Suppress("unused")
    fun getAudioBoostDb(): Float = AppSettings.audioBoostDb.value

    // "Invia al cockpit" (video-fit.js, nel video a schermo intero): solo con la Modalità passeggero e un cockpit collegato
    @JavascriptInterface
    @Suppress("unused")
    fun cockpitAvailable(): Boolean = AppSettings.passengerMode.value && CockpitSource.hasScreen

    // Solo la pagina aperta (mai un altro sito) e solo subito dopo un tocco
    @JavascriptInterface
    @Suppress("unused")
    fun sendToCockpit(url: String, seconds: Float): Boolean {
        if (!cockpitAvailable() || !UrlUtils.isWebUrl(url) || !recentTapFor("sendToCockpit")) return false
        if (!Uri.parse(url).host.equals(hostOfPage(), ignoreCase = true)) return false
        CockpitSource.start(url, if (seconds.isFinite()) seconds else 0f)
        return true
    }

    // Lo stesso per i video di CarWeb Media (video-zoom.js, shared.html): solo dalle pagine dell'app e solo file dell'app
    @JavascriptInterface
    @Suppress("unused")
    fun sendMediaToCockpit(src: String, kind: String, title: String, seconds: Float): Boolean {
        if (!cockpitAvailable() || !LocalPlayer.isPlayerHost(hostOfPage()) || !recentTapFor("sendToCockpit")) return false
        if (!CockpitMedia.isAppVideo(src, kind)) return false
        CockpitMedia.send(src, kind, title, seconds)
        return true
    }
}
