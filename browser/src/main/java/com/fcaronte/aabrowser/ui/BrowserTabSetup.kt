package com.fcaronte.aabrowser.ui
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.fcaronte.aabrowser.web.ChatSounds
import com.fcaronte.aabrowser.web.FullscreenScripts
import com.fcaronte.aabrowser.web.InputScripts
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.fcaronte.aabrowser.adblock.AdBlockJavascript
import com.fcaronte.aabrowser.utils.AppLog
import com.fcaronte.aabrowser.web.BrowserJavascript
import com.fcaronte.aabrowser.web.DaznManager
import com.fcaronte.aabrowser.web.GoogleLoginManager
import com.fcaronte.aabrowser.web.SponsorBlock
import com.fcaronte.aabrowser.web.VideoFit
import com.fcaronte.aabrowser.web.YouTubeManager

/**
 * Settings, cookies, dark theme and the document start scripts of a Main tab's WebView (done once, when the WebView is made).
 * [requiresUserGesture]: media waits for a tap (autoplay off and not DAZN); [isNight]: the app is dark.
 */
internal fun WebView.configureTabWebView(
    context: Context,
    requiresUserGesture: Boolean,
    multiWindow: Boolean,
    isNight: Boolean,
    darkPages: Boolean,
) {
    settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        @Suppress("DEPRECATION")
        databaseEnabled = true
        loadWithOverviewMode = true
        useWideViewPort = true
        // Se autoplay è disattivato, richiede il tocco dell'utente
        mediaPlaybackRequiresUserGesture = requiresUserGesture
        setSupportZoom(true)
        builtInZoomControls = true
        displayZoomControls = false
        allowContentAccess = true
        allowFileAccess = true
        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        setSupportMultipleWindows(multiWindow)
        javaScriptCanOpenWindowsAutomatically = multiWindow
    }

    // Abilita i cookie in modo persistente
    CookieManager.getInstance().setAcceptCookie(true)
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

    // Sfondo di base per evitare flash bianchi durante il caricamento
    setBackgroundColor(android.graphics.Color.TRANSPARENT)

    // Configurazione Tema Scuro (Nativo + Forza Dark)
    AppLog.d("##BrowserScreen", "Theme Factory: isNight=$isNight, darkPages=$darkPages")

    setBackgroundColor(if (isNight) android.graphics.Color.BLACK else android.graphics.Color.WHITE)

    if (isNight) {
        // Per far sì che 'prefers-color-scheme: dark' funzioni, su molte versioni
        // di WebView è necessario impostre FORCE_DARK_ON.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            WebSettingsCompat.setForceDark(settings, WebSettingsCompat.FORCE_DARK_ON)
        }

        // Poi usiamo ALGORITHMIC_DARKENING per decidere se vogliamo il filtro forzato
        // o se vogliamo solo che il sito usi il suo tema scuro nativo.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, darkPages)
        }

        // Strategia: preferisci sempre il tema del sito se disponibile
        if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK_STRATEGY)) {
            WebSettingsCompat.setForceDarkStrategy(settings, WebSettingsCompat.DARK_STRATEGY_PREFER_WEB_THEME_OVER_USER_AGENT_DARKENING)
        }
    } else {
        // Forza tema chiaro
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, false)
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            WebSettingsCompat.setForceDark(settings, WebSettingsCompat.FORCE_DARK_OFF)
        }
    }

    if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
        WebViewCompat.addDocumentStartJavaScript(
            this,
            BrowserJavascript.getLifecycleAndMetadataScript(),
            setOf("*")
        )
        // Ultimo campo con il focus: se la pagina glielo toglie, tastiera dell'auto e dettatura
        // scrivono comunque lì (getInjectTextScript), come nella Wide
        WebViewCompat.addDocumentStartJavaScript(
            this,
            InputScripts.getAutoSaveActiveElementScript(),
            setOf("*")
        )
        // Elemento a schermo intero (player di YouTube, video): ci si rientra al ritorno dal background
        WebViewCompat.addDocumentStartJavaScript(
            this,
            FullscreenScripts.getFullscreenMemoryScript(),
            setOf("*")
        )
        // Video dei siti a schermo intero: Adatta, Riempi o Allunga (VideoFit)
        WebViewCompat.addDocumentStartJavaScript(
            this,
            VideoFit.script(context),
            setOf("*")
        )
        // WhatsApp Web e Telegram Web: i suoni dei messaggi restano muti (ChatSounds)
        WebViewCompat.addDocumentStartJavaScript(
            this,
            ChatSounds.script(context),
            ChatSounds.ORIGINS
        )
        WebViewCompat.addDocumentStartJavaScript(
            this,
            DaznManager.getAuthProxyScript(),
            setOf("https://www.dazn.com")
        )
        WebViewCompat.addDocumentStartJavaScript(
            this,
            GoogleLoginManager.getGoogleOauthFixScript(),
            setOf("*")
        )
        WebViewCompat.addDocumentStartJavaScript(
            this,
            GoogleLoginManager.getPopupInterceptorScript(),
            setOf("*")
        )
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
            SponsorBlock.script(context),
            AdBlockJavascript.YOUTUBE_ORIGINS
        )
    }
}
