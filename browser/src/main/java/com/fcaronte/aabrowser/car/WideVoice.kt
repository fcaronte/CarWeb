package com.fcaronte.aabrowser.car
import com.fcaronte.aabrowser.smartphone.VirtualApps
import com.fcaronte.aabrowser.smartphone.ShizukuManager
import com.fcaronte.aabrowser.car.WideScreen.Companion.isWideResumed
import com.fcaronte.aabrowser.car.WideScreen.Companion.INPUT_POPUP_SUPPRESS_MS
import com.fcaronte.aabrowser.car.WideScreen.Companion.TAG
import com.fcaronte.aabrowser.car.WideScreen.Companion.HOME
import com.fcaronte.aabrowser.web.InputScripts
import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.webkit.WebView
import android.widget.Button
import android.widget.FrameLayout
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.mediaservice.CarMediaService
import com.fcaronte.aabrowser.mediaservice.MediaFocusManager
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.utils.AppLog
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.player.MediaVoice
import com.fcaronte.aabrowser.voice.VoiceCommandRouter
import com.fcaronte.aabrowser.voice.VoiceCommands

/** Voice commands of the Wide (mic button, spoken commands, the listening card). */

/** Tasto microfono (sidebar o in alto): ascolta una frase e la esegue come comando (VoiceCommands). */
internal fun WideScreen.toggleVoiceCommand() {
    if (isVoiceListening) {
        stopVoiceCommand()
        return
    }
    val granted = ContextCompat.checkSelfPermission(carContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    if (!granted) {
        showVoiceToast(strings.getString(R.string.voice_command_mic_permission))
        return
    }
    if (!SpeechRecognizer.isRecognitionAvailable(carContext)) {
        showVoiceToast(strings.getString(R.string.voice_command_unavailable))
        return
    }
    val recognizer = voiceRecognizer ?: SpeechRecognizer.createSpeechRecognizer(carContext).also { voiceRecognizer = it }
    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
    }
    voiceLastPartial = null
    isVoiceListening = true
    if (AppSettings.directMode.value) com.fcaronte.aabrowser.direct.DirectMic.start(intent)
    showVoiceCard(voiceHintText())
    try {
        recognizer.cancel()
        recognizer.setRecognitionListener(voiceListener)
        recognizer.startListening(intent)
    } catch (e: Exception) {
        AppLog.e(TAG, "Voice command: startListening failed", e)
        isVoiceListening = false
    com.fcaronte.aabrowser.direct.DirectMic.stop()
        hideVoiceCard()
        showVoiceToast(strings.getString(R.string.voice_command_unavailable))
    }
}

internal fun WideScreen.stopVoiceCommand() {
    isVoiceListening = false
    com.fcaronte.aabrowser.direct.DirectMic.stop()
    hideVoiceCard()
    try {
        voiceRecognizer?.cancel()
    } catch (_: Exception) {}
}

/**
 * Esegue un comando vocale (anche quelli di "Ok Google, metti … su CarWeb"). Il piano è lo stesso della
 * Main; qui la ricerca segue il sito aperto come la lente (SiteSearch) e "portami a …" usa il navigatore.
 */
internal fun WideScreen.runVoiceCommand(command: VoiceCommands.Command) {
    val from = (webView?.url ?: lastUrl)?.takeIf { it != HOME && !it.startsWith(HomePage.BASE_URL) }
    val planned = VoiceCommands.plan(
        command,
        from,
        favorites(),
        webSearchUrl = { query ->
            strings.getString(AppSettings.effectiveSearchEngine.baseUrlRes) + Uri.encode(query)
        },
        siteSearchUrl = { query -> SiteSearch.resolve(strings, from, query) },
        playerOwned = MediaFocusManager.getActiveSource() != null
    )
    // Un'app del telefono («apri …», «chiedi a …»): se non c'è o manca Shizuku si fa il ripiego
    var app: com.fcaronte.aabrowser.voice.VoiceApps.Match? = null
    val plan = if (planned is VoiceCommands.Plan.App) {
        app = com.fcaronte.aabrowser.voice.VoiceApps.resolve(carContext, planned)
        if (app != null) planned else planned.fallback ?: VoiceCommands.Plan.Home
    } else planned
    AppLog.d(VoiceCommandRouter.DEBUG_TAG, "Wide executes $command -> ${plan::class.simpleName}")
    // Con la Wide dietro (tasto 🎤 del player, doppio tocco su ⏮, assistente) si riporta davanti: si vede quello
    // che è stato chiesto e la pagina può far partire il video (una pagina nascosta non avvia l'audio da sola).
    // I comandi del player vanno anche così
    if (plan !is VoiceCommands.Plan.Player && !isWideResumed) bringToFront()
    when (plan) {
        is VoiceCommands.Plan.Load -> {
            // "metti …" e i video condivisi dal telefono partono da soli anche con la riproduzione automatica spenta
            if (plan.playFirst || plan.autoplay) {
                voiceAutoplay = true
                webView?.settings?.mediaPlaybackRequiresUserGesture = false
            }
            if (plan.playFirst) VoiceCommandRouter.requestPlayFirstResult(VoiceCommandRouter.Target.WIDE)
            if (VoiceCommands.needsSearchFill(plan.url)) VoiceCommandRouter.requestSearchFill(VoiceCommandRouter.Target.WIDE, plan.label, plan.spotifyPlay)
            hideCustomView()
            loadUrl(plan.url)
            val message = when (plan.kind) {
                VoiceCommands.LoadKind.YOUTUBE -> strings.getString(R.string.voice_command_youtube, plan.label)
                VoiceCommands.LoadKind.YOUTUBE_MUSIC -> strings.getString(R.string.voice_command_youtube_music, plan.label)
                VoiceCommands.LoadKind.SEARCH -> strings.getString(R.string.voice_command_search, plan.label)
                VoiceCommands.LoadKind.SITE ->
                    strings.getString(R.string.voice_command_site, plan.siteName.orEmpty(), plan.label)
                VoiceCommands.LoadKind.PAGE -> strings.getString(R.string.voice_command_open, plan.label)
                VoiceCommands.LoadKind.LINK -> strings.getString(R.string.share_to_car_opened, plan.label)
            }
            showVoiceToast(message)
        }
        is VoiceCommands.Plan.Navigate -> startNavigation(plan.destination)
        // Media, TV e Radio: la richiesta la prende la pagina, quando si apre o avvisata qui se è già aperta (MediaVoice)
        is VoiceCommands.Plan.Media -> {
            MediaVoice.submit(plan, VoiceCommandRouter.Target.WIDE)
            val view = webView
            if (view != null && VoiceCommands.mediaSectionOf(view.url) == plan.section) {
                view.evaluateJavascript(MediaVoice.CHECK_SCRIPT, null)
            } else {
                hideCustomView()
                loadUrl(VoiceCommands.mediaSectionUrl(plan.section))
            }
            MediaVoice.message(strings, plan)?.let { showVoiceToast(it) }
        }
        is VoiceCommands.Plan.Phone -> com.fcaronte.aabrowser.phone.PhoneVoice.run(carContext, plan.action, plan.who) {
            hideCustomView()
            loadUrl(LocalPlayer.BASE_URL + "messages")
        }
        is VoiceCommands.Plan.Volume -> showVoiceToast(com.fcaronte.aabrowser.voice.VoiceExtras.volume(carContext, plan.up))
        is VoiceCommands.Plan.Saver -> com.fcaronte.aabrowser.saver.SaverTest.start(com.fcaronte.aabrowser.saver.SaverScreen.WIDE)
        is VoiceCommands.Plan.Say -> com.fcaronte.aabrowser.voice.VoiceExtras.say(carContext, plan.what) { showVoiceToast(it) }
        is VoiceCommands.Plan.App -> app?.let { match ->
            openVirtualApp(match.packageName, match.text?.let { VirtualApps.askLink(it) })
            showVoiceToast(strings.getString(if (match.text == null) R.string.voice_app_opened else R.string.voice_app_asked, match.label))
        }
        VoiceCommands.Plan.Back -> goBack()
        VoiceCommands.Plan.Reload -> webView?.reload()
        VoiceCommands.Plan.Home -> goHome()
        is VoiceCommands.Plan.Player -> CarMediaService.sendPlayerCommand(plan.action)
    }
}

/**
 * "Portami a …": le indicazioni di Google Maps nella pagina, come nella Main, e la destinazione al navigatore di
 * Android Auto. Da sola la richiesta non bastava (prova dell'utente): la Wide è un'app di navigazione, quindi
 * Android Auto può ridarla alla Wide stessa (WideSession.onNewIntent) invece che a Maps o Waze. Se invece la
 * passa al navigatore, la navigazione vera prende il posto della Wide.
 */
internal fun WideScreen.startNavigation(spoken: String) {
    val (destination, askedWaze) = VoiceCommands.splitNavigationApp(spoken)
    val waze = askedWaze && VirtualApps.isAvailable(carContext, VirtualApps.WAZE_PACKAGE)
    // Con Shizuku la guida è quella dell'app Maps del telefono: a tutto schermo dalla home, altrimenti accanto alla pagina
    if (openMapsApp(VoiceCommands.navigationAppLink(destination, waze), split = !isHome())) {
        showVoiceToast(strings.getString(R.string.voice_command_navigate, destination))
        return
    }
    hideCustomView()
    loadUrl(VoiceCommands.mapsDirectionsUrl(destination))
    showVoiceToast(strings.getString(R.string.voice_command_navigate, destination))
    try {
        VoiceCommandRouter.noteOwnNavigation()
        carContext.startCarApp(
            Intent(CarContext.ACTION_NAVIGATE, Uri.parse(VoiceCommands.navigationGeoUri(destination)))
        )
    } catch (e: Exception) {
        AppLog.w(TAG, "Voice command: Android Auto navigation not started: ${e.message}")
    }
}

/** Google Maps del telefono sullo schermo virtuale, con [link]. False senza Shizuku o senza Maps: resta la pagina web. */
internal fun WideScreen.openMapsApp(link: String, split: Boolean): Boolean {
    val app = VirtualApps.navigationPackage(link) ?: return false
    if (ShizukuManager.status(carContext) != ShizukuManager.Status.READY ||
        !VirtualApps.isAvailable(carContext, app)
    ) return false
    // Con due app affiancate lo schermo resta com'è
    if (!appPair && !twoApps) AppSettings.setVirtualSplitEnabled(carContext, split)
    android.util.Log.i("WideMaps", "Maps app on the car screen, split=$split twoApps=$twoApps")
    openVirtualApp(app, link)
    return true
}

internal fun WideScreen.bringToFront() {
    try {
        carContext.startCarApp(
            Intent().setComponent(ComponentName(carContext, CarServiceWide::class.java))
                .putExtra(MainHandOver.EXTRA_FROM_WIDE, true)
        )
    } catch (e: Exception) {
        AppLog.w(TAG, "Voice command: Wide not brought to front: ${e.message}")
    }
}

internal fun WideScreen.showVoiceToast(message: String) {
    try {
        CarToast.makeText(carContext, message, CarToast.LENGTH_SHORT).show()
    } catch (e: Exception) {
        AppLog.w(TAG, "Voice command toast not shown: ${e.message}")
    }
}

// Esempi; col player di Android Auto attivo anche il doppio tocco su ⏮ al volante, che apre il microfono
internal fun WideScreen.voiceHintText(): String {
    val hint = strings.getString(R.string.voice_command_hint)
    if (!AppSettings.mediaPlayerEnabled.value) return hint
    return hint + "\n" + strings.getString(R.string.voice_command_hint_wheel)
}

// Anche il player di Android Auto mostra "In ascolto…": si vede pure con la Wide dietro (doppio tocco su ⏮)
internal fun WideScreen.showVoiceCard(detail: String) {
    voiceDetailReference?.text = detail
    updateVoiceCardPosition()
    voiceCardReference?.visibility = View.VISIBLE
    sidebarVoiceButton?.setColorFilter("#EF4444".toColorInt())
    CarMediaService.showVoiceListening(true)
}

internal fun WideScreen.hideVoiceCard() {
    voiceCardReference?.visibility = View.GONE
    sidebarVoiceButton?.clearColorFilter()
    CarMediaService.showVoiceListening(false)
}

// In alto nell'area libera dall'interfaccia di Android Auto, larga quanto l'area meno i margini
internal fun WideScreen.updateVoiceCardPosition() {
    val card = voiceCardReference ?: return
    val lp = card.layoutParams as? FrameLayout.LayoutParams ?: return
    val r = visibleArea?.takeUnless { it.isEmpty } ?: Rect(0, 0, surfaceWidth, surfaceHeight)
    val margin = (16 * card.resources.displayMetrics.density).toInt()
    lp.gravity = Gravity.TOP or Gravity.START
    lp.width = (r.width() - 2 * margin).coerceAtLeast(0)
    lp.leftMargin = r.left + margin
    lp.topMargin = r.top + margin
    card.layoutParams = lp
}

/**
 * Dettatura nel campo della pagina, con lo stesso script della tastiera: il campo si memorizza prima di
 * ascoltare, poi il testo dettato va in fondo a quello che c'è (vedi getSetInputTextScript, che negli editor
 * come quello di WhatsApp Web scrive come la tastiera del browser: textContent e un Event finto li ignorano).
 */
internal fun WideScreen.startVoiceListening(context: Context, targetWebView: WebView?, btnMic: Button) {
    val wv = targetWebView ?: return
    wv.evaluateJavascript(InputScripts.getCaptureInputTargetScript()) { result ->
        AppLog.d(TAG, "Voice input: field captured=${parseCapturedField(result) != null}")
        listenForSpeech(context, wv, btnMic)
    }
}

internal fun WideScreen.listenForSpeech(context: Context, targetWebView: WebView, btnMic: Button) {
    try {
        val speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        }

        speechRecognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                val bg = btnMic.background
                if (bg is GradientDrawable) {
                    bg.setColor("#34D399".toColorInt())
                }
            }


            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                val bg = btnMic.background
                if (bg is GradientDrawable) {
                    bg.setColor("#EF4444".toColorInt())
                }
            }
            override fun onError(error: Int) {
                val bg = btnMic.background
                if (bg is GradientDrawable) {
                    bg.setColor("#EF4444".toColorInt())
                }
                try { speechRecognizer.destroy() } catch (_: Exception) {}
            }
            override fun onResults(results: Bundle?) {
                val spokenText = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!spokenText.isNullOrEmpty()) {
                    // Lo script rimette il focus sul campo: senza questo il popup si riaprirebbe subito
                    suppressInputPopupUntil = SystemClock.uptimeMillis() + INPUT_POPUP_SUPPRESS_MS
                    targetWebView.evaluateJavascript(InputScripts.getSetInputTextScript(spokenText, append = true)) { result ->
                        AppLog.d(TAG, "Voice input written: $result")
                    }
                }
                try { speechRecognizer.destroy() } catch (_: Exception) {}
                handler.post {
                    popupOverlayReference?.visibility = View.GONE
                    isInputPopupVisible = false
                }
            }
            // Metodi mancanti aggiunti qui
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        speechRecognizer.startListening(intent)
    } catch (e: Exception) {
        AppLog.e(TAG, "SpeechRecognizer error", e)
    }
}
