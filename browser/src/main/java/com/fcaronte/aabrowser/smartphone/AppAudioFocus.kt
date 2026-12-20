// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.smartphone

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import com.fcaronte.aabrowser.mediaservice.CarMediaService
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.utils.DiagnosticLog

/**
 * Un'app del telefono sullo schermo dell'auto che suona senza chiedere il focus audio: la radio e la musica continuano sotto. CarWeb
 * lo chiede al posto suo (l'app, che il focus non lo ascolta, continua) e lo lascia quando smette. Chi suona senza focus lo dice
 * Shizuku ([AudioDump]). Se qualcun altro si riprende il focus (l'utente che avvia la radio) non lo si toglie di nuovo finché l'app
 * non ha smesso. Tutto sul thread principale.
 */
object AppAudioFocus {
    private const val TAG = "AppAudioFocus"
    private const val CHECK_MS = 2000L
    private const val RELEASE_AFTER_MS = 5000L

    private val apps = mutableMapOf<VirtualAppSession, String>()
    private var request: AudioFocusRequest? = null
    private var blocked = false
    private var asking = false
    private var hits = 0
    private const val PAUSE_GRACE_MS = 2_000L
    private var pausedAt = 0L
    private var lastPlayers = 0
    private var cardOnly = false
    // Una pagina ha preso il player: la scheda dell'app non torna finché non c'è silenzio
    private var pageHasIt = false
    private var lastCheck = 0L
    private var silentSince = 0L
    private val main = Handler(Looper.getMainLooper())

    /** [packageName] è l'app della sessione [session] sullo schermo dell'auto, null se non c'è più. */
    fun set(session: VirtualAppSession, packageName: String?, state: String) {
        // La scheda dell'app torna in vista: si può chiedere di nuovo
        if (state.contains("surface=true") && lastSession.contains("surface=false")) {
            blocked = false
            pageHasIt = false
        }
        if (state != lastSession && sessionsLogged < 40) {
            lastSession = state
            sessionsLogged++
            DiagnosticLog.i(TAG, "session $state")
        }
        if (packageName != null) apps[session] = packageName else apps.remove(session)
    }

    fun tick(context: Context, manager: AudioManager, mediaPlayers: Int) {
        val now = SystemClock.elapsedRealtime()
        // Una nuova riproduzione (pausa e poi play nella stessa scheda, l'utente ha rimesso la radio e torna all'app) vale come una
        // nuova richiesta: il blocco di prima non conta più
        if (mediaPlayers > 0 && lastPlayers == 0 && (blocked || pageHasIt)) {
            DiagnosticLog.i(TAG, "playback started again: asking again")
            blocked = false
            pageHasIt = false
            hits = 0
        }
        lastPlayers = mediaPlayers
        if (cardOnly && !CarMediaService.phoneAppShown()) {
            // Una pagina si è messa a suonare e la scheda le ha lasciato il posto: non si rimette finché l'app non smette
            cardOnly = false
            pageHasIt = true
        }
        if (pausedAt != 0L && (request != null || cardOnly) && apps.isNotEmpty()) {
            // Messa in pausa dal player: il silenzio non lascia il focus (si potrebbe solo ripartire dall'app). Se dopo un
            // po' suona ancora, l'app non ha sentito il tasto oppure è ripartita da sé
            if (mediaPlayers == 0 || now - pausedAt < PAUSE_GRACE_MS) return
            pausedAt = 0L
            CarMediaService.showPhoneAppState(true)
        }
        logState("players=$mediaPlayers apps=${apps.size} enabled=${AppSettings.virtualAppAudioFocus.value} " +
            "held=${request != null} blocked=$blocked asking=$asking voiceBusy=${VirtualAppAudio.voiceBusy(manager)}")
        if (mediaPlayers == 0 || apps.isEmpty() || !AppSettings.virtualAppAudioFocus.value) {
            hits = 0
            if (silentSince == 0L) silentSince = now
            if (now - silentSince >= RELEASE_AFTER_MS || apps.isEmpty()) {
                release(manager, "nothing plays")
                blocked = false
                pageHasIt = false
            }
            return
        }
        silentSince = 0L
        if (request != null || cardOnly || asking || now - lastCheck < CHECK_MS || VirtualAppAudio.voiceBusy(manager)) return
        lastCheck = now
        asking = true
        ShizukuAppBridge.playsWithoutFocus(context, apps.values.toSet()) { silent, card ->
            asking = false
            // Due controlli di seguito: un suono breve (un'anteprima, un effetto) non ferma la musica
            hits = if (silent || card) hits + 1 else 0
            if (hits >= 2 && request == null && !cardOnly && apps.isNotEmpty()) {
                // Dopo aver perso il focus (l'app se lo è ripreso da sé, o l'utente ha avviato altro) non lo si richiede più,
                // ma la scheda sul player sì: senza, Android Auto torna al meteo (registro del 20/12, scheda riscelta)
                // Anche un'app che ha già il suo focus ma nessun player (card): senza la richiesta nostra Android Auto non passa dalla
                // radio dell'auto al telefono (prova in auto, 20/12). Se l'app ha il focus suo e lo perde, tace: il silenzio lo lascia
                if ((silent || card) && !blocked) take(manager, card) else if (card && !pageHasIt) showCardOnly()
            }
        }
    }

    private var lastSession = ""
    private var sessionsLogged = 0
    private var lastState = ""
    private var statesLogged = 0

    // Perché il controllo parte o no: solo quando cambia, senza nomi di app
    private fun logState(state: String) {
        if (state == lastState || statesLogged >= 80) return
        lastState = state
        statesLogged++
        DiagnosticLog.i(TAG, state)
    }

    // L'app suona con il suo focus ma senza una sessione multimediale: Android Auto mostra il meteo. Si mette la scheda, il focus resta suo
    private fun showCardOnly() {
        val session = apps.keys.lastOrNull() ?: return
        DiagnosticLog.i(TAG, "the app on the car screen plays without a player: showing it on the player")
        cardOnly = true
        showCard(session, yieldsToPage = true)
    }

    private fun showCard(session: VirtualAppSession, yieldsToPage: Boolean) {
        CarMediaService.showPhoneApp(session.packageName, yieldsToPage) { play ->
            // Un tasto multimediale non va all'app aperta sullo schermo virtuale ma alla sessione attiva del telefono (Spotify):
            // nel registro del 20/12 il «play» lo fece ripartire e ci tolse il focus. Il tasto della notifica non fa niente
            DiagnosticLog.i(TAG, "player: ${if (play) "play" else "pause"} pressed, ignored (a media key would go to another app)")
        }
    }

    private fun take(manager: AudioManager, card: Boolean) {
        val asked = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setOnAudioFocusChangeListener({ change ->
                // Persa del tutto (l'utente ha avviato altro): non si ripete. Le perdite brevi (navigatore, chiamata) tornano da sole
                if (change == AudioManager.AUDIOFOCUS_LOSS) {
                    DiagnosticLog.i(TAG, "focus taken by someone else: leaving it")
                    request = null
                    blocked = true
                    pausedAt = 0L
                    CarMediaService.hidePhoneApp()
                }
            }, main)
            .build()
        val granted = manager.requestAudioFocus(asked) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        DiagnosticLog.i(TAG, "the app on the car screen plays without focus: taking it for the app, granted=$granted")
        if (!granted) return
        request = asked
        if (card) apps.keys.lastOrNull()?.let { showCard(it, yieldsToPage = false) }
    }

    // Mirroring (senza Shizuku non si sa chi ha il focus): lo chiede l'utente con un tasto
    private var manual: AudioFocusRequest? = null
    private val _manualHeld = mutableStateOf(false)
    val manualHeld: State<Boolean> = _manualHeld

    /** Il tasto della barra del mirroring: ferma l'altro audio, o lascia il focus. [onChange] anche quando lo si perde. */
    fun toggleManual(context: Context, packageName: String? = null, onChange: (Boolean) -> Unit = {}) {
        if (manual != null) {
            releaseManual(context)
            onChange(false)
            return
        }
        val manager = context.getSystemService(AudioManager::class.java) ?: return
        val asked = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setOnAudioFocusChangeListener({ change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS) {
                    DiagnosticLog.i(TAG, "mirroring: focus taken by someone else")
                    manual = null
                    _manualHeld.value = false
                    CarMediaService.hidePhoneApp()
                    onChange(false)
                }
            }, main)
            .build()
        val granted = manager.requestAudioFocus(asked) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        DiagnosticLog.i(TAG, "mirroring: stop the other audio, granted=$granted")
        if (!granted) return
        manual = asked
        _manualHeld.value = true
        // Senza Shizuku non si sa cosa suona: l'app aperta in questa scheda dà nome e icona alla scheda del player (senza, Android Auto mostra il meteo)
        if (packageName != null) CarMediaService.showPhoneApp(packageName, false) { }
        onChange(true)
    }

    fun releaseManual(context: Context) {
        val held = manual ?: return
        manual = null
        _manualHeld.value = false
        CarMediaService.hidePhoneApp()
        context.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(held)
        DiagnosticLog.i(TAG, "mirroring: focus released")
    }

    fun release(manager: AudioManager, why: String) {
        hits = 0
        val held = request
        if (held == null && !cardOnly) return
        request = null
        cardOnly = false
        pausedAt = 0L
        CarMediaService.hidePhoneApp()
        held?.let { manager.abandonAudioFocusRequest(it) }
        DiagnosticLog.i(TAG, "focus released: $why")
    }
}
