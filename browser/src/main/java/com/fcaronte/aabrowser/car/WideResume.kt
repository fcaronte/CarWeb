// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.car

import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.player.MediaVoice
import com.fcaronte.aabrowser.voice.VoiceCommandRouter
import com.fcaronte.aabrowser.voice.VoiceCommands
import com.fcaronte.aabrowser.web.MediaCommandScripts
import com.fcaronte.aabrowser.web.SpotifyScripts
import com.fcaronte.aabrowser.web.SpotifyTap
import com.fcaronte.aabrowser.smartphone.VirtualAppResume

/**
 * Ripresa automatica nella Wide (opzione «Riproduzione automatica media», come nella Main): si ricorda cosa suonava e, alla prossima
 * apertura della Wide (l'auto che si ricollega), si riapre e riparte da solo. Una pausa con la Wide davanti vuol dire che l'utente ha
 * smesso: si dimentica; una pausa arrivata mentre la Wide va dietro o si chiude (auto staccata) no. Vale per i video di YouTube (dal
 * punto raggiunto), Spotify e le pagine di CarWeb Media (stazione, canale, episodio, brano).
 */
internal fun WideScreen.rememberWideResume(isPlaying: Boolean, time: Float) {
    if (!AppSettings.autoplayMedia.value) return
    val view = webView ?: return
    view.post {
        val pageUrl = view.url ?: return@post
        // Gli altri siti si ricordano solo se la pagina ha preso davvero il player (una riproduzione vera, non un'anteprima muta)
        val realPlayback = com.fcaronte.aabrowser.mediaservice.MediaFocusManager.getActiveSource() != null
        if (!VoiceCommandRouter.isResumable(pageUrl) && !(realPlayback && VoiceCommandRouter.isResumableSite(pageUrl))) return@post
        if (isPlaying) {
            com.fcaronte.aabrowser.voice.ResumeForget.cancel()
            val section = VoiceCommands.mediaSectionOf(pageUrl)
            val saved = if (section != null) {
                VoiceCommands.mediaSectionUrl(section)
            } else if (VoiceCommands.isYouTubeUrl(pageUrl)) {
                com.fcaronte.aabrowser.web.UrlUtils.youTubeAt(pageUrl, time)
            } else {
                pageUrl
            }
            AppSettings.setWideResumeUrl(carContext, saved)
            com.fcaronte.aabrowser.smartphone.VirtualAppResume.forget(carContext)
        } else if (WideScreen.isWideResumed && !com.fcaronte.aabrowser.direct.DirectState.endedRecently()) {
            val atPause = AppSettings.wideResumeUrl.value
            com.fcaronte.aabrowser.voice.ResumeForget.later(
                inFront = { WideScreen.isWideResumed },
                directEndedRecently = { com.fcaronte.aabrowser.direct.DirectState.endedRecently() }
            ) {
                if (AppSettings.wideResumeUrl.value == atPause) AppSettings.setWideResumeUrl(carContext, "")
            }
        } else {
            com.fcaronte.aabrowser.voice.ResumeForget.cancel()
        }
    }
}

/**
 * All'apertura della Wide con la ripresa accesa: vero se ha riaperto la pagina che suonava (e la pagina parte da sola, vedi
 * [WideScreen.continueResume]). Solo a Wide nuova: una superficie ricreata riapre dov'era (`lastUrl`) e non riprende.
 */
internal fun WideScreen.startResume(): Boolean {
    // Il punto di ripresa è uno solo (l'ultimo che ha suonato): con la Wide davanti lo riprende lei, anche se era della Main.
    // Prima caricava l'ultima pagina mentre la finestra nascosta riprendeva quella della Main: le due si toglievano l'audio
    // (registro del 12/12/2026)
    val mainPoint = AppSettings.mainResumeUrl.value
    if (AppSettings.autoplayMedia.value && AppSettings.wideResumeUrl.value.isEmpty() && mainPoint.isNotEmpty() &&
        !com.fcaronte.aabrowser.MainCarActivity.isOnScreen()
    ) {
        com.fcaronte.aabrowser.mediaservice.MediaSessionManager.resumingForWide(mainPoint)
    }
    // La sua ripresa la sta facendo una schermata che non si vede: la prende la Wide, dal punto in cui è arrivata quella
    val fromBackground = com.fcaronte.aabrowser.mediaservice.MediaSessionManager.takeResumeForWide()
    val resumeUrl = fromBackground ?: AppSettings.wideResumeUrl.value.ifEmpty {
        if (com.fcaronte.aabrowser.MainCarActivity.isOnScreen()) "" else mainPoint
    }
    com.fcaronte.aabrowser.utils.DiagnosticLog.i(
        "ResumePoint",
        "wide start: option=${AppSettings.autoplayMedia.value}, saved=${resumeUrl.isNotEmpty()}, fromBackground=${fromBackground != null}"
    )
    // Un'app del telefono che suonava: si riapre sullo schermo (e si prova a premere play)
    VirtualAppResume.toOpenAtStart(carContext)?.takeIf { com.fcaronte.aabrowser.voice.ResumeGate.claim() }?.let { pkg ->
        VirtualAppResume.pendingPlay = pkg
        showHome()
        openVirtualApp(pkg)
        return true
    }
    if (!AppSettings.autoplayMedia.value || resumeUrl.isEmpty() || !VoiceCommandRouter.isResumableSite(resumeUrl)) return false
    if (fromBackground != null) {
        android.util.Log.i("ResumePoint", "wide: taking over the resume from the background screen")
        // La Main in background non deve più premere play; la finestra nascosta si chiude quando la Wide suona
        VoiceCommandRouter.finishResume(VoiceCommandRouter.Target.MAIN)
        com.fcaronte.aabrowser.mediaservice.ResumeHost.handOverToRealMain()
        com.fcaronte.aabrowser.voice.ResumeGate.reset()
    }
    // Una sola schermata per collegamento: se la Main del telefono (dietro) l'ha già ripresa, la Wide non la ripete
    if (!com.fcaronte.aabrowser.voice.ResumeGate.claim()) {
        com.fcaronte.aabrowser.utils.DiagnosticLog.i("ResumePoint", "wide: the resume was already done by another screen")
        return false
    }
    val section = VoiceCommands.mediaSectionOf(resumeUrl)
    if (section != null) {
        // Radio, TV, Podcast, Media: la pagina chiede all'app «riprendi» (come «metti la radio») e riparte da sola
        MediaVoice.submit(VoiceCommands.Plan.Media(section, play = true), VoiceCommandRouter.Target.WIDE)
    } else if (VoiceCommands.isYouTubeUrl(resumeUrl)) {
        VoiceCommandRouter.requestAutoplay(VoiceCommandRouter.Target.WIDE)
    }
    VoiceCommandRouter.requestResume(VoiceCommandRouter.Target.WIDE, resumeUrl)
    loadUrl(resumeUrl)
    return true
}

/** Pagina finita di caricare mentre la Wide sta riprendendo: fa partire la riproduzione (Spotify con un tocco vero). */
internal fun WideScreen.continueResume(view: android.webkit.WebView, url: String) {
    if (!VoiceCommandRouter.isResumeTarget(VoiceCommandRouter.Target.WIDE, url)) return
    if (com.fcaronte.aabrowser.pages.LocalPlayer.isPlayerUrl(url)) {
        // La pagina di CarWeb Media riprende da sola (MediaVoice)
        VoiceCommandRouter.finishResume(VoiceCommandRouter.Target.WIDE)
        return
    }
    view.settings.mediaPlaybackRequiresUserGesture = false
    if (runCatching { java.net.URI(url).host }.getOrNull() == "open.spotify.com") {
        com.fcaronte.aabrowser.web.SpotifyResumer.start(view, "wide") { }
        view.postDelayed({ VoiceCommandRouter.finishResume(VoiceCommandRouter.Target.WIDE) }, 16000)
        return
    }
    // Non più 3000/7000 ms (04/12/2026, richiesta dell'utente): vedi lo stesso cambio in BrowserWebViewClient.kt
    val script = MediaCommandScripts.PLAY_SCRIPT.trimIndent()
    view.postDelayed({ view.evaluateJavascript(script, null) }, 500)
    view.postDelayed({
        view.evaluateJavascript(script, null)
        VoiceCommandRouter.finishResume(VoiceCommandRouter.Target.WIDE)
    }, 2500)
}
