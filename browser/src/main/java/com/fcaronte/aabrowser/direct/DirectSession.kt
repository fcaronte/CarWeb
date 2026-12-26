package com.fcaronte.aabrowser.direct

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.fcaronte.aabrowser.input.CarPad
import com.fcaronte.aabrowser.ui.KnobPointer
import com.fcaronte.aabrowser.utils.DiagnosticLog
import com.fcaronte.aabrowser.utils.DiagnosticLog as Log
import aap_protobuf.service.inputsource.message.PointerActionOuterClass.PointerAction
import aap_protobuf.service.control.message.ServiceDiscoveryResponseOuterClass.ServiceDiscoveryResponse
import aap_protobuf.service.inputsource.message.InputReportOuterClass.InputReport
import aap_protobuf.service.media.sink.message.AudioStreamTypeOuterClass.AudioStreamType
import aap_protobuf.service.media.sink.message.VideoCodecResolutionTypeOuterClass.VideoCodecResolutionType
import aap_protobuf.service.media.shared.message.MediaCodecTypeOuterClass.MediaCodecType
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
import net.prototux.aare.aap.channels.BluetoothChannel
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
    private val usb: Boolean,
    private val onEnded: (DirectSession) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var stats: DirectStats? = null
    @Volatile private var bluetooth: BluetoothChannel? = null
    private val projection = DirectProjection(context)
    // Il focus audio dell'autoradio si chiede quando c'è suono e si rilascia col silenzio, come fa Android Auto: chiederlo
    // all'avvio, senza suono, lasciava la radio dell'auto (e dopo la sessione vocale del microfono tornava la radio)
    @Volatile private var soundOn = false
    private var focusRetries = 0
    private var focusWindowStart = 0L
    private val videoLane = DirectDelay.Lane()
    private val audio: DirectAudio = DirectAudio(context) { on ->
        soundOn = on
        Log.i(TAG, "audio focus ${if (on) "GAIN" else "RELEASE"} requested")
        session.requestAudioFocus(
            if (on) AudioFocusRequestType.AUDIO_FOCUS_GAIN else AudioFocusRequestType.AUDIO_FOCUS_RELEASE
        )
    }
    private var encoder: DirectVideo? = null
    @Volatile private var useHevc = false
    private var video: VideoChannel? = null
    private var nowPlaying: DirectNowPlaying? = null
    private var navFeed: DirectNavFeed? = null
    private var inputChannel: InputChannel? = null

    /** Manopola e touchpad dell'autoradio (vedi [KnobPointer]). */
    private val pointer: KnobPointer by lazy {
        KnobPointer({ projection.window }, { projection.isShown }, { projection.covered }, main)
    }
    private var carPad: CarPad? = null
    private var voiceKeyToAndroidAuto = false
    private val btTarget = com.fcaronte.aabrowser.ui.DirectBtTarget(
        decor = { projection.window },
        isShown = { !closed && projection.isShown && videoProjected && !DrivingState.isLocked },
    )
    private var inputLogged = 0
    private var touch: DirectTouch? = null

    /** Il canale video del cluster, se l'autoradio ne dichiara uno (vedi [DirectCluster]). */
    private var cluster: DirectCluster? = null
    private var width = 0
    private var height = 0

    @Volatile
    private var closed = false

    /** Chi mostra lo schermo ora: noi (video proiettato) o l'autoradio (nativo, dopo «Esci»). */
    @Volatile
    private var videoProjected = true
    private var focusRepeated = false

    /** Vero mentre la marcia è la retromarcia: per sapere quando se ne esce (vedi [onSensors] del canale sensori). */
    private var wasReverseGear = false

    private val session = AapSession(
        transport, identity,
        PhoneDescription(Build.MODEL ?: "Android", "CarWeb", instanceId = "carweb-direct"),
        object : AapSession.Callbacks {
            override fun onServiceDiscovery(session: AapSession, response: ServiceDiscoveryResponse): List<ServiceChannel> {
                logVideoSinks(response)
                logAllServices(response)
                val mainVideo = mainVideoService(response)
                return response.channelsList.mapNotNull { service ->
                    when {
                        // Un servizio video che non è lo schermo principale (cluster, ausiliario) non tocca [video], la
                        // proiezione né i tocchi: prima ogni servizio video li prendeva e l'ultimo vinceva (visto nel log del
                        // DHU del 06/12/2026: il cluster partiva e subito dopo veniva smontato dal principale)
                        service.hasMediaSinkService() && service.mediaSinkService.videoConfigsCount > 0 && service !== mainVideo ->
                            DirectCluster.channelFor(service, context, main) { cluster = it }
                        service.hasMediaSinkService() && service.mediaSinkService.videoConfigsCount > 0 -> {
                            useHevc = decideCodec(service.mediaSinkService)
                            VideoChannel(
                                service, videoListener,
                                if (useHevc) MediaCodecType.MEDIA_CODEC_VIDEO_H265 else MediaCodecType.MEDIA_CODEC_VIDEO_H264_BP
                            ).also { video = it }
                        }
                        // Musica e voce del navigatore passano da Shizuku (DirectAudio); gli altri canali si aprono e restano muti
                        service.hasMediaSinkService() && service.mediaSinkService.audioType != AudioStreamType.AUDIO_STREAM_TELEPHONY ->
                            AudioChannel(service, object : AudioChannel.Listener {
                                override fun onAudioReady(channel: AudioChannel, config: AudioConfiguration) {
                                    val kind = when (channel.streamType) {
                                        // AUDIO_STREAM_SYSTEM_AUDIO: un solo canale per tutto (visto con Open Headunit in self,
                                        // 29/11/2026: il canale si apriva e la car dava il CONFIG, ma senza un kind restava muto,
                                        // niente «DirectAudio: capture» nel registro). Vale come il canale principale
                                        AudioStreamType.AUDIO_STREAM_MEDIA, AudioStreamType.AUDIO_STREAM_SYSTEM_AUDIO -> 0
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
                        }).also {
                            inputChannel = it
                            logInputService(it)
                        }
                        service.hasSensorSourceService() -> SensorChannel(service, object : SensorChannel.Listener {
                            override fun onSensors(batch: SensorBatch) {
                                // Stato di guida dell'autoradio: lo stesso dato che dava Android Auto (0 = ferma, altro = in movimento)
                                batch.drivingStatusDataList.lastOrNull()?.let { DrivingState.onStatus(it.status, "direct") }
                                batch.nightModeDataList.lastOrNull()?.takeIf { it.hasNightMode() }?.let {
                                    if (DirectState.carNight != it.nightMode) Log.i(TAG, "car night mode: ${it.nightMode}")
                                    DirectState.carNight = it.nightMode
                                }
                                // La retromarcia toglie il focus video (l'autoradio mostra la telecamera): alcune autoradio,
                                // uscendo dalla retromarcia, non lo richiedono mai indietro da sole (segnalato dall'utente,
                                // 05/12/2026: "quando tolgo la retromarcia non si riapre l'app"). La marcia è un segnale
                                // chiaro e indipendente dal video (a differenza di un NATIVE qualunque, che può anche
                                // essere l'uscita voluta verso un'altra schermata dell'autoradio): si richiede di nuovo il
                                // proiettato solo quando si esce DAVVERO dalla retromarcia, e solo se non lo avevamo già
                                batch.gearDataList.lastOrNull()?.gear?.let { gear ->
                                    val isReverse = gear == aap_protobuf.service.sensorsource.message.GearOuterClass.Gear.GEAR_REVERSE
                                    if (wasReverseGear && !isReverse && !videoProjected) {
                                        Log.i(TAG, "reverse gear ended: asking for the projected video focus back")
                                        video?.requestProjectedFocus()
                                    }
                                    wasReverseGear = isReverse
                                }
                            }
                        })
                        service.hasNavigationStatusService() -> {
                            // Diagnostico per il cockpit (progetto in TODO, 07/12/2026): il canale esiste ma non manda
                            // ancora niente. Serve sapere se le auto usate dichiarano il cluster a IMMAGINI (unico modo
                            // per mandarci qualcosa di nostro) o solo a ENUM/testo (navigazione nativa, inutile per noi)
                            val nav = service.navigationStatusService
                            val type = if (nav.hasType()) nav.type.name else "not given"
                            val images = if (nav.hasImageOptions()) "${nav.imageOptions.width}x${nav.imageOptions.height} ${nav.imageOptions.colourDepthBits} bit" else "none"
                            Log.i(TAG, "navigation status service: cluster type=$type minInterval=${nav.minimumIntervalMs}ms imageOptions=$images")
                            NavigationStatusChannel(service).also { channel ->
                                navFeed?.stop()
                                navFeed = DirectNavFeed(context, channel).also { it.start() }
                            }
                        }
                        service.hasMediaPlaybackService() -> MediaPlaybackChannel(service).also { channel ->
                            nowPlaying?.stop()
                            nowPlaying = DirectNowPlaying(context, channel).also { it.start() }
                        }
                        // Solo a cavo: un'Audi stacca il Bluetooth finché il telefono non si presenta (ipotesi, 20/12/2026).
                        // In wireless il collegamento parte già dal Bluetooth e funziona: non si tocca
                        usb && service.hasBluetoothService() -> BluetoothChannel(service, null, object : BluetoothChannel.Listener {
                            override fun onPairingResponse(alreadyPaired: Boolean, ok: Boolean) {
                                AppLog.i(TAG, "bluetooth: the car answered, ok=$ok already paired=$alreadyPaired")
                            }
                            override fun onAuthenticationData(authData: String) {
                                AppLog.i(TAG, "bluetooth: the car sent pairing data (not handled)")
                            }
                        }).also { bluetooth = it }
                        else -> null
                    }
                }
            }

            override fun onRunning(session: AapSession) {
                AppLog.i(TAG, "running with head unit ${session.headUnitVersion}")
                video?.requestProjectedFocus()
                introducePhone()
            }

            override fun onAudioFocus(session: AapSession, notification: AudioFocusNotification) {
                val state = notification.focusState
                Log.i(TAG, "head unit audio focus: $state sound=$soundOn")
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
                Log.i(TAG, "video config $i: codec=${if (c.hasVideoCodecType()) c.videoCodecType.name else "not given"} ${c.codecResolution} ${c.frameRate} density=${c.density} margins=${c.widthMargin}x${c.heightMargin} ui=${if (c.hasUiConfig()) c.uiConfig.toString().replace("\n", " ") else "none"}")
            }
            // Solo le configurazioni del codec scelto (H.265 se parte, altrimenti quelle senza H.265); se non ce ne sono, tutte
            val allowed = configs.indices.filter { (configs[it].hasVideoCodecType() && configs[it].videoCodecType == MediaCodecType.MEDIA_CODEC_VIDEO_H265) == useHevc }
                .ifEmpty { configs.indices.toList() }
            val chosen = pickByUser(allowed.map { configs[it] })?.let { allowed[it] }
                ?: preferred.firstOrNull { it in allowed } ?: allowed.first()
            Log.i(TAG, "video config chosen: $chosen (setting ${com.fcaronte.aabrowser.settings.AppSettings.directResolution.value})")
            return chosen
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
            Log.i(TAG, "video focus: ${if (projected) "projected" else "native"}")
            videoProjected = projected
            if (projected) encoder?.requestKeyFrame()
            // Audi A6 (architettorei, 22/12/2026, USB): la sessione è già pronta e l'autoradio ha detto «proiettato», ma lo schermo
            // resta sull'avviso «modifiche sul telefono» finché non si rientra in Android Auto dal menu. Una sola richiesta in
            // più 2 s dopo la prima conferma, solo su USB (da provare: se non serve si toglie)
            if (projected && usb && !focusRepeated) {
                focusRepeated = true
                main.postDelayed({
                    if (!closed && videoProjected) {
                        Log.i(TAG, "video focus: asked again after the first confirmation")
                        video?.requestProjectedFocus()
                    }
                }, FOCUS_REPEAT_DELAY_MS)
            }
        }

        override fun onKeyFrameNeeded() {
            encoder?.requestKeyFrame()
        }
    }

    private fun introducePhone() {
        val channel = bluetooth ?: return
        com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.bluetoothAddress(context) { address ->
            val send = address != null && channel.opened
            AppLog.i(TAG, "bluetooth: phone address ${if (address != null) "read" else "not available"}, channel open=${channel.opened}, introducing the phone=$send")
            if (send) runCatching { channel.requestPairing(address!!) }.onFailure { AppLog.i(TAG, "bluetooth: request failed ${it.javaClass.simpleName}") }
        }
    }

    fun start() = session.start()

    /** Ritenta i canali audio già aperti ma rimasti muti (Shizuku o la condivisione dello schermo non erano ancora pronti). */
    fun retryAudio() = audio.retry()

    /** Shizuku è tornato (si chiude un momento collegando l'USB): i canali senza audio riprovano. */
    fun audioBack() = audio.shizukuBack()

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
        coverLeft = edges[0]; coverRight = edges[2]
        Log.i(TAG, "head unit covers: left=${edges[0]} top=${edges[1]} right=${edges[2]} bottom=${edges[3]} px")
        projection.setInsets(edges[0], edges[1], edges[2], edges[3])
    }

    private fun startProjection(config: VideoConfiguration) {
        if (closed) return
        val (w, h) = sizeOf(config.codecResolution)
        width = w
        height = h
        touchOffsetX = config.widthMargin / 2
        touchOffsetY = config.heightMargin / 2
        touch = null
        val baseDpi = config.density.takeIf { it > 0 } ?: 160
        // Densità a piacere (solo modalità diretta): la risoluzione resta, cambia la grandezza di tutto quello che si vede.
        // Ricordata per auto (DirectCars.dpiFor), non solo come valore globale: così un'auto non eredita la scelta di un'altra.
        val dpi = (baseDpi * DirectCars.dpiFor(DirectState.connectedCarAddress) / 100).coerceIn(80, 640)
        Log.i(TAG, "display density: head unit $baseDpi -> $dpi")
        // Il telefono che dorme ferma la Main sull'autoradio (il display virtuale sta nel suo gruppo di display): lo si tiene
        // sveglio, con la schermata di attesa nera, finché la sessione c'è (come per le app del telefono sull'auto)
        if (com.fcaronte.aabrowser.settings.AppSettings.directKeepAwake.value) VirtualScreenPower.setInUse(context, this, true)
        DirectState.active.value = true
        // Il trackpad del telefono (BtInputActivity) comanda anche lo schermo della modalità diretta
        main.post { if (!closed) com.fcaronte.aabrowser.input.BtInputRouter.register(btTarget) }
        DirectAndroidAuto.endTemporary(context)
        DirectAndroidAuto.lend(context)
        com.fcaronte.aabrowser.utils.BackgroundRest.check()
        com.fcaronte.aabrowser.phone.PhoneMessagesGate.update(context)
        com.fcaronte.aabrowser.mediaservice.ResumeHost.stop("a direct session started")
        com.fcaronte.aabrowser.voice.ResumeGate.reset()
        if (usb) {
            var done = false
            DirectState.refocusAfterFirstFrame = {
                if (!done && !closed) {
                    done = true
                    Log.i(TAG, "first frame of Android Auto: native then projected focus, like Home and reselecting on the head unit")
                    video?.requestNativeFocus()
                    main.postDelayed({ if (!closed) video?.requestProjectedFocus() }, 1_200L)
                }
            }
        }
        DirectState.leaveToHeadUnit = {
            Log.i(TAG, "exit: asking the head unit to show its own screen (the link stays up)")
            video?.requestNativeFocus()
        }
        applyInsets(insetsOf(if (config.hasUiConfig()) config.uiConfig else null, config.widthMargin, config.heightMargin))
        val channel = video ?: return
        val newEncoder = DirectVideo(
            w, h, fpsFor(config), bitRateFor(w, h), maxFps = if (limitedTo30()) 30 else 0, hevc = useHevc,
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
        stats?.stop()
        stats = DirectStats(context, main, newEncoder, "${w}x$h dpi=$dpi head unit ${frameRateOf(config)} fps, limit ${if (limitedTo30()) "30" else "none"}").also { it.start() }
        try {
            newEncoder.start()
            projection.show(newEncoder.inputSurface ?: return, w, h, dpi)
            // I DPI cambiati nelle Impostazioni valgono subito: cambia solo il display virtuale del telefono, l'autoradio non ne sa niente
            DirectState.applyDensity = {
                main.post {
                    if (!closed) {
                        val now = (baseDpi * DirectCars.dpiFor(DirectState.connectedCarAddress) / 100).coerceIn(80, 640)
                        Log.i(TAG, "display density changed live: $now")
                        projection.setDensity(w, h, now)
                    }
                }
            }
        } catch (error: Exception) {
            Log.w(TAG, "projection failed: ${error.javaClass.simpleName} ${error.message}")
            // H.265 che non parte: le prossime volte si resta su H.264 (fino al riavvio dell'app)
            if (useHevc) DirectState.hevcFailed = true
            stop()
        }
    }

    private var touchesLogged = 0
    @Volatile private var touchOffsetX = 0
    @Volatile private var touchOffsetY = 0
    private var coverLeft = 0
    private var coverRight = 0

    // Cosa dichiara l'autoradio per i comandi: con il log di chi ha un'auto che non possiamo provare è l'unico modo di saperlo
    private fun logInputService(channel: InputChannel) {
        val pad = channel.touchPad
        DiagnosticLog.i(
            INPUT_TAG,
            "car input: touchscreens=${channel.touchscreens.size} touchpad=" +
                (pad?.let { "${it.width}x${it.height} uiNavigation=${it.uiNavigation} absolute=${it.uiAbsolute} tapAsSelect=${it.tapAsSelect} sensitivity=${it.sensitivity}" } ?: "none") +
                " keys=${channel.keycodes}"
        )
    }

    private fun logInput(text: String) {
        if (inputLogged >= INPUT_LOG_LIMIT) return
        inputLogged++
        DiagnosticLog.i(INPUT_TAG, text)
    }

    private fun onRotary(report: InputReport) {
        report.relativeEvent.dataList.forEach { rel ->
            logInput("rotary key=${rel.keycode} delta=${rel.delta}")
            if (!closed && projection.isShown && rel.delta != 0) {
                VirtualScreenPower.touchOnCar()
                pointer.rotate(rel.delta)
            }
        }
    }

    private fun onTouchPad(report: InputReport) {
        val event = report.touchpadEvent
        val action = when (event.action) {
            PointerAction.ACTION_DOWN -> CarPad.Action.DOWN
            PointerAction.ACTION_UP -> CarPad.Action.UP
            PointerAction.ACTION_MOVED -> CarPad.Action.MOVE
            PointerAction.ACTION_POINTER_DOWN, PointerAction.ACTION_POINTER_UP -> CarPad.Action.FINGERS
            else -> return
        }
        val points = event.pointerDataList.map { it.x to it.y }
        if (action != CarPad.Action.MOVE) logInput("touchpad $action ${points.joinToString()}")
        if (closed || !projection.isShown) return
        val pad = carPad ?: inputChannel?.touchPad.let { CarPad(it?.width ?: 0, it?.tapAsSelect == true) }.also { carPad = it }
        val gesture = pad.handle(action, points, android.os.SystemClock.uptimeMillis()) ?: return
        VirtualScreenPower.touchOnCar()
        pointer.gesture(gesture)
    }

    private fun onTouchReport(report: InputReport) {
        if (report.hasKeyEvent()) {
            val keys = report.keyEvent.keysList
            main.post { keys.forEach { onKey(it.keycode, it.down) } }
        }
        if (report.hasRelativeEvent()) main.post { onRotary(report) }
        if (report.hasTouchpadEvent()) main.post { onTouchPad(report) }
        if (!report.hasTouchEvent()) return
        val event = report.touchEvent
        main.post {
            if (closed || !projection.isShown) return@post
            VirtualScreenPower.touchOnCar()
            pointer.hide()
            val panel = inputChannel?.touchScreen
            val mapper = touch ?: DirectTouch(
                panel?.width?.takeIf { it > 0 } ?: width, panel?.height?.takeIf { it > 0 } ?: height, width, height,
                touchOffsetX, touchOffsetY
            ).also {
                touch = it
                // Per capire i tocchi sfalsati (autoradio in verticale con i margini): cosa dichiara il pannello e a cosa va
                val all = inputChannel?.let { c -> c.touchscreens.joinToString { t -> "${t.width}x${t.height}${if (t.isSecondary) " secondary" else ""}" } }
                Log.i(TAG, "touch: panel ${panel?.width}x${panel?.height} (all: $all) -> display ${width}x$height, head unit covers $coverLeft/$coverRight px left/right, touch offset $touchOffsetX,$touchOffsetY")
            }
            if (event.action == PointerAction.ACTION_DOWN && touchesLogged < 40) {
                touchesLogged++
                val first = event.pointerDataList.firstOrNull()
                Log.i(TAG, "touch down ${first?.x},${first?.y} (panel ${panel?.width}x${panel?.height})")
            }
            mapper.convert(event)?.let { projection.dispatch(it) }
        }
    }

    // Tasti dell'autoradio e del volante: i numeri sono quelli dei KeyEvent di Android. Indietro e le frecce vanno alla Main,
    // i tasti multimediali al lettore (CarMediaService) come se fossero cuffie
    private fun onKey(code: Int, down: Boolean) {
        if (closed || code <= 0) return
        val event = android.view.KeyEvent(if (down) android.view.KeyEvent.ACTION_DOWN else android.view.KeyEvent.ACTION_UP, code)
        // Solo il codice (un numero): serve a sapere quali tasti manda l'autoradio
        logInput("head unit key $code ${if (down) "down" else "up"}")
        val touchScreen = inputChannel?.touchScreen != null
        // Con Android Auto collegato dentro CarWeb il tasto di Google è suo (pressione e rilascio, per la pressione lunga);
        // il rilascio va dove è andata la pressione
        if (code == android.view.KeyEvent.KEYCODE_VOICE_ASSIST || code == android.view.KeyEvent.KEYCODE_SEARCH) {
            if (down) voiceKeyToAndroidAuto = com.fcaronte.aabrowser.ui.HeadUnitState.keys?.invoke(code, true) == true
            else if (voiceKeyToAndroidAuto) com.fcaronte.aabrowser.ui.HeadUnitState.keys?.invoke(code, false)
            if (voiceKeyToAndroidAuto) return
        }
        when (code) {
            // Tasto microfono del volante: l'assistente di CarWeb ascolta (microfono dell'auto), alla pressione
            android.view.KeyEvent.KEYCODE_VOICE_ASSIST, android.view.KeyEvent.KEYCODE_SEARCH ->
                if (down && !com.fcaronte.aabrowser.voice.VoiceCommandRouter.startListening()) Log.i(TAG, "voice key: no screen to listen")
            // Tasti del volante «rispondi» e «chiudi»: alla pressione, come i tasti della scheda della chiamata
            android.view.KeyEvent.KEYCODE_CALL, android.view.KeyEvent.KEYCODE_ENDCALL -> if (down) wheelCallKey(code)
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY, android.view.KeyEvent.KEYCODE_MEDIA_PAUSE,
            android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.KEYCODE_MEDIA_NEXT,
            android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS, android.view.KeyEvent.KEYCODE_MEDIA_STOP ->
                (context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager).dispatchMediaKeyEvent(event)
            // Tasto Home dell'autoradio con lo schermo nativo in vista (dopo «Esci»): l'utente vuole tornare a
            // CarWeb. Mandarlo al solo display virtuale non serve a niente (nessun launcher dietro lo riceve):
            // si richiede di nuovo il focus video (29/11/2026, log dell'utente: una ventina di «head unit key 3»
            // e «head unit key 65537» dopo «Esci», senza che il video tornasse)
            android.view.KeyEvent.KEYCODE_HOME -> if (down && !videoProjected) video?.requestProjectedFocus()
            // Frecce, conferma e manopola vanno al puntatore. Indietro sempre: un tasto mandato alla finestra non faceva
            // niente (non c'è chi lo raccolga), serve il passo della Main
            else -> if (!pointer.key(code, down, touchScreen, backAlways = true)) projection.dispatchKey(event)
        }
    }

    private fun wheelCallKey(code: Int) {
        val state = com.fcaronte.aabrowser.phone.PhoneCalls.status(context).state
        val done = when {
            code == android.view.KeyEvent.KEYCODE_CALL && state == com.fcaronte.aabrowser.phone.PhoneCalls.State.RINGING ->
                com.fcaronte.aabrowser.phone.PhoneCalls.answer(context)
            code == android.view.KeyEvent.KEYCODE_ENDCALL && state != com.fcaronte.aabrowser.phone.PhoneCalls.State.IDLE ->
                com.fcaronte.aabrowser.phone.PhoneCalls.hangUp(context)
            else -> false
        }
        Log.i(TAG, "wheel call key $code, call state $state -> ${if (done) "done" else "nothing"}")
    }

    private fun end() {
        if (closed) return
        closed = true
        main.post {
            VirtualScreenPower.setInUse(context, this, false)
            DirectState.active.value = false
            com.fcaronte.aabrowser.phone.PhoneMessagesGate.update(context)
            DirectState.endedAt = android.os.SystemClock.elapsedRealtime()
            DirectState.carNight = null
            com.fcaronte.aabrowser.voice.ResumeGate.directSessionEnded()
            DirectState.leaveToHeadUnit = null
            DirectState.refocusAfterFirstFrame = null
            DirectState.applyDensity = null
            pointer.hide()
            com.fcaronte.aabrowser.input.BtInputRouter.unregister(btTarget)
            btTarget.release()
            DirectAndroidAuto.takeBack(context)
            audio.stopAll()
            nowPlaying?.stop()
            nowPlaying = null
            navFeed?.stop()
            navFeed = null
            stats?.stop()
            encoder?.stop()
            encoder = null
            cluster?.release()
            cluster = null
            projection.release()
            onEnded(this)
        }
    }

    // Scelta dell'utente (Impostazioni > Modalità diretta): la più alta o la più bassa tra quelle che l'autoradio offre, o una precisa
    // (anche in verticale, se l'autoradio è verticale). Se non c'è, vale la preferita dell'autoradio
    private fun pickByUser(configs: List<VideoConfiguration>): Int? {
        val setting = com.fcaronte.aabrowser.settings.AppSettings.directResolution.value
        if (setting == "auto" || configs.isEmpty()) return null
        fun area(i: Int) = sizeOf(configs[i].codecResolution).let { it.first * it.second }
        val all = configs.indices.filter { area(it) > 0 }
        return when (setting) {
            "highest" -> all.maxByOrNull { area(it) }
            "lowest" -> all.minByOrNull { area(it) }
            else -> {
                val (w, h) = setting.split("x").let { (it.getOrNull(0)?.toIntOrNull() ?: 0) to (it.getOrNull(1)?.toIntOrNull() ?: 0) }
                all.firstOrNull { sizeOf(configs[it].codecResolution).let { s -> (s.first == w && s.second == h) || (s.first == h && s.second == w) } }
            }
        }
    }


    /**
     * Il codec dell'immagine: H.264 di serie. Con l'opzione H.265 si usa solo se l'autoradio lo offre (in una configurazione o come
     * tipo del servizio), il telefono ha un codificatore e non è già fallito in questa esecuzione dell'app. Il registro dice sempre
     * cosa offre l'autoradio e cosa sa fare il telefono.
     */
    /**
     * Lo schermo principale tra i servizi video dichiarati: quello di tipo MAIN o senza tipo (autoradio che non lo dicono:
     * come prima), altrimenti il primo. Gli altri (cluster, ausiliario) li gestisce [DirectCluster].
     */
    private fun mainVideoService(response: ServiceDiscoveryResponse): aap_protobuf.service.ServiceOuterClass.Service? {
        val sinks = response.channelsList.filter { it.hasMediaSinkService() && it.mediaSinkService.videoConfigsCount > 0 }
        return sinks.firstOrNull { !it.mediaSinkService.hasDisplayType() || it.mediaSinkService.displayType == aap_protobuf.service.media.sink.message.DisplayTypeOuterClass.DisplayType.DISPLAY_TYPE_MAIN }
            ?: sinks.firstOrNull()
    }

    /**
     * Diagnostica per "invia al cockpit" (06/12/2026): ogni servizio video che l'autoradio dichiara, con il suo tipo di
     * display (principale, cluster, ausiliario). Serve a sapere se la sua autoradio offre un canale video per il cluster.
     * Solo log: oggi ogni servizio video diventa un [VideoChannel] e l'ultimo prende il posto di [video].
     */
    /**
     * Diagnostica (21/12/2026, idea dell'utente: leggere la radio dell'auto): tutti i servizi che l'autoradio dichiara, per tipo,
     * e per la radio le bande e le proprietà. Solo log, nessun dato personale. Serve a sapere se la sua autoradio espone
     * FM/DAB/HD al telefono (e con quali messaggi) prima di costruire qualcosa.
     */
    private fun logAllServices(response: ServiceDiscoveryResponse) {
        val counts = sortedMapOf<String, Int>()
        for (service in response.channelsList) {
            val kinds = buildList {
                if (service.hasSensorSourceService()) add("sensors")
                if (service.hasMediaSinkService()) add(if (service.mediaSinkService.videoConfigsCount > 0) "video" else "audio-sink")
                if (service.hasInputSourceService()) add("input")
                if (service.hasMediaSourceService()) add("mic")
                if (service.hasBluetoothService()) add("bluetooth")
                if (service.hasRadioService()) add("RADIO")
                if (service.hasNavigationStatusService()) add("navigation-status")
                if (service.hasMediaPlaybackService()) add("media-playback")
                if (service.hasPhoneStatusService()) add("phone-status")
                if (service.hasMediaBrowserService()) add("media-browser")
                if (service.hasVendorExtensionService()) add("vendor")
                if (service.hasGenericNotificationService()) add("notifications")
                if (service.hasWifiProjectionService()) add("wifi")
                if (service.hasCarControlService()) add("car-control")
                if (service.hasCarLocalMediaService()) add("car-local-media")
                if (service.hasBufferedMediaService()) add("buffered-media")
                if (service.hasCarIntentService()) add("car-intent")
            }
            (kinds.ifEmpty { listOf("other") }).forEach { counts[it] = (counts[it] ?: 0) + 1 }
        }
        Log.i(TAG, "head unit services: ${counts.entries.joinToString { "${it.key}=${it.value}" }}")
        val radios = response.channelsList.filter { it.hasRadioService() }
        if (radios.isEmpty()) {
            Log.i(TAG, "head unit radio: not declared")
            return
        }
        radios.forEach { service ->
            val radio = service.radioService
            val bands = radio.radioConfiguration.bandConfigsList.joinToString("; ") { group -> group.bandsList.joinToString("/") { it.name.removePrefix("RADIO_BAND_") } }
            val props = radio.radioPropertiesList.joinToString("; ") {
                "${if (it.hasType()) it.type.name else "?"} region=${if (it.hasRegion()) it.region.name else "?"} rds=${if (it.hasRds()) it.rds.name else "?"} mute=${it.muteCapability} presets=${it.stationPresetsAccess}"
            }
            Log.i(TAG, "head unit radio: declared, bands=[${bands}] properties=${radio.radioPropertiesCount} [$props]")
        }
    }

    private fun logVideoSinks(response: ServiceDiscoveryResponse) {
        val sinks = response.channelsList.filter { it.hasMediaSinkService() && it.mediaSinkService.videoConfigsCount > 0 }
        Log.i(TAG, "video services declared: ${sinks.size}")
        sinks.forEachIndexed { index, service ->
            val sink = service.mediaSinkService
            val display = if (sink.hasDisplayType()) sink.displayType.name else "not given"
            val configs = sink.videoConfigsList.joinToString { "${it.codecResolution.name}/${it.frameRate.name}/${it.density}dpi" }
            Log.i(TAG, "video service #$index: display=$display configs=${sink.videoConfigsCount} [$configs]")
        }
    }

    private fun decideCodec(sink: aap_protobuf.service.media.sink.MediaSinkServiceOuterClass.MediaSinkService): Boolean {
        val types = sink.videoConfigsList.mapNotNull { if (it.hasVideoCodecType()) it.videoCodecType.name else null }.distinct()
        val offered = sink.videoConfigsList.any { it.hasVideoCodecType() && it.videoCodecType == MediaCodecType.MEDIA_CODEC_VIDEO_H265 } ||
            sink.availableType == MediaCodecType.MEDIA_CODEC_VIDEO_H265
        val phone = DirectVideo.encoders()
        Log.i(TAG, "codecs: head unit service type ${if (sink.hasAvailableType()) sink.availableType.name else "not given"}, " +
            "configs ${if (types.isEmpty()) "none say" else types.joinToString()}; phone encoders $phone")
        val wanted = com.fcaronte.aabrowser.settings.AppSettings.directCodec.value == "h265"
        // Una «autoradio» che offre solo H.265 (Open Headunit su un telefono: registro del 26/12/2026) rifiuta il video H.264 e chiude
        // il collegamento: con l'impostazione su H.264 il suo «Media Setup rejected: codec 3». Se le configurazioni dichiarano
        // espressamente dei codec e nessuno è H.264, si usa H.265 anche contro l'impostazione (se il telefono lo sa fare)
        val onlyHevc = offered && types.isNotEmpty() && types.none { it == MediaCodecType.MEDIA_CODEC_VIDEO_H264_BP.name }
        val use = (wanted || onlyHevc) && offered && phone.contains("H.265") && !DirectState.hevcFailed
        Log.i(TAG, "codec chosen: ${if (use) "H.265" else "H.264"} (setting ${if (wanted) "H.265" else "H.264"}, offered $offered, only H.265 offered $onlyHevc, failed before ${DirectState.hevcFailed})")
        return use
    }

    private fun limitedTo30() = com.fcaronte.aabrowser.settings.AppSettings.directFpsLimit.value == "30"

    private fun fpsFor(config: VideoConfiguration): Int = if (limitedTo30()) minOf(30, frameRateOf(config)) else frameRateOf(config)

    private fun frameRateOf(config: VideoConfiguration): Int = if (config.frameRate.name.contains("60")) 60 else 30

    // Circa 0,12 bit per pixel e fotogramma, tra 2 e 12 Mbit/s: abbastanza per una pagina web senza appesantire il collegamento
    private fun bitRateFor(w: Int, h: Int): Int = (w.toLong() * h * 30 * 0.12).toInt().coerceIn(2_000_000, 12_000_000)

    companion object {
        private const val TAG = "DirectSession"
        private const val FOCUS_REPEAT_DELAY_MS = 2_000L
        private const val HEADROOM = 10
        private const val INPUT_TAG = "DirectInput"
        private const val INPUT_LOG_LIMIT = 150

        internal fun sizeOf(resolution: VideoCodecResolutionType): Pair<Int, Int> = when (resolution) {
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
    }
}
