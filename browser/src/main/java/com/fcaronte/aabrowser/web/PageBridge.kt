package com.fcaronte.aabrowser.web

import android.content.Context
import android.webkit.JavascriptInterface
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.adblock.PopupGuard
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.settings.AdBlockSettings
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.smartphone.VirtualAppAudio
import com.fcaronte.aabrowser.utils.AppLog

/**
 * The part of the `AndroidBridge` that a Main tab ([com.fcaronte.aabrowser.ui.BrowserBridge]) and a page of the Wide answer in the
 * same way: the two screens only differ in where the page host, the contexts and the pop-up record come from, and those are the
 * four members below. Every method is reachable from any page and any frame, so a check added here is added to both screens.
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

    @JavascriptInterface
    @Suppress("unused")
    fun getAudioBoostDb(): Float = AppSettings.audioBoostDb.value
}
