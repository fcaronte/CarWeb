// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.saver

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.fcaronte.aabrowser.adblock.AdBlockHost
import com.fcaronte.aabrowser.adblock.AdBlockJavascript
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.mediaservice.CarMediaService
import com.fcaronte.aabrowser.settings.AdBlockSettings

/** La pagina ha un video visibile in riproduzione con l'audio: il salvaschermo non lo copre (le anteprime mute non contano). */
const val VIDEO_PLAYING_SCRIPT =
    "[...document.querySelectorAll('video')].some(v => !v.paused && !v.ended && !v.muted && v.videoWidth > 0 && v.getClientRects().length > 0)"

/** Un'altra scheda suona (in secondo piano): il salvaschermo parte lo stesso, ma senza il suo audio. */
fun mediaPlaying() = CarMediaService.isBrowserPlaying()

/**
 * Nel lettore incorporato di YouTube. Il video si ripete con `loop` dell'elemento: resta in memoria e non si riscarica (il
 * ciclo del lettore, `loop=1&playlist=`, a ogni giro lo scaricava di nuovo: misurato; resta nell'indirizzo come riserva). Non
 * durante una pubblicità, che altrimenti si ripeterebbe senza fine. I video lunghi il motore li tiene solo in parte.
 * L'adattamento scelto: il lettore fa il video grande quanto il filmato, quindi va allargato al riquadro (foglio di stile
 * costruito: la pagina ha Trusted Types) e poi decide object-fit; «automatico» come nelle foto (saver.js).
 */
private fun youTubeScript(fit: String) = """
    if (location.pathname.startsWith('/embed/')) {
        const sheet = new CSSStyleSheet();
        // Niente titolo, intestazione, logo, tasti, suggerimenti e schede finali: resta solo il video
        // (il lettore nuovo, anche del telefono: titolo, canale, condividi, «More videos», logo, pausa: tutto in #player-controls)
        sheet.replaceSync('#player-controls, .ytPlayerControlsContainerHost, .ytp-caption-window-container, .ytp-chrome-top, .ytp-chrome-bottom, .ytp-gradient-top, .ytp-gradient-bottom, .ytp-title, .ytp-watermark,' +
            ' .ytp-pause-overlay, .ytp-ce-element, .ytp-endscreen-content, .ytp-videowall-still, .ytp-impression-link,' +
            ' .ytp-large-play-button, .ytp-spinner, .ytp-cued-thumbnail-overlay, .ytp-show-cards-title, .ytp-iv-video-content,' +
            ' .ytp-contextmenu, .ytp-popup { display: none !important; }' +
            '.html5-video-container { width: 100% !important; height: 100% !important; }' +
            'video.html5-main-video { width: 100% !important; height: 100% !important; left: 0 !important; top: 0 !important;' +
            ' object-fit: var(--aab-fit, contain) !important; }');
        document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
        document.addEventListener('timeupdate', e => {
            const video = e.target;
            video.loop = !document.querySelector('.ad-showing');
            let fit = '$fit';
            if (fit === 'auto') {
                const ratio = (video.videoWidth / video.videoHeight) / (innerWidth / innerHeight);
                fit = ratio < 0.7 || ratio > 1.45 ? 'contain' : 'cover';
            }
            video.style.setProperty('--aab-fit', fit);
        }, true);
    }
""".trimIndent()

private val YOUTUBE = setOf("https://www.youtube.com")

/**
 * Gli script del lettore incorporato di YouTube nel salvaschermo (niente titolo né tasti, adattamento, ripetizione, AdBlock):
 * anche il quadro strumenti (cockpit) li vuole, perché mostra la stessa pagina.
 */
fun WebView.addSaverYouTubeScripts(context: Context, screen: SaverScreen) {
    if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
        WebViewCompat.addDocumentStartJavaScript(this, youTubeScript(SaverSettings.fit(context, screen)), YOUTUBE)
        // Il blocco delle pubblicità di YouTube delle pagine (stesso player), se l'utente l'ha acceso: qui la pubblicità
        // iniziale non si può saltare a mano, perché il tocco chiude il salvaschermo
        if (AdBlockSettings.isYouTubeEnabled.value && !AdBlockHost.isWhitelisted("www.youtube.com")) {
            WebViewCompat.addDocumentStartJavaScript(
                this, "if (location.pathname.startsWith('/embed/')) {${AdBlockJavascript.getYouTubeAdBlockScript()}}", YOUTUBE
            )
        }
    }
}

/** La WebView del salvaschermo: la stessa nella Main e nella Wide. Nessun ponte verso l'app e i tocchi non le arrivano. */
@SuppressLint("SetJavaScriptEnabled")
fun createSaverWebView(context: Context, screen: SaverScreen): WebView = WebView(context).apply {
    setBackgroundColor(Color.BLACK)
    settings.javaScriptEnabled = true
    // Il video muto parte da solo (senza audio non toglie niente alla musica che suona)
    settings.mediaPlaybackRequiresUserGesture = false
    settings.domStorageEnabled = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
    addSaverYouTubeScripts(context, screen)
    webViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
            LocalPlayer.intercept(context, request)

        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = request?.isForMainFrame != false
    }
    loadUrl("${LocalPlayer.BASE_URL}saver?screen=${screen.key}")
}
