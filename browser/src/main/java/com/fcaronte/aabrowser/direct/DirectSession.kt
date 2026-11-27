package com.fcaronte.aabrowser.direct

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import aap_protobuf.service.control.message.ServiceDiscoveryResponseOuterClass.ServiceDiscoveryResponse
import aap_protobuf.service.inputsource.message.InputReportOuterClass.InputReport
import aap_protobuf.service.media.sink.message.AudioStreamTypeOuterClass.AudioStreamType
import aap_protobuf.service.media.sink.message.VideoCodecResolutionTypeOuterClass.VideoCodecResolutionType
import aap_protobuf.service.media.sink.message.VideoConfigurationOuterClass.VideoConfiguration
import aap_protobuf.service.sensorsource.message.SensorBatchOuterClass.SensorBatch
import com.fcaronte.aabrowser.input.DrivingState
import com.fcaronte.aabrowser.smartphone.VirtualScreenPower
import com.fcaronte.aabrowser.utils.AppLog
import net.prototux.aare.aap.AapSession
import net.prototux.aare.aap.PhoneDescription
import net.prototux.aare.aap.PhoneIdentity
import net.prototux.aare.aap.ServiceChannel
import net.prototux.aare.aap.SessionOptions
import net.prototux.aare.aap.Transport
import aap_protobuf.service.control.message.AudioFocusRequestTypeOuterClass.AudioFocusRequestType
import aap_protobuf.service.control.message.AudioFocusNotificationOuterClass.AudioFocusNotification
import aap_protobuf.service.control.message.AudioFocusStateTypeOuterClass.AudioFocusStateType
import aap_protobuf.service.media.shared.message.AudioConfigurationOuterClass.AudioConfiguration
import net.prototux.aare.aap.channels.AudioChannel
import net.prototux.aare.aap.channels.InputChannel
import net.prototux.aare.aap.channels.MediaPlaybackChannel
import net.prototux.aare.aap.channels.MicrophoneChannel
import net.prototux.aare.aap.channels.NavigationStatusChannel
import net.prototux.aare.aap.channels.SensorChannel
import net.prototux.aare.aap.channels.VideoChannel

/**
 * Una connessione con un'autoradio (modalità diretta): il protocollo è del modulo `aap` (AapSession), qui si collegano i
 * pezzi di CarWeb: la scelta della configurazione video, il codificatore e il display virtuale ([DirectVideo],
 * [DirectProjection]) e i tocchi che tornano ([DirectTouch]). Le chiamate del protocollo arrivano da thread suoi; tutto quello
 * che tocca viste e display passa dal thread principale.
 *
 * Il modo di collegare i canali segue il «telefono» da scrivania di AARE (aap/src/test/.../sim/PhoneSim.kt, GPL-3.0-or-later).
 */
internal class DirectSession(
    private val context: Context,
    transport: Transport,
    identity: PhoneIdentity,
    private val onEnded: (DirectSession) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val projection = DirectProjection(context)
    // Il focus audio dell'autoradio si chiede quando c'è suono e si rilascia col silenzio, come fa Android Auto: chiederlo
    // all'avvio, senza suono, lasciava la radio dell'auto (e dopo la sessione vocale del microfono tornava la radio)
    @Volatile private var soundOn = false
    private var focusRetries = 0
    private var focusWindowStart = 0L
    private val videoLane = DirectDelay.Lane()
    private val audio: DirectAudio = DirectAudio(context) { on ->
        soundOn = on
        android.util.Log.i(TAG, "audio focus ${if (on) "GAIN" else "RELEASE"} requested")
        session.requestAudioFocus(
            if (on) AudioFocusRequestType.AUDIO_FOCUS_GAIN else AudioFocusRequestType.AUDIO_FOCUS_RELEASE
        )
    }
    private var encoder: DirectVideo? = null
    private var video: VideoChannel? = null
    private var inputChannel: InputChannel? = null
    private var touch: DirectTouch? = null
    private var width = 0
    private var height = 0

    @Volatile
    private var closed = false

    private val session = AapSession(
        transport, identity,
        PhoneDescription(Build.MODEL ?: "Android", "CarWeb", instanceId = "carweb-direct"),
        object : AapSession.Callbacks {
            override fun onServiceDiscovery(session: AapSession, response: ServiceDiscoveryResponse): List<ServiceChannel> =
                response.channelsList.mapNotNull { service ->
                    when {
                        service.hasMediaSinkService() && service.mediaSinkService.videoConfigsCount > 0 ->
                            VideoChannel(service, videoListener).also { video = it }
                        // Musica e voce del navigatore passano da Shizuku (DirectAudio); gli altri canali si aprono e restano muti
                        service.hasMediaSinkService() && service.mediaSinkService.audioType != AudioStreamType.AUDIO_STREAM_TELEPHONY ->
                            AudioChannel(service, object : AudioChannel.Listener {
                                override fun onAudioReady(channel: AudioChannel, config: AudioConfiguration) {
                                    val kind = when (channel.streamType) {
                                        AudioStreamType.AUDIO_STREAM_MEDIA -> 0
                                        AudioStreamType.AUDIO_STREAM_GUIDANCE -> 1
                                        else -> return
                                    }
                                    audio.start(kind, channel, config.samplingRate, config.numberOfChannels)
                                }
                            })
                        service.hasMediaSourceService() -> MicrophoneChannel(service, object : MicrophoneChannel.Listener {
                            override fun onMicData(data: ByteArray, offset: Int, length: Int, timestampUs: Long) =
                                DirectMic.onData(data, offset, length)
                        }).also { DirectMic.attach(it) }
                        service.hasInputSourceService() -> InputChannel(service, object : InputChannel.Listener {
                            override fun onInput(report: InputReport) = onTouchReport(report)
                        }).also { inputChannel = it }
                        service.hasSensorSourceService() -> SensorChannel(service, object : SensorChannel.Listener {
                            override fun onSensors(batch: SensorBatch) {
                                // Stato di guida dell'autoradio: lo stesso dato che dava Android Auto (0 = ferma, altro = in movimento)
                                batch.drivingStatusDataList.lastOrNull()?.let { DrivingState.onStatus(it.status, "direct") }
                            }
                        })
                        service.hasNavigationStatusService() -> NavigationStatusChannel(service)
                        service.hasMediaPlaybackService() -> MediaPlaybackChannel(service)
                        else -> null
                    }
                }

            override fun onRunning(session: AapSession) {
                AppLog.i(TAG, "running with head unit ${session.headUnitVersion}")
                video?.requestProjectedFocus()
            }

            override fun onAudioFocus(session: AapSession, notification: AudioFocusNotification) {
                val state = notification.focusState
                android.util.Log.i(TAG, "head unit audio focus: $state sound=$soundOn")
                val lost = state == AudioFocusStateType.AUDIO_FOCUS_STATE_LOSS ||
                    state == AudioFocusStateType.AUDIO_FOCUS_STATE_LOSS_TRANSIENT
                if (lost && soundOn) {
                    // Se ce lo toglie (es. la sessione vocale dell'autoradio) mentre suoniamo, lo richiediamo; al massimo 5 volte in 30 s
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - focusWindowStart > 30_000) { focusWindowStart = now; focusRetries = 0 }
                    if (focusRetries++ < 5) main.postDelayed({
                        if (soundOn && !closed) session.requestAudioFocus(AudioFocusRequestType.AUDIO_FOCUS_GAIN)
                    }, 500)
                }
            }

            override fun onClosed(session: AapSession, reason: String, error: Throwable?) {
                AppLog.i(TAG, "closed during ${session.closedDuring}: $reason ${error?.javaClass?.simpleName ?: ""}")
                DirectMic.detach()
                end()
            }
        },
        log = DirectLog,
        options = SessionOptions(sendPings = true),
    )

    private val videoListener = object : VideoChannel.Listener {
        override fun chooseConfiguration(configs: List<VideoConfiguration>, preferred: List<Int>): Int {
            configs.forEachIndexed { i, c ->
                android.util.Log.i(TAG, "video config $i: ${c.codecResolution} ${c.frameRate} density=${c.density} margins=${c.widthMargin}x${c.heightMargin} ui=${if (c.hasUiConfig()) c.uiConfig.toString().replace("\n", " ") else "none"}")
            }
            return preferred.firstOrNull() ?: 0
        }

        override fun onVideoStart(index: Int, config: VideoConfiguration) {
            main.post { startProjection(config) }
        }

        override fun onUiConfig(config: aap_protobuf.service.media.shared.message.UiConfigOuterClass.UiConfig, applied: () -> Unit) {
            // L'autoradio cambia le fasce che copre mentre si va (es. barre che si mostrano o nascondono)
            main.post {
                applyInsets(insetsOf(config, 0, 0))
                applied()
            }
        }

        override fun onVideoFocus(projected: Boolean) {
            AppLog.i(TAG, "video focus: ${if (projected) "projected" else "native"}")
            if (projected) encoder?.requestKeyFrame()
        }

        override fun onKeyFrameNeeded() {
            encoder?.requestKeyFrame()
        }
    }

    fun start() = session.start()

    fun stop() {
        session.stop()
        end()
    }

    private fun insetsOf(
        ui: aap_protobuf.service.media.shared.message.UiConfigOuterClass.UiConfig?, widthMargin: Int, heightMargin: Int
    ): IntArray {
        val edges = IntArray(4) // sinistra, sopra, destra, sotto
        edges[0] = widthMargin / 2; edges[2] = widthMargin / 2; edges[1] = heightMargin / 2; edges[3] = heightMargin / 2
        if (ui != null) {
            for (box in listOf(
                if (ui.hasMargins()) ui.margins else null,
                if (ui.hasContentInsets()) ui.contentInsets else null,
                if (ui.hasStableContentInsets()) ui.stableContentInsets else null,
            )) {
                if (box == null) continue
                edges[0] = maxOf(edges[0], box.left); edges[1] = maxOf(edges[1], box.top)
                edges[2] = maxOf(edges[2], box.right); edges[3] = maxOf(edges[3], box.bottom)
            }
        }
        // Mai più del 40% per lato: un valore strano non deve far sparire l'app
        val maxX = (if (width > 0) width else 800) * 2 / 5
        val maxY = (if (height > 0) height else 480) * 2 / 5
        edges[0] = edges[0].coerceAtMost(maxX); edges[2] = edges[2].coerceAtMost(maxX)
        edges[1] = edges[1].coerceAtMost(maxY); edges[3] = edges[3].coerceAtMost(maxY)
        return edges
    }

    private fun applyInsets(edges: IntArray) {
        android.util.Log.i(TAG, "head unit covers: left=${edges[0]} top=${edges[1]} right=${edges[2]} bottom=${edges[3]} px")
        projection.setInsets(edges[0], edges[1], edges[2], edges[3])
    }

    private fun startProjection(config: VideoConfiguration) {
        if (closed) return
        val (w, h) = sizeOf(config.codecResolution)
        width = w
        height = h
        val dpi = config.density.takeIf { it > 0 } ?: 160
        // Il telefono che dorme ferma la Main sull'autoradio (il display virtuale sta nel suo gruppo di display): lo si tiene
        // sveglio, con la schermata di attesa nera, finché la sessione c'è (come per le app del telefono sull'auto)
        if (com.fcaronte.aabrowser.settings.AppSettings.directKeepAwake.value) VirtualScreenPower.setInUse(context, this, true)
        DirectState.active.value = true
        applyInsets(insetsOf(if (config.hasUiConfig()) config.uiConfig else null, config.widthMargin, config.heightMargin))
        val channel = video ?: return
        val newEncoder = DirectVideo(
            w, h, frameRateOf(config), bitRateFor(w, h),
            onConfig = { data -> channel.sendCodecConfig(data, 0, data.size) },
            onFrame = { data, pts, key ->
                // 10 byte liberi prima del fotogramma: li usa l'impacchettamento del protocollo
                val buffer = ByteArray(HEADROOM + data.size)
                System.arraycopy(data, 0, buffer, HEADROOM, data.size)
                // Valori negativi dell'impostazione: l'immagine parte dopo il suono
                val delay = (-com.fcaronte.aabrowser.settings.AppSettings.directAvOffsetMs.value).coerceAtLeast(0).toLong()
                if (delay > 0 || videoLane.lastReleaseNs > System.nanoTime()) DirectDelay.run(videoLane, delay) { channel.sendFrame(buffer, HEADROOM, data.size, pts, key) {} }
                else channel.sendFrame(buffer, HEADROOM, data.size, pts, key) {}
            },
        )
        encoder?.stop()
        encoder = newEncoder
        try {
            newEncoder.start()
            projection.show(newEncoder.inputSurface ?: return, w, h, dpi)
        } catch (error: Exception) {
            AppLog.w(TAG, "projection failed: ${error.javaClass.simpleName} ${error.message}")
            stop()
        }
    }

    private fun onTouchReport(report: InputReport) {
        if (report.hasKeyEvent()) {
            val keys = report.keyEvent.keysList
            main.post { keys.forEach { onKey(it.keycode, it.down) } }
            return
        }
        if (!report.hasTouchEvent()) return
        val event = report.touchEvent
        main.post {
            if (closed || !projection.isShown) return@post
            VirtualScreenPower.touchOnCar()
            val panel = inputChannel?.touchScreen
            val mapper = touch ?: DirectTouch(
                panel?.width?.takeIf { it > 0 } ?: width, panel?.height?.takeIf { it > 0 } ?: height, width, height
            ).also { touch = it }
            mapper.convert(event)?.let { projection.dispatch(it) }
        }
    }

    // Tasti dell'autoradio e del volante: i numeri sono quelli dei KeyEvent di Android. Indietro e le frecce vanno alla Main,
    // i tasti multimediali al lettore (CarMediaService) come se fossero cuffie
    private var keysLogged = 0

    private fun onKey(code: Int, down: Boolean) {
        if (closed || code <= 0) return
        val event = android.view.KeyEvent(if (down) android.view.KeyEvent.ACTION_DOWN else android.view.KeyEvent.ACTION_UP, code)
        // Solo il codice (un numero): serve a sapere quale tasto manda l'autoradio per il microfono
        if (keysLogged < 60) {
            keysLogged++
            android.util.Log.i(TAG, "head unit key $code ${if (down) "down" else "up"}")
        }
        when (code) {
            // Tasto microfono del volante: l'assistente di CarWeb ascolta (microfono dell'auto), alla pressione
            android.view.KeyEvent.KEYCODE_VOICE_ASSIST, android.view.KeyEvent.KEYCODE_SEARCH ->
                if (down && !com.fcaronte.aabrowser.voice.VoiceCommandRouter.startListening()) android.util.Log.i(TAG, "voice key: no screen to listen")
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE,
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.KEYCODE_MEDIA_NEXT,
            android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS, android.view.KeyEvent.KEYCODE_MEDIA_STOP ->
                (context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager).dispatchMediaKeyEvent(event)
            else -> projection.dispatchKey(event)
        }
    }

    private fun end() {
        if (closed) return
        closed = true
        main.post {
            VirtualScreenPower.setInUse(context, this, false)
            DirectState.active.value = false
            audio.stopAll()
            encoder?.stop()
            encoder = null
            projection.release()
            onEnded(this)
        }
    }

    private fun sizeOf(resolution: VideoCodecResolutionType): Pair<Int, Int> = when (resolution) {
        VideoCodecResolutionType.VIDEO_800x480 -> 800 to 480
        VideoCodecResolutionType.VIDEO_1280x720 -> 1280 to 720
        VideoCodecResolutionType.VIDEO_1920x1080 -> 1920 to 1080
        VideoCodecResolutionType.VIDEO_2560x1440 -> 2560 to 1440
        VideoCodecResolutionType.VIDEO_3840x2160 -> 3840 to 2160
        VideoCodecResolutionType.VIDEO_720x1280 -> 720 to 1280
        VideoCodecResolutionType.VIDEO_1080x1920 -> 1080 to 1920
        VideoCodecResolutionType.VIDEO_1440x2560 -> 1440 to 2560
        VideoCodecResolutionType.VIDEO_2160x3840 -> 2160 to 3840
        else -> 800 to 480
    }

    private fun frameRateOf(config: VideoConfiguration): Int = if (config.frameRate.name.contains("60")) 60 else 30

    // Circa 0,12 bit per pixel e fotogramma, tra 2 e 12 Mbit/s: abbastanza per una pagina web senza appesantire il collegamento
    private fun bitRateFor(w: Int, h: Int): Int = (w.toLong() * h * 30 * 0.12).toInt().coerceIn(2_000_000, 12_000_000)

    companion object {
        private const val TAG = "DirectSession"
        private const val HEADROOM = 10
    }
}
