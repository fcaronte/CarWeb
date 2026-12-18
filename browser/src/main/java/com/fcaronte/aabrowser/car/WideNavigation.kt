package com.fcaronte.aabrowser.car
import com.fcaronte.aabrowser.car.WideScreen.Companion.EXIT_RESTART_DELAY_MS
import com.fcaronte.aabrowser.car.WideScreen.Companion.HOME
import com.fcaronte.aabrowser.car.WideScreen.Companion.USER_GESTURE_MS
import com.fcaronte.aabrowser.car.WideScreen.Companion.TAG
import com.fcaronte.aabrowser.car.WideScreen.Companion.INPUT_POPUP_SUPPRESS_MS
import com.fcaronte.aabrowser.web.InputScripts
import android.os.SystemClock
import android.util.Log
import android.webkit.WebView
import androidx.car.app.CarToast
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.model.FavoritesRepository
import com.fcaronte.aabrowser.settings.AutoOpenFavorite
import com.fcaronte.aabrowser.smartphone.VirtualApps
import com.fcaronte.aabrowser.utils.AppLog
import com.fcaronte.aabrowser.input.BtInputRouter
import com.fcaronte.aabrowser.input.DrivingState
import com.fcaronte.aabrowser.player.IptvSources
import com.fcaronte.aabrowser.web.JsDialogRequest
import com.fcaronte.aabrowser.pages.LocalPlayer
import kotlinx.coroutines.flow.drop
import com.fcaronte.aabrowser.update.UpdateManager
import com.fcaronte.aabrowser.web.WebViewScriptRouter
import com.fcaronte.aabrowser.update.WhatsNew
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Navigation of the Wide: home, search, field input, loading, dialogs, permissions, updates, what's new, exit. */

/**
 * Le novità della versione, la prima volta dopo un aggiornamento: un messaggio lungo di Android Auto. Solo se non sono
 * già state lette (sul telefono o nella Main: lo stato è unico) e da fermi, perché in movimento Android Auto non mostra i
 * messaggi lunghi: restano per la prossima volta. Se le chiude un'altra schermata, questa si chiude da sola.
 */
internal fun WideScreen.showWhatsNew() {
    if (lifecycle.currentState == Lifecycle.State.DESTROYED) return
    WhatsNew.check(carContext)
    val notes = WhatsNew.current ?: return
    if (DrivingState.isLocked) return
    val screen = WideWhatsNewScreen(carContext, notes)
    screenManager.push(screen)
    lifecycleScope.launch {
        snapshotFlow { WhatsNew.current }.first { it == null }
        screen.finish()
    }
}

// Come la home della Main: all'apertura controlla se c'è una versione nuova e la mostra in cima alla home
internal fun WideScreen.checkForUpdate() {
    lifecycleScope.launch {
        val info = UpdateManager.checkForUpdates(carContext)
        if (!info.isAvailable) return@launch
        updateInfo = info
        UpdateManager.showUpdateNotification(carContext, info)
        if (isHome()) showHome()
    }
}

// Liste di TV e Radio aggiunte dal telefono mentre la pagina è aperta qui: aggiorna il suo menu
internal fun WideScreen.watchMediaLists() {
    lifecycleScope.launch {
        snapshotFlow { IptvSources.version.intValue }.drop(1).collect {
            webView?.takeIf { LocalPlayer.isPlayerUrl(it.url) }
                ?.evaluateJavascript(LocalPlayer.SOURCES_CHANGED_SCRIPT, null)
        }
    }
}

// Tocco sull'avviso: scarica e installa con KingInstaller, come dalla home della Main
internal fun WideScreen.startUpdateDownload() {
    val info = updateInfo ?: return
    val started = UpdateManager.startDownload(carContext, info)
    val message = strings.getString(if (started) R.string.update_download_started else R.string.update_download_failed)
    CarToast.makeText(carContext, message, CarToast.LENGTH_LONG).show()
}

// ------------------------------------------------------------------
// Navigazione: home HTML, ricerca, URL
// ------------------------------------------------------------------

internal fun WideScreen.showHome() {
    saver.dismiss()
    hideCustomView()
    // Nello schermo diviso la home va nel pannello del browser e l'app resta accanto
    // La pagina va nel pannello del browser: l'app che lo occupava esce di scena (quella fissa resta)
    otherApp.hide()
    if (!virtualApp.isSplit) virtualApp.hide()
    lastUrl = HOME
    val wv = webView ?: return
    if (wv.url == HomePage.BASE_URL) wv.reload() else wv.loadUrl(HomePage.BASE_URL)
}

/**
 * L'utente va alla home (tasto, voce, tastiera): la pagina che suonava si chiude, quindi non è più da riprendere alla prossima
 * apertura (prima restava salvata: la pagina che parte dalla home non segnala nessuna pausa, e il video ripartiva).
 */
internal fun WideScreen.goHome() {
    if (AppSettings.wideResumeUrl.value.isNotEmpty()) {
        AppSettings.setWideResumeUrl(carContext, "")
        com.fcaronte.aabrowser.utils.DiagnosticLog.i("ResumePoint", "wide: the user went home: resume forgotten")
    }
    com.fcaronte.aabrowser.voice.ResumeForget.cancel()
    showHome()
}

internal fun WideScreen.isHome(): Boolean =
    lastUrl == HOME || webView?.url?.startsWith(HomePage.BASE_URL) == true

/** Lente: cerca sul sito che stai guardando (YouTube, Amazon, ...), altrimenti sul motore di ricerca impostato. */
internal fun WideScreen.openSearch() {
    val from = (webView?.url ?: lastUrl)
        ?.takeIf { it != HOME && !it.startsWith(HomePage.BASE_URL) }
    val target = SiteSearch.targetFor(from)
    val title = strings.getString(R.string.wide_search_on, target.label)
    val search: (String) -> Unit = { query -> loadUrl(SiteSearch.resolve(strings, from, query)) }
    // Con la schermata Bluetooth del telefono aperta si scrive con quella tastiera, in una scheda sulla superficie
    if (BtInputRouter.capturing && !isDriveLocked() && btSearchCard != null) {
        showBtSearch(title, search)
        return
    }
    // Tastiera passeggero sulla superficie; sotto la copertura in movimento resta quella di Android Auto
    val keyboard = passengerKeyboard
    if (AppSettings.passengerKeyboard.value && keyboard != null && !isDriveLocked()) {
        keyboard.show("", title) { query -> if (query.isNotBlank()) search(query) }
    } else {
        screenManager.push(WideSearchScreen(carContext, title, onSubmit = search))
    }
}

/**
 * Tastiera dal popup dei campi di testo. Alle app con template Android Auto dà solo la tastiera a schermo
 * intero (SearchTemplate) e mentre è aperta la pagina perde il focus: il campo viene memorizzato prima
 * di aprirla (precompilandola col suo testo) e al ritorno il testo viene scritto lì.
 */
/** Risultato di [InputScripts.getCaptureInputTargetScript]: valore e suggerimento del campo, o null. */
internal fun WideScreen.parseCapturedField(result: String?): JSONObject? =
    result?.takeIf { it.startsWith("{") }?.let {
        try {
            JSONObject(it)
        } catch (_: Exception) {
            null
        }
    }

internal fun WideScreen.openFieldInput() {
    val wv = webView ?: return
    wv.evaluateJavascript(InputScripts.getCaptureInputTargetScript()) { result ->
        val field = parseCapturedField(result)
        AppLog.d(TAG, "Keyboard: field captured=${field != null}")
        val hint = field?.optString("hint")?.takeIf { it.isNotBlank() }
            ?: strings.getString(R.string.wide_field_input_hint)
        val initialText = field?.optString("value").orEmpty()

        val writeText: (String) -> Unit = { text ->
            // Lo script rimette il focus sul campo: senza questo il popup si riaprirebbe subito
            suppressInputPopupUntil = SystemClock.uptimeMillis() + INPUT_POPUP_SUPPRESS_MS
            // Il risultato dice come è stato scritto (typed:exec, typed:paste, no-target, ...): solo nei log
            webView?.evaluateJavascript(InputScripts.getSetInputTextScript(text)) { written ->
                AppLog.d(TAG, "Keyboard text written: $written")
            }

            // Forza il focus non subito, ma con un delay per permettere
            // alla WebView di "riprendersi" dalla chiusura della WideSearchScreen
            webView?.postDelayed({
                webView?.requestFocus()
            }, 300)
        }

        // Tastiera passeggero sulla superficie, anche in movimento; altrimenti quella di Android Auto
        val keyboard = passengerKeyboard
        if (AppSettings.passengerKeyboard.value && keyboard != null) {
            keyboard.show(initialText, hint, writeText)
        } else {
            screenManager.push(WideSearchScreen(carContext, hint, initialText = initialText, allowEmpty = true, onSubmit = writeText))
        }
    }
}

internal fun WideScreen.loadUrl(url: String) {
    saver.dismiss()
    if (VirtualApps.isAppUrl(url)) {
        VirtualApps.packageOf(url)?.let { openVirtualApp(it) }
        return
    }
    // Una pagina o la home: l'app del telefono esce di scena (continua a girare, la riapre il suo tasto). Nello schermo
    // diviso la pagina si apre nel pannello del browser e l'app resta accanto
    // La pagina va nel pannello del browser: l'app che lo occupava esce di scena (quella fissa resta)
    otherApp.hide()
    if (!virtualApp.isSplit) virtualApp.hide()
    lastUrl = url
    webView?.let {
        applyUserAgent(it, url)
        it.loadUrl(url)
    }
}

/** Un'app del telefono sullo schermo virtuale, sopra la pagina: serve Shizuku (se manca l'app lo dice sullo schermo). */
internal fun WideScreen.openVirtualApp(packageName: String, link: String? = null) {
    saver.dismiss()
    if (!VirtualApps.isAvailable(carContext, packageName)) {
        CarToast.makeText(carContext, strings.getString(R.string.vapp_error_no_app), CarToast.LENGTH_LONG).show()
        return
    }
    hideCustomView()
    if (openBeside(packageName, link)) return
    virtualApp.open(packageName, link)
}

/** Mostra l'avviso di certificato in attesa, oppure chiude quello che non serve più (nuova pagina). */
internal fun WideScreen.refreshSslWarning() {
    if (lifecycle.currentState == Lifecycle.State.DESTROYED) return
    val prompt = sslPrompts.current
    val shown = sslWarningScreen
    if (shown?.prompt === prompt) return

    sslWarningScreen = null
    shown?.finish()
    if (prompt == null) return
    sslWarningScreen = WideSslWarningScreen(carContext, prompt) { proceed ->
        sslPrompts.answer(prompt, proceed)
    }.also { screenManager.push(it) }
}

/** alert e confirm della pagina con una schermata di Android Auto, uno alla volta: la pagina aspetta la risposta. */
internal fun WideScreen.showJsDialog(request: JsDialogRequest): Boolean {
    if (jsDialogScreen != null || lifecycle.currentState == Lifecycle.State.DESTROYED) {
        request.cancel()
        return true
    }
    lateinit var screen: WideJsDialogScreen
    screen = WideJsDialogScreen(carContext, request) { if (jsDialogScreen === screen) jsDialogScreen = null }
    jsDialogScreen = screen
    screenManager.push(screen)
    return true
}

internal fun WideScreen.hasRecentTap(action: String): Boolean {
    val recent = SystemClock.uptimeMillis() - lastTapAt <= USER_GESTURE_MS
    if (!recent) AppLog.w(TAG, "$action ignored: no recent tap on the page")
    return recent
}

/** Mostra la richiesta di permesso in attesa, oppure chiude quella che non serve più (nuova pagina). */
internal fun WideScreen.refreshSitePermission() {
    if (lifecycle.currentState == Lifecycle.State.DESTROYED) return
    val prompt = sitePrompts.current
    val shown = sitePermissionScreen
    if (shown?.prompt === prompt) return

    sitePermissionScreen = null
    shown?.finish()
    if (prompt == null) return
    sitePermissionScreen = WideSitePermissionScreen(carContext, prompt) { choice ->
        sitePrompts.answer(prompt, choice)
    }.also { screenManager.push(it) }
}

/**
 * All'apertura della WebView:
 * 1) se la surface viene ricreata (ricerca, crash, ecc.) riapre dov'eri;
 * 2) altrimenti la ripresa di quello che suonava (se accesa);
 * 3) altrimenti il preferito scelto come pagina iniziale della Wide;
 * 4) altrimenti, se "riapri ultima pagina" è ON, l'ultima pagina salvata;
 * 5) altrimenti la home.
 */
internal fun WideScreen.loadInitial() {
    val resume = lastUrl
    if (resume != null) {
        if (resume == HOME) showHome() else loadUrl(resume)
        return
    }

    // Wide nuova con la ripresa automatica accesa: riapre e fa ripartire quello che suonava (se c'è)
    if (startResume()) return

    // Schermo diviso all'avvio: l'app scelta si apre accanto alla pagina iniziale
    AutoOpenFavorite.splitAppToStart(carContext)?.let { pkg ->
        android.util.Log.i("SplitStart", "Wide: opening the chosen app in split view")
        AppSettings.setVirtualSplitEnabled(carContext, true)
        openStartPage()
        openVirtualApp(pkg)
        return
    }

    openStartPage()
}

/** La pagina con cui parte la Wide: il suo preferito iniziale, l'ultima pagina o la home. */
private fun WideScreen.openStartPage() {
    val start = AutoOpenFavorite.urlToOpenAtStart(
        carContext, AppSettings.wideAutoOpenFavoriteId.value, FavoritesRepository(strings).loadFavorites()
    )
    if (start != null) {
        // Un'app del telefono sta sopra la pagina: sotto ci va la home
        if (VirtualApps.isAppUrl(start)) showHome()
        loadUrl(start)
        return
    }
    val saved = savedUrl()
    // «Riapri l'ultima pagina»: se l'ultima cosa vista era la home si riparte dalla home (la pagina di prima resta nel tasto Riprendi)
    if (reopenEnabled() && saved.isNotEmpty() && !AppSettings.wideLastWasHome.value) loadUrl(saved) else showHome()
}

/**
 * Esci: l'app riparte pulita, come l'uscita della Main (che uccide il processo e Android Auto la riapre). Una chiusura
 * ordinata (`finishCarApp`) porta Android Auto alla sua home: davanti la Main e la Wide a fianco, invece di riaprire la Wide
 * (prova dell'utente del 15/11/2026). Con il processo che muore mentre la Wide è davanti, Android Auto la ricrea da sola con
 * gli stessi extra (visto dopo un crash). Una breve attesa lascia scrivere le preferenze in coda (apply()).
 */
internal fun WideScreen.closeApp() {
    Log.d(TAG, "Exit: the app restarts (process killed, Android Auto reopens the Wide)")
    handler.postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, EXIT_RESTART_DELAY_MS)
}

// ------------------------------------------------------------------
// Fix per i siti (condivisi con l'app principale tramite WebViewScriptRouter)
// ------------------------------------------------------------------
