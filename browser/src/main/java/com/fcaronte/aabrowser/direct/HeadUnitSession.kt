// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import aap_protobuf.service.ServiceOuterClass.Service
import aap_protobuf.service.inputsource.message.KeyEventOuterClass.KeyEvent
import aap_protobuf.service.inputsource.message.TouchEventOuterClass.TouchEvent
import aap_protobuf.service.inputsource.message.PointerActionOuterClass.PointerAction
import aap_protobuf.service.inputsource.message.InputReportOuterClass.InputReport
import aap_protobuf.service.control.message.ByeByeReasonOuterClass.ByeByeReason
import aap_protobuf.service.control.message.NavFocusNotificationOuterClass.NavFocusNotification
import aap_protobuf.service.control.message.NavFocusTypeOuterClass.NavFocusType
import aap_protobuf.service.media.source.message.MicrophoneRequestOuterClass.MicrophoneRequest
import aap_protobuf.service.media.source.message.MicrophoneResponseOuterClass.MicrophoneResponse
import aap_protobuf.service.media.source.MediaSourceServiceOuterClass.MediaSourceService
import aap_protobuf.service.media.shared.message.AudioConfigurationOuterClass.AudioConfiguration
import aap_protobuf.service.media.sink.message.AudioStreamTypeOuterClass.AudioStreamType
import aap_protobuf.service.control.message.AudioFocusStateTypeOuterClass.AudioFocusStateType
import aap_protobuf.service.control.message.AudioFocusRequestTypeOuterClass.AudioFocusRequestType
import aap_protobuf.service.control.message.AudioFocusRequestOuterClass.AudioFocusRequest
import aap_protobuf.service.control.message.AudioFocusNotificationOuterClass.AudioFocusNotification
import aap_protobuf.service.control.message.AuthResponseOuterClass.AuthResponse
import aap_protobuf.service.control.message.ByeByeRequestOuterClass.ByeByeRequest
import aap_protobuf.service.control.message.ByeByeResponseOuterClass.ByeByeResponse
import aap_protobuf.service.control.message.ChannelOpenResponseOuterClass.ChannelOpenResponse
import aap_protobuf.service.control.message.ConnectionConfigurationOuterClass.ConnectionConfiguration
import aap_protobuf.service.control.message.HeadUnitInfoOuterClass.HeadUnitInfo
import aap_protobuf.service.control.message.PingConfigurationOuterClass.PingConfiguration
import aap_protobuf.service.control.message.PingRequestOuterClass.PingRequest
import aap_protobuf.service.control.message.PingResponseOuterClass.PingResponse
import aap_protobuf.service.control.message.ServiceDiscoveryResponseOuterClass.ServiceDiscoveryResponse
import aap_protobuf.service.inputsource.InputSourceServiceOuterClass.InputSourceService
import aap_protobuf.service.media.shared.message.ConfigOuterClass.Config
import aap_protobuf.service.media.shared.message.MediaCodecTypeOuterClass.MediaCodecType
import aap_protobuf.service.media.shared.message.StartOuterClass.Start
import aap_protobuf.service.media.sink.MediaSinkServiceOuterClass.MediaSinkService
import aap_protobuf.service.media.sink.message.KeyBindingResponseOuterClass.KeyBindingResponse
import aap_protobuf.service.media.sink.message.VideoCodecResolutionTypeOuterClass.VideoCodecResolutionType
import aap_protobuf.service.media.sink.message.VideoConfigurationOuterClass.VideoConfiguration
import aap_protobuf.service.media.sink.message.VideoFrameRateTypeOuterClass.VideoFrameRateType
import aap_protobuf.service.media.source.message.AckOuterClass.Ack
import aap_protobuf.service.media.video.message.VideoFocusModeOuterClass.VideoFocusMode
import aap_protobuf.service.media.video.message.VideoFocusNotificationOuterClass.VideoFocusNotification
import aap_protobuf.service.media.video.message.VideoFocusRequestNotificationOuterClass.VideoFocusRequestNotification
import aap_protobuf.service.sensorsource.SensorSourceServiceOuterClass.SensorSourceService
import aap_protobuf.service.sensorsource.message.DrivingStatusDataOuterClass.DrivingStatusData
import aap_protobuf.service.sensorsource.message.NightModeDataOuterClass.NightModeData
import aap_protobuf.service.sensorsource.message.SensorBatchOuterClass.SensorBatch
import aap_protobuf.service.sensorsource.message.SensorOuterClass.Sensor
import aap_protobuf.service.sensorsource.message.SensorRequestOuterClass.SensorRequest
import aap_protobuf.service.sensorsource.message.SensorTypeOuterClass.SensorType
import aap_protobuf.shared.MessageStatusOuterClass.MessageStatus
import android.content.Context
import android.content.res.Configuration
import android.media.AudioAttributes
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.settings.ThemeMode
import android.view.Surface
import com.fcaronte.aabrowser.utils.DiagnosticLog as Log
import com.google.protobuf.MessageLite
import net.prototux.aare.aap.AapMessage
import net.prototux.aare.aap.ControlMsg
import net.prototux.aare.aap.Cryptor
import net.prototux.aare.aap.FrameReader
import net.prototux.aare.aap.FrameWriter
import net.prototux.aare.aap.InputMsg
import net.prototux.aare.aap.MediaMsg
import net.prototux.aare.aap.SensorMsg
import net.prototux.aare.aap.SocketTransport
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.Executors

/**
 * CarWeb che fa da autoradio verso Android Auto vero, sul server dell'head unit del telefono (127.0.0.1:5277, si avvia dalle
 * impostazioni sviluppatore di Android Auto): il video che arriva va sulla [surface] ([HeadUnitVideo]), i tocchi sulla vista
 * tornano indietro con [touch]. Una sessione per apertura: [start] e poi [stop]. Modellata su `HeadUnitSimulator` del modulo `aap`.
 *
 * Dichiara video, tre uscite audio, microfono, input e sensori (niente navigazione, radio, Bluetooth). Con i soli video,
 * input e sensori Android Auto chiudeva il collegamento un secondo dopo aver letto l'elenco (registro dell'11/12/2026).
 * L'audio ricevuto suona sul telefono ([HeadUnitAudio]), il microfono resta muto.
 */
class HeadUnitSession(
    private val context: Context,
    private val screen: HeadUnitScreen,
    private val surface: Surface,
    /** Un nuovo tentativo mentre si aspetta che l'utente accenda il server: se è ancora spento non scrive nel registro. */
    private val quiet: Boolean,
    /** Su un thread qualunque. */
    private val onState: (State) -> Unit,
) {
    /** [SERVER_OFF]: nessuno ascolta sulla porta (il server di Android Auto è spento). [BUSY]: ascolta ma tace, perché ha già
     *  un'autoradio (l'auto o il DHU del PC): ne accetta una sola alla volta. */
    enum class State { CONNECTING, SHOWING, NO_CERTIFICATE, SERVER_OFF, BUSY, FAILED, ENDED, ELSEWHERE }

    @Volatile
    private var socket: Socket? = null
    @Volatile
    private var stopped = false
    @Volatile
    private var stoppedAt = 0L
    @Volatile
    private var sender: ((Int, Int, MessageLite) -> Unit)? = null
    // La rete non si usa dal thread principale, da cui arrivano i tocchi e la chiusura
    private val outgoing = Executors.newSingleThreadExecutor()

    fun start() {
        val before = last
        val thread = Thread({
            // Un collegamento alla volta: due insieme (scheda chiusa e riaperta, rotazione) lasciano Android Auto muto fino al
            // riavvio del suo server (registro del 12/12/2026). Si aspetta che il precedente abbia finito di chiudersi
            runCatching {
                before?.join(PREVIOUS_WAIT_MS)
                Thread.sleep(SETTLE_MS)
            }
            if (!stopped) run()
        }, "headunit-session")
        last = thread
        thread.start()
    }

    /** [pointers]: id, x, y nel riquadro visibile ([HeadUnitScreen.visibleWidth] x [HeadUnitScreen.visibleHeight]). */
    fun touch(action: PointerAction, actionIndex: Int, pointers: List<Triple<Int, Int, Int>>) {
        val touch = TouchEvent.newBuilder().setAction(action).setActionIndex(actionIndex)
        pointers.forEach { (id, x, y) -> touch.addPointerData(TouchEvent.Pointer.newBuilder().setPointerId(id).setX(x).setY(y)) }
        val report = InputReport.newBuilder().setTimestamp(System.nanoTime()).setTouchEvent(touch).build()
        if (action == PointerAction.ACTION_DOWN) touches.incrementAndGet()
        post { it(INPUT, InputMsg.INPUT_REPORT, report) }
    }

    /** Un tasto (3 = Home, 4 = Indietro, 84 e 231 = Google) premuto o lasciato; false se Android Auto non ascolta ancora. */
    fun key(code: Int, down: Boolean): Boolean {
        if (sender == null || stopped) return false
        val report = InputReport.newBuilder().setTimestamp(System.nanoTime()).setKeyEvent(
            KeyEvent.newBuilder().addKeys(KeyEvent.Key.newBuilder().setKeycode(code).setDown(down).setMetastate(0))
        ).build()
        post { it(INPUT, InputMsg.INPUT_REPORT, report) }
        return true
    }

    /**
     * Lo stato di guida che si dice ad Android Auto: libero (0) da fermi, con lo stato sconosciuto (telefono) o con la Modalità
     * passeggero; in movimento senza la Modalità passeggero restano bloccati tastiera, configurazione e messaggi lunghi.
     */
    private fun drivingStatus(): Int =
        if (AppSettings.passengerMode.value || com.fcaronte.aabrowser.input.DrivingState.moving.value != true) 0
        else DRIVING_NO_KEYBOARD or DRIVING_NO_CONFIG or DRIVING_LIMIT_MESSAGES

    /** Notte per Android Auto: il tema forzato in CarWeb, altrimenti il sensore dell'auto, altrimenti il tema del telefono. */
    private fun night(): Boolean {
        if (AppSettings.forceTheme.value) return AppSettings.themeMode.value != ThemeMode.LIGHT
        DirectState.carNight?.let { return it }
        val mode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    fun stop() {
        if (stopped) return
        stoppedAt = android.os.SystemClock.elapsedRealtime()
        stopped = true
        post {
            it(0, ControlMsg.BYEBYE_REQUEST, ByeByeRequest.newBuilder().setReason(ByeByeReason.USER_SELECTION).build())
        }
        runCatching {
            outgoing.execute {
                // La chiude il ciclo di lettura dopo la risposta al saluto; questo è il paracadute se non arriva niente
                runCatching { Thread.sleep(BYE_WAIT_MS) }
                runCatching { socket?.close() }
            }
            outgoing.shutdown()
        }
    }

    private fun post(block: ((Int, Int, MessageLite) -> Unit) -> Unit) {
        val send = sender ?: return
        runCatching { outgoing.execute { runCatching { block(send) } } }
    }

    private companion object {
    private var last: Thread? = null
    private const val PREVIOUS_WAIT_MS = 1500L
    // Una vista che dura meno di così (l'auto che ruota) non arriva a collegarsi
    private const val SETTLE_MS = 250L
    private const val TAG = "HeadUnitSession"
    private const val PORT = 5277
    private const val MAX_HANDSHAKE_MESSAGES = 20
    private const val IDLE_SOCKET_TIMEOUT_MS = 4000
    private const val VERSION_TIMEOUT_MS = 10_000
    private const val SERVER_WAIT_MS = 30_000L
    private const val SERVER_KNOCK_MS = 1000L
    private const val BYE_WAIT_MS = 1000L
    private const val STATS_MS = 5000L
    private val touches = java.util.concurrent.atomic.AtomicInteger()

    // Numerazione dei canali come in HeadUnitSimulator
    private const val VIDEO = 1
    private const val INPUT = 2
    private const val SENSORS = 3
    private const val DRIVING_NO_KEYBOARD = 2
    private const val DRIVING_NO_CONFIG = 8
    private const val DRIVING_LIMIT_MESSAGES = 16
    private const val MEDIA_AUDIO = 4
    private const val GUIDANCE_AUDIO = 5
    private const val SYSTEM_AUDIO = 6
    private const val MICROPHONE = 7
    private val AUDIO = setOf(MEDIA_AUDIO, GUIDANCE_AUDIO, SYSTEM_AUDIO)
    private const val MESSAGES_LOGGED = 80

    }

    private class Stats {
        var videoFrames = 0
        var videoBytes = 0L
        var audioChunks = 0
        val channelsOpened = mutableSetOf<Int>()
        var discoveryAnswered = false
    }

    private fun run() {
        val stats = Stats()
        var video: HeadUnitVideo? = null
        var micOut: HeadUnitMic? = null
        val audio = when (AppSettings.headUnitAudio.value) {
            "off" -> null
            "accessibility" -> HeadUnitAudio(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
            else -> HeadUnitAudio(AudioAttributes.USAGE_ALARM)
        }
        var end = State.FAILED
        var linked = false
        var keepPlaying: kotlinx.coroutines.Job? = null
        // Prima di collegarsi: Android Auto, collegandosi, toglie l'audio a chi sta suonando
        val wasPlaying = com.fcaronte.aabrowser.mediaservice.CarMediaService.isBrowserPlaying()
        onState(State.CONNECTING)
        try {
            // Senza certificato lo si scarica qui (build di prova): un passo in meno per chi prova
            if (!HeadUnitCertificate.stored(context)) {
                runCatching { HeadUnitCertificate.download(context) }
                    .onFailure { Log.w(TAG, "automatic certificate download failed: ${it.javaClass.simpleName}") }
            }
            val headUnit = HeadUnitCertificate.identity(context)
            if (headUnit == null) {
                end = State.NO_CERTIFICATE
                return
            }
            if (!quiet) Log.i(TAG, "connecting to 127.0.0.1:$PORT, video ${screen.videoWidth}x${screen.videoHeight} " +
                "margins ${screen.marginWidth}x${screen.marginHeight} dpi ${screen.dpi}")
            // Il server di Android Auto può non essere ancora pronto (appena risvegliato o riacceso da noi): si riprova a bussare finché
            // la porta si apre, fino a SERVER_WAIT_MS, invece di arrendersi al primo «connection refused» (segnalazione di architettorei,
            // 21/12/2026: quattro rifiuti di fila dopo il risveglio di Android Auto)
            var connection = Socket()
            socket = connection
            val waitStart = android.os.SystemClock.elapsedRealtime()
            var knocks = 0
            while (true) {
                try {
                    connection.connect(InetSocketAddress("127.0.0.1", PORT), 2000)
                    break
                } catch (refused: java.io.IOException) {
                    runCatching { connection.close() }
                    if (stopped || android.os.SystemClock.elapsedRealtime() - waitStart >= SERVER_WAIT_MS) throw refused
                    if (++knocks == 1 || knocks % 10 == 0) Log.i(TAG, "the server does not answer yet (${refused.javaClass.simpleName}), waiting for it")
                    Thread.sleep(SERVER_KNOCK_MS)
                    connection = Socket()
                    socket = connection
                }
            }
            if (knocks > 0) Log.i(TAG, "the server answered after ${(android.os.SystemClock.elapsedRealtime() - waitStart) / 1000} s")
            OwnHeadUnit.started()
            linked = true
            if (quiet) Log.i(TAG, "the server is on: connected, video ${screen.videoWidth}x${screen.videoHeight}")
            if (wasPlaying) keepPlaying = com.fcaronte.aabrowser.mediaservice.CarMediaService.keepPlayingThroughHeadUnit()
            val transport = SocketTransport(connection)
            val cryptor = Cryptor(headUnit.certificate, headUnit.privateKey, headUnit.chain, client = true)
            var tlsUp = false
            val writer = FrameWriter(transport.output) { if (tlsUp) cryptor else null }
            val reader = FrameReader(transport.input) { if (tlsUp) cryptor else null }
            val writeLock = Any()
            fun sendPlain(id: Int, body: ByteArray) = synchronized(writeLock) { writer.write(0, false, false, AapMessage.plaintext(id, body)) }
            // Il microfono del telefono, quando Android Auto lo chiede (assistente): pezzi da 20 ms con la loro ora
            val mic = HeadUnitMic(context) { chunk ->
                synchronized(writeLock) { writer.write(MICROPHONE, false, tlsUp, AapMessage.plaintext(MediaMsg.DATA, chunk)) }
            }
            micOut = mic
            fun send(channel: Int, id: Int, body: MessageLite, control: Boolean = false) =
                synchronized(writeLock) { writer.write(channel, control, tlsUp, AapMessage.plaintext(id, body.toByteArray())) }

            sendPlain(ControlMsg.VERSION_REQUEST, byteArrayOf(0, 1, 0, 6))
            // Il server di Android Auto fermo da ore può metterci più di qualche secondo: chiudere prima lo lasciava muto
            connection.soTimeout = VERSION_TIMEOUT_MS
            val versionResponse = reader.read()
            if (versionResponse.id != ControlMsg.VERSION_RESPONSE) {
                Log.w(TAG, "unexpected answer: $versionResponse")
                return
            }

            cryptor.beginHandshake()
            sendPlain(ControlMsg.ENCAPSULATED_SSL, cryptor.handshake(ByteArray(0)))
            var rounds = 0
            while (!cryptor.handshakeDone) {
                if (++rounds > MAX_HANDSHAKE_MESSAGES) {
                    Log.w(TAG, "TLS handshake never ended")
                    return
                }
                val msg = reader.read()
                if (msg.id != ControlMsg.ENCAPSULATED_SSL) {
                    Log.w(TAG, "during the handshake: $msg")
                    return
                }
                val out = cryptor.handshake(msg.bodyBytes())
                if (out.isNotEmpty()) sendPlain(ControlMsg.ENCAPSULATED_SSL, out)
            }
            Log.i(TAG, "TLS handshake done")
            sendPlain(ControlMsg.AUTH_COMPLETE, AuthResponse.newBuilder().setStatus(0).build().toByteArray())
            tlsUp = true

            connection.soTimeout = IDLE_SOCKET_TIMEOUT_MS
            val sessionIds = mutableMapOf<Int, Int>()
            var logged = 0
            var bye = false
            var drivingAsked = false
            var drivingSent = 0
            // Lo stato di guida segue Android Auto (Main in auto) e la Modalità passeggero: se cambia lo si rimanda
            fun refreshDriving() {
                val now = drivingStatus()
                if (!drivingAsked || now == drivingSent) return
                drivingSent = now
                send(SENSORS, SensorMsg.BATCH, SensorBatch.newBuilder()
                    .addDrivingStatusData(DrivingStatusData.newBuilder().setStatus(now)).build())
                Log.i(TAG, "driving status now $now")
            }
            var nightSent: Boolean? = null
            fun refreshNight() {
                val now = night()
                if (nightSent == null || now == nightSent) return
                nightSent = now
                send(SENSORS, SensorMsg.BATCH, SensorBatch.newBuilder()
                    .addNightModeData(NightModeData.newBuilder().setNightMode(now)).build())
                Log.i(TAG, "night mode now $now")
            }
            // Dopo il saluto si legge ancora finché Android Auto risponde: chiudere subito, con il video in arrivo, poteva buttare
            // via il saluto e lasciare il server convinto di avere ancora un'autoradio
            var statsAt = android.os.SystemClock.elapsedRealtime()
            var framesBefore = 0
            var shownBefore = 0
            while (!bye && (!stopped || android.os.SystemClock.elapsedRealtime() - stoppedAt < BYE_WAIT_MS)) {
                // Ogni pochi secondi: con tocchi e nessun fotogramma è Android Auto fermo, con fotogrammi e niente disegnato siamo noi
                val at = android.os.SystemClock.elapsedRealtime()
                if (!stopped && at - statsAt >= STATS_MS) {
                    val shown = video?.rendered ?: 0
                    Log.i(TAG, "last ${(at - statsAt) / 1000} s: frames received ${stats.videoFrames - framesBefore}, " +
                        "drawn ${shown - shownBefore}, touches sent ${touches.getAndSet(0)}")
                    statsAt = at
                    framesBefore = stats.videoFrames
                    shownBefore = shown
                }
                val m = try {
                    reader.read()
                } catch (timeout: SocketTimeoutException) {
                    refreshDriving()
                    refreshNight()
                    continue
                }
                // I primi messaggi, uno per riga (non i dati di video e audio): dice fin dove arriva Android Auto
                if (logged < MESSAGES_LOGGED && !(m.id == MediaMsg.DATA && (m.channel == VIDEO || m.channel in AUDIO))) {
                    logged++
                    Log.i(TAG, "received $m control=${m.control}")
                }
                if (stopped) {
                    // La vista non c'è più: interessa solo la risposta al saluto
                    if (m.channel == 0 && !m.control && m.id == ControlMsg.BYEBYE_RESPONSE) bye = true
                    continue
                }
                when {
                    m.channel == 0 && !m.control -> when (m.id) {
                        ControlMsg.SERVICE_DISCOVERY_REQUEST -> {
                            send(0, ControlMsg.SERVICE_DISCOVERY_RESPONSE, discoveryResponse())
                            stats.discoveryAnswered = true
                        }
                        ControlMsg.NAV_FOCUS_REQUEST -> send(0, ControlMsg.NAV_FOCUS_NOTIFICATION,
                            NavFocusNotification.newBuilder().setFocusType(NavFocusType.NAV_FOCUS_PROJECTED).build())
                        ControlMsg.AUDIO_FOCUS_REQUEST -> {
                            val req = AudioFocusRequest.parseFrom(m.bodyBytes())
                            Log.i(TAG, "audio focus asked: ${req.audioFocusType.name}")
                            // Ora è Android Auto a voler suonare: la musica di CarWeb non va più ripresa
                            if (req.audioFocusType != AudioFocusRequestType.AUDIO_FOCUS_RELEASE) keepPlaying?.cancel()
                            val state = when (req.audioFocusType) {
                                AudioFocusRequestType.AUDIO_FOCUS_RELEASE -> AudioFocusStateType.AUDIO_FOCUS_STATE_LOSS
                                AudioFocusRequestType.AUDIO_FOCUS_GAIN_TRANSIENT,
                                AudioFocusRequestType.AUDIO_FOCUS_GAIN_TRANSIENT_MAY_DUCK ->
                                    AudioFocusStateType.AUDIO_FOCUS_STATE_GAIN_TRANSIENT
                                else -> AudioFocusStateType.AUDIO_FOCUS_STATE_GAIN
                            }
                            send(0, ControlMsg.AUDIO_FOCUS_NOTIFICATION,
                                AudioFocusNotification.newBuilder().setFocusState(state).setUnsolicited(false).build())
                        }
                        ControlMsg.PING_REQUEST -> {
                            val req = PingRequest.parseFrom(m.bodyBytes())
                            send(0, ControlMsg.PING_RESPONSE, PingResponse.newBuilder().setTimestamp(req.timestamp).build())
                        }
                        ControlMsg.BYEBYE_REQUEST -> {
                            Log.i(TAG, "Android Auto says bye: ${ByeByeRequest.parseFrom(m.bodyBytes()).reason.name}")
                            send(0, ControlMsg.BYEBYE_RESPONSE, ByeByeResponse.getDefaultInstance())
                            bye = true
                            end = State.ENDED
                        }
                    }
                    m.control && m.id == ControlMsg.CHANNEL_OPEN_REQUEST -> {
                        stats.channelsOpened.add(m.channel)
                        send(m.channel, ControlMsg.CHANNEL_OPEN_RESPONSE,
                            ChannelOpenResponse.newBuilder().setStatus(MessageStatus.STATUS_SUCCESS).build(), control = true)
                        // Da qui si possono mandare i tocchi
                        if (m.channel == INPUT) sender = { channel, id, body -> send(channel, id, body) }
                    }
                    m.channel == VIDEO || m.channel in AUDIO -> when (m.id) {
                        MediaMsg.SETUP -> {
                            send(m.channel, MediaMsg.CONFIG,
                                Config.newBuilder().setStatus(Config.Status.STATUS_READY).setMaxUnacked(4).addConfigurationIndices(0).build())
                            // Come un'autoradio vera: lo schermo è del telefono, può cominciare a mandare il video
                            if (m.channel == VIDEO) send(VIDEO, MediaMsg.VIDEO_FOCUS_NOTIFICATION, VideoFocusNotification.newBuilder()
                                .setFocus(VideoFocusMode.VIDEO_FOCUS_PROJECTED).setUnsolicited(true).build())
                        }
                        MediaMsg.START -> {
                            sessionIds[m.channel] = Start.parseFrom(m.bodyBytes()).sessionId
                            if (m.channel in AUDIO) Log.i(TAG, "audio starts on channel ${m.channel}")
                        }
                        MediaMsg.VIDEO_FOCUS_REQUEST -> {
                            val req = VideoFocusRequestNotification.parseFrom(m.bodyBytes())
                            send(VIDEO, MediaMsg.VIDEO_FOCUS_NOTIFICATION, VideoFocusNotification.newBuilder()
                                .setFocus(if (req.mode == VideoFocusMode.VIDEO_FOCUS_NATIVE) VideoFocusMode.VIDEO_FOCUS_NATIVE else VideoFocusMode.VIDEO_FOCUS_PROJECTED)
                                .setUnsolicited(false).build())
                            // "Esci" da Android Auto: chiede indietro il suo schermo
                            if (req.mode == VideoFocusMode.VIDEO_FOCUS_NATIVE) {
                                bye = true
                                end = State.ENDED
                            }
                        }
                        MediaMsg.CODEC_CONFIG -> if (m.channel == VIDEO) {
                            video?.release()
                            video = HeadUnitVideo(surface, screen.videoWidth, screen.videoHeight)
                                .also { it.feed(m.body, m.bodyOffset, m.bodyLength, config = true) }
                        }
                        MediaMsg.DATA -> {
                            // I primi 8 byte sono l'ora del pacchetto
                            if (m.channel == VIDEO) {
                                video?.feed(m.body, m.bodyOffset + 8, m.bodyLength - 8, config = false)
                                stats.videoBytes += (m.bodyLength - 8)
                                if (stats.videoFrames++ == 0) {
                                    Log.i(TAG, "first video frame: ${m.bodyLength - 8} bytes")
                                    onState(State.SHOWING)
                                }
                            } else {
                                stats.audioChunks++
                                val media = m.channel == MEDIA_AUDIO
                                val rate = if (media) 48000 else 16000
                                val channels = if (media) 2 else 1
                                // Con la modalità diretta collegata va all'auto (musica sul canale 0, voce e suoni sul navigatore)
                                val toCar = DirectAudio.active
                                    ?.relay(if (media) 0 else 1, rate, channels, m.body, m.bodyOffset + 8, m.bodyLength - 8) == true
                                if (!toCar) audio?.play(
                                    m.channel, rate, channels,
                                    guidance = m.channel == GUIDANCE_AUDIO, m.body, m.bodyOffset + 8, m.bodyLength - 8,
                                )
                            }
                            send(m.channel, MediaMsg.ACK, Ack.newBuilder().setSessionId(sessionIds[m.channel] ?: 0).setAck(1).build())
                        }
                    }
                    m.channel == MICROPHONE -> when (m.id) {
                        MediaMsg.SETUP -> send(MICROPHONE, MediaMsg.CONFIG,
                            Config.newBuilder().setStatus(Config.Status.STATUS_READY).setMaxUnacked(1).build())
                        MediaMsg.MICROPHONE_REQUEST -> {
                            val open = MicrophoneRequest.parseFrom(m.bodyBytes()).open
                            send(MICROPHONE, MediaMsg.MICROPHONE_RESPONSE,
                                MicrophoneResponse.newBuilder().setStatus(0).setSessionId(1).build())
                            if (open) mic.start() else mic.stop()
                        }
                    }
                    m.channel == INPUT -> if (m.id == InputMsg.KEY_BINDING_REQUEST) {
                        send(INPUT, InputMsg.KEY_BINDING_RESPONSE, KeyBindingResponse.newBuilder().setStatus(0).build())
                    }
                    m.channel == SENSORS -> if (m.id == SensorMsg.REQUEST) {
                        val req = SensorRequest.parseFrom(m.bodyBytes())
                        send(SENSORS, SensorMsg.RESPONSE,
                            aap_protobuf.service.sensorsource.message.SensorResponseOuterClass.SensorResponse.newBuilder()
                                .setStatus(MessageStatus.STATUS_SUCCESS).build())
                        val batch = SensorBatch.newBuilder()
                        when (req.type) {
                            SensorType.SENSOR_NIGHT_MODE -> {
                                val now = night()
                                nightSent = now
                                Log.i(TAG, "night mode asked: $now (car ${DirectState.carNight})")
                                batch.addNightModeData(NightModeData.newBuilder().setNightMode(now))
                            }
                            SensorType.SENSOR_DRIVING_STATUS_DATA -> {
                                drivingAsked = true
                                drivingSent = drivingStatus()
                                batch.addDrivingStatusData(DrivingStatusData.newBuilder().setStatus(drivingSent))
                            }
                            else -> Unit
                        }
                        send(SENSORS, SensorMsg.BATCH, batch.build())
                    }
                }
            }
        } catch (error: Exception) {
            // Chiusa da noi: il socket che si chiude non è un guasto
            val stillOff = quiet && !linked && error is java.net.ConnectException
            if (!stopped && !stillOff) Log.w(TAG, "failed: ${error.javaClass.simpleName} ${error.message}")
            // Nel ciclo i silenzi si aspettano: un timeout qui è prima del video, cioè Android Auto non ci ha risposto
            end = when (error) {
                is java.net.ConnectException -> State.SERVER_OFF
                is SocketTimeoutException -> State.BUSY
                else -> State.FAILED
            }
        } finally {
            if (linked) OwnHeadUnit.ended()
            sender = null
            video?.release()
            audio?.release()
            DirectAudio.active?.stopRelays()
            micOut?.stop()
            runCatching { socket?.close() }
            if (linked || !quiet) Log.i(TAG, "ended: ${summary(stats)}")
            if (!stopped) onState(end)
        }
    }

    private fun summary(stats: Stats) =
        "channels ${stats.channelsOpened.sorted()}, discovery ${if (stats.discoveryAnswered) "answered" else "never asked"}, " +
            "video frames ${stats.videoFrames} (${stats.videoBytes} bytes), audio packets ${stats.audioChunks}"

    private fun audioOutput(id: Int, type: AudioStreamType, rate: Int, channels: Int) = Service.newBuilder().setId(id)
        .setMediaSinkService(MediaSinkService.newBuilder().setAvailableType(MediaCodecType.MEDIA_CODEC_AUDIO_PCM).setAudioType(type)
            .addAudioConfigs(AudioConfiguration.newBuilder().setSamplingRate(rate).setNumberOfBits(16).setNumberOfChannels(channels)))

    private fun discoveryResponse(): ServiceDiscoveryResponse {
        val resolution = when (screen.videoWidth to screen.videoHeight) {
            800 to 480 -> VideoCodecResolutionType.VIDEO_800x480
            1920 to 1080 -> VideoCodecResolutionType.VIDEO_1920x1080
            720 to 1280 -> VideoCodecResolutionType.VIDEO_720x1280
            1080 to 1920 -> VideoCodecResolutionType.VIDEO_1080x1920
            else -> VideoCodecResolutionType.VIDEO_1280x720
        }
        return ServiceDiscoveryResponse.newBuilder()
            // Come il Desktop Head Unit di Google: Android Auto lo tratta da strumento di sviluppo e mostra anche le app di
            // origini sconosciute (con «CarWeb» come nome non le mostrava)
            .setHeadunitInfo(HeadUnitInfo.newBuilder().setMake("Google").setModel("Desktop Head Unit").setYear("2018")
                .setHeadUnitMake("Google").setHeadUnitModel("Desktop Head Unit").setHeadUnitSoftwareVersion("2.0"))
            .setDisplayName("Desktop Head Unit")
            .setConnectionConfiguration(ConnectionConfiguration.newBuilder().setPingConfiguration(
                PingConfiguration.newBuilder().setIntervalMs(1000).setTimeoutMs(3000).setTrackedPingCount(5)))
            .addChannels(Service.newBuilder().setId(VIDEO).setMediaSinkService(MediaSinkService.newBuilder()
                .setAvailableType(MediaCodecType.MEDIA_CODEC_VIDEO_H264_BP)
                .addVideoConfigs(VideoConfiguration.newBuilder().setCodecResolution(resolution)
                    .setFrameRate(VideoFrameRateType.VIDEO_FPS_30).setDensity(screen.dpi)
                    .setWidthMargin(screen.marginWidth).setHeightMargin(screen.marginHeight))))
            .addChannels(audioOutput(MEDIA_AUDIO, AudioStreamType.AUDIO_STREAM_MEDIA, 48000, 2))
            .addChannels(audioOutput(GUIDANCE_AUDIO, AudioStreamType.AUDIO_STREAM_GUIDANCE, 16000, 1))
            .addChannels(audioOutput(SYSTEM_AUDIO, AudioStreamType.AUDIO_STREAM_SYSTEM_AUDIO, 16000, 1))
            .addChannels(Service.newBuilder().setId(MICROPHONE).setMediaSourceService(MediaSourceService.newBuilder()
                .setAvailableType(MediaCodecType.MEDIA_CODEC_AUDIO_PCM)
                .setAudioConfig(AudioConfiguration.newBuilder().setSamplingRate(16000).setNumberOfBits(16).setNumberOfChannels(1))))
            .addChannels(Service.newBuilder().setId(INPUT).setInputSourceService(InputSourceService.newBuilder()
                .addAllKeycodesSupported(listOf(3, 4, 5, 6, 19, 20, 21, 22, 23, 84, 85, 87, 88, 231))
                .addTouchscreen(InputSourceService.TouchScreen.newBuilder().setWidth(screen.visibleWidth).setHeight(screen.visibleHeight))))
            .addChannels(Service.newBuilder().setId(SENSORS).setSensorSourceService(SensorSourceService.newBuilder()
                .addSensors(Sensor.newBuilder().setSensorType(SensorType.SENSOR_DRIVING_STATUS_DATA))
                .addSensors(Sensor.newBuilder().setSensorType(SensorType.SENSOR_NIGHT_MODE))))
            .build()
    }
}
