package com.fcaronte.aabrowser.ui
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.fcaronte.aabrowser.web.FullscreenScripts
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.fcaronte.aabrowser.utils.AppLog
import com.fcaronte.aabrowser.web.addCommonPageScripts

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

    // Gli script di tutte le schermate, poi quello solo della Main
    addCommonPageScripts(context)
    if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
        // Elemento a schermo intero (player di YouTube, video): ci si rientra al ritorno dal background
        WebViewCompat.addDocumentStartJavaScript(
            this,
            FullscreenScripts.getFullscreenMemoryScript(),
            setOf("*")
        )
    }
}
