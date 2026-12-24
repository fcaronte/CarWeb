package com.fcaronte.aabrowser.smartphone

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.fcaronte.aabrowser.mediaservice.CarMediaService
import com.fcaronte.aabrowser.utils.DiagnosticLog
import com.fcaronte.aabrowser.voice.VoiceCommands

/**
 * L'audio tra il browser e le app del telefono sullo schermo virtuale. Un'app che comincia a suonare prende il focus al browser da
 * sola (Android lo toglie alla WebView, che si ferma); qui si guarda soltanto (se l'app il focus non lo chiede, ci pensa
 * [AppAudioFocus]):
 * quando l'app smette, il browser che suonava riprende ([AudioHandoff] decide quando, con le sue cautele).
 *
 * Si guarda finché c'è almeno una sessione di app aperta ([acquire] / [release] dalla sessione): i lettori di media attivi nel
 * telefono (AudioManager, senza permessi: delle altre app si vede solo che suonano) e, ogni mezzo secondo, lo stato del player
 * di Android Auto. Tutto sul thread principale.
 */
object VirtualAppAudio {
    private const val TAG = "VirtualAppAudio"
    private const val TICK_MS = 500L

    private val handler = Handler(Looper.getMainLooper())
    private val handoff = AudioHandoff()
    private var users = 0
    private var audioManager: AudioManager? = null
    private var appContext: Context? = null
    private var callback: AudioManager.AudioPlaybackCallback? = null

    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            handoff.onBrowser(CarMediaService.isBrowserPlaying(), now)
            val manager = audioManager
            val app = appContext
            if (manager != null && app != null) {
                logAudio(manager)
                AppAudioFocus.tick(app, manager, mediaPlayers(manager.activePlaybackConfigurations))
                VirtualAppResume.tick(app, mediaPlayers(manager.activePlaybackConfigurations) > 0, CarMediaService.isBrowserPlaying(), now)
            }
            if (manager != null && voiceBusy(manager)) {
                // L'assistente, il navigatore o una chiamata: il silenzio da aspettare ricomincia quando hanno finito
                handoff.hold()
            } else if (handoff.tick(now) == AudioHandoff.Action.RESUME_BROWSER) {
                Log.i(TAG, "the app stopped: the browser that was playing resumes")
                // Il play è per il browser, non per l'app che ha ancora il player
                manager?.let { AppAudioFocus.release(it, "the browser resumes") }
                CarMediaService.sendPlayerCommand(VoiceCommands.PlayerAction.PLAY)
            }
            if (users > 0) handler.postDelayed(this, TICK_MS)
        }
    }

    private var lastAudio = ""
    private var audioLogged = 0

    // Con un'app aperta, a ogni cambio chi suona, chi registra e dove va la voce (solo numeri di Android): senza, di un'app che
    // lascia la radio dell'auto abbassata nel registro non resta niente
    private fun logAudio(manager: AudioManager) {
        if (audioLogged >= AUDIO_LOG_LIMIT) return
        val playing = manager.activePlaybackConfigurations.map { it.audioAttributes.usage }.sorted()
        val recording = manager.activeRecordingConfigurations.map { it.clientAudioSource }.sorted()
        val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) manager.communicationDevice?.type else null
        val state = "mode=${manager.mode} playing=$playing recording=$recording communication=$device"
        if (state == lastAudio) return
        lastAudio = state
        audioLogged++
        DiagnosticLog.i(TAG, "app audio: $state")
    }

    private var lastBusy = ""
    private var busyLogged = 0

    /**
     * Il telefono ha l'audio occupato da altro: qualcosa suona adesso (musica, video, giochi) oppure [voiceBusy].
     * Lo chiede la pagina della TV quando il suo video è fermo senza che l'utente l'abbia chiesto: con il suo lettore fermo,
     * quello che suona è di un'altra app, e non le si toglie l'audio per riprendere (finché dura la pagina aspetta, poi riprende).
     */
    fun otherAudioPlaying(context: Context, ignoreOwn: Boolean = false): Boolean {
        val manager = context.getSystemService(AudioManager::class.java) ?: return false
        val mode = manager.mode
        // [ignoreOwn]: con il canale che continua muto il suo stesso flusso audio resta aperto e conta come «audio attivo»: se
        // non si toglie, il suono non torna mai (registro del 21/12/2026)
        val usages = manager.activePlaybackConfigurations
            .filter { !(ignoreOwn && isOwn(it)) }
            .map { it.audioAttributes.usage }.filter { it in MEDIA_USAGES || it in VOICE_USAGES }
        val listening = voiceRecordings(manager)
        val busy = mode != AudioManager.MODE_NORMAL || usages.isNotEmpty() || listening.isNotEmpty()
        val own = if (ignoreOwn) " (own ignored: ${manager.activePlaybackConfigurations.count { isOwn(it) }} of ${manager.activePlaybackConfigurations.size})" else ""
        // Per capire chi tiene occupato l'audio durante una dettatura (24/12/2026): tutti i lettori e tutte le sorgenti di registrazione,
        // solo numeri di Android (uso, tipo di contenuto, se è di questa app)
        // Solo per il registro: un errore qui non deve mai cambiare la risposta (vale anche per Android Auto)
        val detail = runCatching {
            val players = manager.activePlaybackConfigurations
                .map { "${it.audioAttributes.usage}/${it.audioAttributes.contentType}${if (isOwn(it)) "o" else ""}" }.sorted()
            val recordings = manager.activeRecordingConfigurations.map { it.clientAudioSource }.sorted()
            " players=$players allRecording=$recordings"
        }.getOrDefault("")
        logBusy("mode=$mode playing=${usages.sorted()} recording=${listening.sorted()}$own$detail")
        return busy
    }

    // Il lettore è di questa app? L'utente e il processo sono nel testo del lettore («u/pid:10107/23903»), non in un'API pubblica
    private val OWNER = Regex("u/pid:(\\d+)/(\\d+)")

    private fun isOwn(config: android.media.AudioPlaybackConfiguration): Boolean = try {
        OWNER.find(config.toString())?.groupValues?.get(1)?.toIntOrNull() == android.os.Process.myUid()
    } catch (_: Exception) {
        false
    }

    /** Chi ha l'audio sul telefono adesso, per il registro: solo i numeri di Android (modo, usi, sorgenti del microfono). */
    fun describe(context: Context): String {
        val manager = context.getSystemService(AudioManager::class.java) ?: return "audio unknown"
        val usages = manager.activePlaybackConfigurations.map { it.audioAttributes.usage }.sorted()
        return "mode=${manager.mode} playing=$usages recording=${voiceRecordings(manager).sorted()}"
    }

    /**
     * Una voce ha l'audio: una chiamata o una comunicazione in corso, l'assistente o il navigatore che parlano, oppure qualcuno
     * che ascolta dal microfono per capire la voce (Gemini). Chi preme play da solo aspetta che finisca.
     */
    fun voiceBusy(manager: AudioManager): Boolean =
        manager.mode != AudioManager.MODE_NORMAL ||
            manager.activePlaybackConfigurations.any { it.audioAttributes.usage in VOICE_USAGES } ||
            voiceRecordings(manager).isNotEmpty()

    private fun voiceRecordings(manager: AudioManager): List<Int> =
        manager.activeRecordingConfigurations.map { it.clientAudioSource }.filter { it in VOICE_SOURCES }

    // Solo quando cambia (solo numeri di Android): dal log di chi segnala si vede con cosa parla il suo assistente
    private fun logBusy(state: String) {
        if (state == lastBusy || busyLogged >= BUSY_LOG_LIMIT) return
        lastBusy = state
        busyLogged++
        DiagnosticLog.i(TAG, "TV paused, other audio: $state")
    }

    private val MEDIA_USAGES = setOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN)

    private val VOICE_USAGES = setOf(
        AudioAttributes.USAGE_ASSISTANT, AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY,
        AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, AudioAttributes.USAGE_VOICE_COMMUNICATION,
    )

    private val VOICE_SOURCES = setOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.VOICE_COMMUNICATION)

    private const val BUSY_LOG_LIMIT = 40
    private const val AUDIO_LOG_LIMIT = 120

    /** Una sessione di app si apre: la prima accende l'osservazione. */
    fun acquire(context: Context) {
        if (users++ == 0) start(context.applicationContext)
    }

    /** Una sessione si chiude: l'ultima spegne l'osservazione. */
    fun release() {
        if (users > 0 && --users == 0) stop()
    }

    private fun start(context: Context) {
        val manager = context.getSystemService(AudioManager::class.java) ?: return
        audioManager = manager
        appContext = context
        handoff.reset(mediaPlayers(manager.activePlaybackConfigurations), CarMediaService.isBrowserPlaying())
        val observer = object : AudioManager.AudioPlaybackCallback() {
            override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
                handoff.onPlayers(mediaPlayers(configs), SystemClock.elapsedRealtime())
            }
        }
        callback = observer
        try {
            manager.registerAudioPlaybackCallback(observer, handler)
        } catch (e: Exception) {
            Log.w(TAG, "playback callback not registered: ${e.javaClass.simpleName}")
        }
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, TICK_MS)
    }

    private fun stop() {
        handler.removeCallbacks(tick)
        callback?.let { audioManager?.unregisterAudioPlaybackCallback(it) }
        callback = null
        audioManager?.let { AppAudioFocus.release(it, "no app open") }
        audioManager = null
    }

    /** I lettori che suonano musica, video o giochi (non le notifiche, la navigazione, le chiamate: il browser non riprende per loro). */
    private fun mediaPlayers(configs: List<AudioPlaybackConfiguration>): Int =
        configs.count { it.audioAttributes.usage in MEDIA_USAGES }
}
