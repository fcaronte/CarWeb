package com.fcaronte.aabrowser.ui
import android.net.Uri
import android.os.Message
import android.webkit.ConsoleMessage
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import com.fcaronte.aabrowser.model.TabManager
import com.fcaronte.aabrowser.utils.DiagnosticLog
import com.fcaronte.aabrowser.utils.AppLog
import com.fcaronte.aabrowser.web.JsDialogRequest
import com.fcaronte.aabrowser.web.SitePermissionPrompts
import android.view.View

/**
 * The WebChromeClient of a Main tab: file chooser, new windows (popups), fullscreen video, titles, site permissions, geolocation,
 * console and the JS dialogs. What lives in the composable's state is reached through the small functions passed in.
 */
internal class BrowserChromeClient(
    private val tabId: String,
    private val fileChooser: WebFileChooser,
    private val sitePrompts: SitePermissionPrompts,
    private val isTabActive: () -> Boolean,
    private val hasCustomView: () -> Boolean,
    private val setCustomView: (View?, WebChromeClient.CustomViewCallback?) -> Unit,
    private val hasJsDialog: () -> Boolean,
    private val showDialog: (JsDialogRequest) -> Unit,
    private val setPopupUrl: (String?) -> Unit,
    private val setPopupWebView: (WebView?) -> Unit,
) : WebChromeClient() {
    override fun onShowFileChooser(
        webView: WebView?,
        filePathCallback: ValueCallback<Array<Uri>>?,
        fileChooserParams: FileChooserParams?
    ): Boolean {
        // false: la richiesta viene annullata dalla WebView (il callback non va chiamato)
        if (filePathCallback == null) return false
        // In auto il selettore non si apre: l'ultima scelta del telefono, se il sito ha il permesso
        if (!fileChooser.canOpenPicker) {
            return sitePrompts.onCarFileRequest(
                webView?.url,
                filePathCallback,
                fileChooserParams?.mode ?: FileChooserParams.MODE_OPEN
            )
        }
        return fileChooser.show(filePathCallback, fileChooserParams)
    }

    override fun onCreateWindow(
        view: WebView?,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message?
    ): Boolean {
        val context = view?.context ?: return false
        setPopupUrl(null)
        val popup = createPopupWebView(
            context,
            null,
            view.settings?.userAgentString,
            onPageChanged = { setPopupUrl(it) }
        ) { setPopupWebView(null) }
        val transport = resultMsg?.obj as? WebView.WebViewTransport
        if (transport != null) {
            transport.webView = popup
            resultMsg.sendToTarget()
        }
        setPopupWebView(popup)
        return true
    }

    override fun onShowCustomView(
        view: android.view.View?,
        callback: CustomViewCallback?
    ) {
        if (hasCustomView()) {
            callback?.onCustomViewHidden()
            return
        }
        setCustomView(view, callback)
            }

    override fun onHideCustomView() {
        setCustomView(null, null)
            }

    override fun onReceivedTitle(view: WebView?, title: String?) {
        title?.let { newTitle ->
            TabManager.updateTabTitle(tabId, newTitle)
        }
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

    override fun onProgressChanged(view: WebView?, newProgress: Int) {
        // Rimosso forzatura tema via JS per lasciare gestione nativa
    }

    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
        if (consoleMessage != null) {
            val msg = consoleMessage.message()
            // Diagnosi dell'AdBlock e del video: righe senza indirizzi, scritte anche in rilascio
            if (msg.startsWith("AABrowser AdBlock:") || msg.startsWith("AABrowser: ad ") || msg.startsWith("AABrowser: after ad")) {
                android.util.Log.i("AdBlockJs", msg.take(300))
            }
            if (msg.startsWith("AABrowser AutoFullscreen:")) android.util.Log.i("AutoFullscreen", msg.take(200))
            if (msg.startsWith("AABrowser AudioBoost:")) DiagnosticLog.i("AudioBoostJs", msg.take(300))
            if (msg.startsWith("AABrowser TV:")) android.util.Log.i("TvSilent", msg.take(200))
            // La finestrella (PiP): se il video si è fermato entrando, e chi l'ha fermato
            if (msg.startsWith("AABrowser Cockpit:")) DiagnosticLog.i("PhonePip", msg.take(200))
            if (msg.contains("SpotifyDebug", ignoreCase = true) || msg.contains("Spotify", ignoreCase = true)) {
                AppLog.d("SpotifyDebug", "JS Console: $msg")
            }
            if (Regex("""(?i)(65[_-]?000[_-]?403|COR-\d+)""").containsMatchIn(msg)) {
                AppLog.e("DaznPlayback", "Player error: ${msg.take(300)}")
            }
        }
        return super.onConsoleMessage(consoleMessage)
    }

    override fun onJsAlert(view: WebView?, url: String?, message: String?, result: android.webkit.JsResult?): Boolean =
        result != null && showJsDialog(JsDialogRequest(JsDialogRequest.Kind.ALERT, url, message, null, result))

    override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: android.webkit.JsResult?): Boolean =
        result != null && showJsDialog(JsDialogRequest(JsDialogRequest.Kind.CONFIRM, url, message, null, result))

    override fun onJsPrompt(view: WebView?, url: String?, message: String?, defaultValue: String?, result: android.webkit.JsPromptResult?): Boolean =
        result != null && showJsDialog(JsDialogRequest(JsDialogRequest.Kind.PROMPT, url, message, defaultValue, result))

    // "Vuoi lasciare la pagina?": senza risposta la WebView cerca un'Activity per chiederlo, qui
    // non la trova (contesto localizzato) e annulla: indietro, avanti e i link non facevano niente
    override fun onJsBeforeUnload(view: WebView?, url: String?, message: String?, result: android.webkit.JsResult?): Boolean =
        result != null && showJsDialog(JsDialogRequest(JsDialogRequest.Kind.CONFIRM, url, message, null, result))

    // Solo la scheda visibile mostra la finestra; dalle altre la pagina riceve Annulla
    private fun showJsDialog(request: JsDialogRequest): Boolean {
        if (!isTabActive() || hasJsDialog()) request.cancel() else showDialog(request)
        return true
    }
}
