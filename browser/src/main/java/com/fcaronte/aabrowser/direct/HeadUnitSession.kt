// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import aap_protobuf.service.ServiceOuterClass.Service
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
import android.util.Log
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
import net.prototux.aare.aap.cert.SelfSignedCertificate
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * Punto 7, primo passo oltre [HeadUnitProbe]: una sessione vera e propria con Android Auto reale
 * (non solo la stretta di mano), per provare se il video comincia davvero ad arrivare una volta che
 * CarWeb dichiara i servizi di un'autoradio (video, input, sensori). Ancora NIENTE decodifica né
 * tocchi: i fotogrammi ricevuti si contano solo, come primo traguardo concreto prima di scrivere un
 * decoder MediaCodec. Modellata su [net.prototux.aare.aap.sim.HeadUnitSimulator] (letto per intero),
 * con lo stesso schema di [HeadUnitProbe] per la connessione e la stretta di mano.
 *
 * Dichiara solo video, input e sensori (niente audio, microfono, navigazione, radio, Bluetooth): il
 * minimo per capire se Android Auto comincia a mandare fotogrammi video. Se Android Auto si aspetta
 * anche un canale audio per proiettare sul serio, si vedrà dal suo comportamento reale, non da qui.
 */
object HeadUnitSession {
    private const val TAG = "HeadUnitSession"
    private const val PORT = 5277
    private const val MAX_HANDSHAKE_MESSAGES = 20
    private const val IDLE_SOCKET_TIMEOUT_MS = 4000

    // Numerazione dei canali come in HeadUnitSimulator
    private const val VIDEO = 1
    private const val INPUT = 2
    private const val SENSORS = 3

    class Stats {
        var videoFrames = 0
        var videoBytes = 0L
        var codecConfigs = 0
        var channelsOpened = mutableSetOf<Int>()
        var pingsAnswered = 0
        var sensorRequests = 0
        var discoveryAnswered = false
        var byeByeReason: String? = null
    }

    /**
     * Gira per [durationMs] (o finché Android Auto manda BYEBYE_REQUEST o la connessione cade), poi
     * restituisce una frase leggibile con quello che è successo (mostrata in Impostazioni e scritta
     * nel registro, tag [TAG]: `adb logcat -s HeadUnitSession`).
     */
    fun run(context: Context, durationMs: Long = 30_000): String {
        var socket: Socket? = null
        val stats = Stats()
        // 04/12/2026 (log dell'utente): il «Server di sviluppo» di CarWeb (direct_dev_server) ascolta
        // anche lui su 127.0.0.1:5277 per il suo modo «self», e se è già collegato quando si avvia
        // questa prova la riceve lui, non Android Auto vero (visto nel log: tag AapProtocol/DirectSession
        // della NOSTRA modalità diretta, non di Android Auto, con 274 fotogrammi veri ma della nostra
        // stessa app che si parla da sola)
        val warning = if (com.fcaronte.aabrowser.settings.AppSettings.directDevServer.value)
            "ATTENZIONE: il «Server di sviluppo» di CarWeb (sopra, Modalità diretta) è acceso e potrebbe aver risposto lui al posto di Android Auto vero, sulla stessa porta: spegnilo e riprova per essere sicuro che questa sia una sessione con Android Auto vero, non con CarWeb stesso. "
        else ""
        return try {
            Log.i(TAG, "connecting to 127.0.0.1:$PORT")
            socket = Socket()
            socket.connect(InetSocketAddress("127.0.0.1", PORT), 2000)
            val transport = SocketTransport(socket)
            val headUnit = HeadUnitCertificate.identity(context)
                ?: return "manca il certificato head unit: scaricalo prima (sopra, «Server head unit di Android Auto»)"
            val cryptor = Cryptor(headUnit.certificate, headUnit.privateKey, headUnit.chain, client = true)
            var tlsUp = false
            val writer = FrameWriter(transport.output) { if (tlsUp) cryptor else null }
            val reader = FrameReader(transport.input) { if (tlsUp) cryptor else null }
            val writeLock = Any()
            fun sendPlain(id: Int, body: ByteArray) = synchronized(writeLock) { writer.write(0, false, false, AapMessage.plaintext(id, body)) }
            fun send(channel: Int, id: Int, body: MessageLite, control: Boolean = false) =
                synchronized(writeLock) { writer.write(channel, control, tlsUp, AapMessage.plaintext(id, body.toByteArray())) }

            Log.i(TAG, "sending VERSION_REQUEST")
            sendPlain(ControlMsg.VERSION_REQUEST, byteArrayOf(0, 1, 0, 6))
            socket.soTimeout = 3000
            val versionResponse = reader.read()
            if (versionResponse.id != ControlMsg.VERSION_RESPONSE) return "risposta inattesa: $versionResponse"

            cryptor.beginHandshake()
            sendPlain(ControlMsg.ENCAPSULATED_SSL, cryptor.handshake(ByteArray(0)))
            var rounds = 0
            while (!cryptor.handshakeDone) {
                rounds++
                if (rounds > MAX_HANDSHAKE_MESSAGES) return "stretta di mano TLS non conclusa"
                val msg = reader.read()
                if (msg.id != ControlMsg.ENCAPSULATED_SSL) return "durante la stretta di mano è arrivato $msg"
                val out = cryptor.handshake(msg.bodyBytes())
                if (out.isNotEmpty()) sendPlain(ControlMsg.ENCAPSULATED_SSL, out)
            }
            Log.i(TAG, "TLS handshake done")
            sendPlain(ControlMsg.AUTH_COMPLETE, AuthResponse.newBuilder().setStatus(0).build().toByteArray())
            tlsUp = true

            val deadline = System.currentTimeMillis() + durationMs
            socket.soTimeout = IDLE_SOCKET_TIMEOUT_MS
            var sessionIdVideo = 0
            var stop: String? = null
            while (stop == null && System.currentTimeMillis() < deadline) {
                val m = try {
                    reader.read()
                } catch (timeout: SocketTimeoutException) {
                    continue
                }
                when {
                    m.channel == 0 && !m.control -> when (m.id) {
                        ControlMsg.SERVICE_DISCOVERY_REQUEST -> {
                            send(0, ControlMsg.SERVICE_DISCOVERY_RESPONSE, discoveryResponse())
                            stats.discoveryAnswered = true
                            Log.i(TAG, "SERVICE_DISCOVERY_RESPONSE sent (video+input+sensors)")
                        }
                        ControlMsg.PING_REQUEST -> {
                            val req = PingRequest.parseFrom(m.bodyBytes())
                            send(0, ControlMsg.PING_RESPONSE, PingResponse.newBuilder().setTimestamp(req.timestamp).build())
                            stats.pingsAnswered++
                        }
                        ControlMsg.BYEBYE_REQUEST -> {
                            stats.byeByeReason = ByeByeRequest.parseFrom(m.bodyBytes()).reason.name
                            send(0, ControlMsg.BYEBYE_RESPONSE, ByeByeResponse.getDefaultInstance())
                            stop = "Android Auto ha chiuso la sessione (BYEBYE: ${stats.byeByeReason})"
                        }
                    }
                    m.control && m.id == ControlMsg.CHANNEL_OPEN_REQUEST -> {
                        stats.channelsOpened.add(m.channel)
                        send(m.channel, ControlMsg.CHANNEL_OPEN_RESPONSE,
                            ChannelOpenResponse.newBuilder().setStatus(MessageStatus.STATUS_SUCCESS).build(), control = true)
                        Log.i(TAG, "channel ${m.channel} opened")
                    }
                    m.channel == VIDEO -> when (m.id) {
                        MediaMsg.SETUP -> send(VIDEO, MediaMsg.CONFIG,
                            Config.newBuilder().setStatus(Config.Status.STATUS_READY).setMaxUnacked(4).addConfigurationIndices(0).build())
                        MediaMsg.START -> sessionIdVideo = Start.parseFrom(m.bodyBytes()).sessionId
                        MediaMsg.VIDEO_FOCUS_REQUEST -> {
                            val req = VideoFocusRequestNotification.parseFrom(m.bodyBytes())
                            send(VIDEO, MediaMsg.VIDEO_FOCUS_NOTIFICATION, VideoFocusNotification.newBuilder()
                                .setFocus(if (req.mode == VideoFocusMode.VIDEO_FOCUS_NATIVE) VideoFocusMode.VIDEO_FOCUS_NATIVE else VideoFocusMode.VIDEO_FOCUS_PROJECTED)
                                .setUnsolicited(false).build())
                            Log.i(TAG, "video focus granted: ${req.mode}")
                        }
                        MediaMsg.CODEC_CONFIG -> {
                            stats.codecConfigs++
                            Log.i(TAG, "codec config received: ${m.bodyLength} bytes")
                        }
                        MediaMsg.DATA -> {
                            stats.videoFrames++
                            stats.videoBytes += (m.bodyLength - 8)
                            if (stats.videoFrames == 1) Log.i(TAG, "first video frame: ${m.bodyLength - 8} bytes")
                            send(VIDEO, MediaMsg.ACK, Ack.newBuilder().setSessionId(sessionIdVideo).setAck(1).build())
                        }
                    }
                    m.channel == INPUT -> when (m.id) {
                        InputMsg.KEY_BINDING_REQUEST -> send(INPUT, InputMsg.KEY_BINDING_RESPONSE,
                            KeyBindingResponse.newBuilder().setStatus(0).build())
                    }
                    m.channel == SENSORS -> if (m.id == SensorMsg.REQUEST) {
                        val req = SensorRequest.parseFrom(m.bodyBytes())
                        stats.sensorRequests++
                        send(SENSORS, SensorMsg.RESPONSE,
                            aap_protobuf.service.sensorsource.message.SensorResponseOuterClass.SensorResponse.newBuilder()
                                .setStatus(MessageStatus.STATUS_SUCCESS).build())
                        val batch = SensorBatch.newBuilder()
                        when (req.type) {
                            SensorType.SENSOR_NIGHT_MODE -> batch.addNightModeData(NightModeData.newBuilder().setNightMode(false))
                            SensorType.SENSOR_DRIVING_STATUS_DATA -> batch.addDrivingStatusData(DrivingStatusData.newBuilder().setStatus(0))
                            else -> Unit
                        }
                        send(SENSORS, SensorMsg.BATCH, batch.build())
                    }
                }
            }
            warning + (stop ?: "finita dopo ${durationMs / 1000} s: ${summary(stats)}")
        } catch (error: Exception) {
            Log.w(TAG, "failed: ${error.javaClass.simpleName} ${error.message}", error)
            warning + "interrotta (${error.javaClass.simpleName} ${error.message ?: ""}): ${summary(stats)}"
        }.also { Log.i(TAG, "result: $it"); runCatching { socket?.close() } }
    }

    private fun summary(stats: Stats) =
        "canali aperti ${stats.channelsOpened.sorted()}, discovery ${if (stats.discoveryAnswered) "risposta" else "mai arrivata"}, " +
            "config video ${stats.codecConfigs}, fotogrammi video ${stats.videoFrames} (${stats.videoBytes} byte), " +
            "richieste sensori ${stats.sensorRequests}, ping ${stats.pingsAnswered}"

    private fun discoveryResponse(): ServiceDiscoveryResponse {
        return ServiceDiscoveryResponse.newBuilder()
            .setHeadunitInfo(HeadUnitInfo.newBuilder().setMake("CarWeb").setModel("Head unit (prova)").setYear("2026")
                .setHeadUnitMake("CarWeb").setHeadUnitModel("head-unit-session").setHeadUnitSoftwareVersion("1"))
            .setDisplayName("CarWeb")
            .setConnectionConfiguration(ConnectionConfiguration.newBuilder().setPingConfiguration(
                PingConfiguration.newBuilder().setIntervalMs(1000).setTimeoutMs(3000).setTrackedPingCount(5)))
            .addChannels(Service.newBuilder().setId(VIDEO).setMediaSinkService(MediaSinkService.newBuilder()
                .setAvailableType(MediaCodecType.MEDIA_CODEC_VIDEO_H264_BP)
                .addVideoConfigs(VideoConfiguration.newBuilder().setCodecResolution(VideoCodecResolutionType.VIDEO_1280x720)
                    .setFrameRate(VideoFrameRateType.VIDEO_FPS_30).setDensity(160))))
            .addChannels(Service.newBuilder().setId(INPUT).setInputSourceService(InputSourceService.newBuilder()
                .addAllKeycodesSupported(listOf(3, 4, 5, 6, 19, 20, 21, 22, 23, 84, 85, 87, 88, 231))
                .addTouchscreen(InputSourceService.TouchScreen.newBuilder().setWidth(1280).setHeight(720))))
            .addChannels(Service.newBuilder().setId(SENSORS).setSensorSourceService(SensorSourceService.newBuilder()
                .addSensors(Sensor.newBuilder().setSensorType(SensorType.SENSOR_DRIVING_STATUS_DATA))
                .addSensors(Sensor.newBuilder().setSensorType(SensorType.SENSOR_NIGHT_MODE))))
            .build()
    }
}
