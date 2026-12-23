// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import aap_protobuf.service.ServiceOuterClass.Service
import aap_protobuf.service.media.shared.message.MediaCodecTypeOuterClass.MediaCodecType
import aap_protobuf.service.media.sink.message.VideoConfigurationOuterClass.VideoConfiguration
import android.content.Context
import android.os.Handler
import com.fcaronte.aabrowser.cockpit.CockpitSource
import com.fcaronte.aabrowser.cockpit.CockpitWebHost
import com.fcaronte.aabrowser.utils.DiagnosticLog as Log
import net.prototux.aare.aap.channels.VideoChannel

/**
 * Il canale video del cluster (quadro strumenti) di un'autoradio in modalità diretta, se la sua risposta alla scoperta dei
 * servizi ne dichiara uno (`DISPLAY_TYPE_CLUSTER`: il DHU lo fa, 800x480; sulle autoradio vere è ancora da vedere).
 * Prototipo "invia al cockpit" (06/12/2026): un codificatore suo ([DirectVideo]) che legge la superficie su cui la
 * WebView di [CockpitWebHost] disegna (logo a riposo, o la pagina di [CockpitSource]). Niente tocchi (il cluster non li ha) e
 * niente a che fare con lo schermo principale ([DirectSession.startProjection]). Solo thread principale, salvo i callback
 * del protocollo che passano da [Handler].
 */
internal class DirectCluster private constructor(
    private val context: Context,
    private val main: Handler,
    /** Solo `DISPLAY_TYPE_CLUSTER` riceve il cockpit: un servizio ausiliario si apre ma resta muto. */
    private val showsCockpit: Boolean,
) {
    private var channel: VideoChannel? = null
    private var encoder: DirectVideo? = null
    private var host: CockpitWebHost? = null
    /** La configurazione scelta dall'autoradio: tenuta per partire più tardi, quando una sorgente compare. */
    private var pending: VideoConfiguration? = null
    private var counted = false
    private val onSourceChanged: () -> Unit = {
        main.post {
            val config = pending
            when {
                // Finito il video il quadro torna a ora, data e meteo (non si spegne più: utente, 23/12/2026)
                host != null -> host?.showCurrent()
                config != null -> start(config)
            }
        }
    }

    private val listener = object : VideoChannel.Listener {
        override fun chooseConfiguration(configs: List<VideoConfiguration>, preferred: List<Int>): Int {
            configs.forEachIndexed { i, c -> Log.i(TAG, "cluster video config $i: ${c.codecResolution} ${c.frameRate} density=${c.density}") }
            // Solo H.264: è il codec con cui il canale è stato aperto
            return preferred.firstOrNull() ?: 0
        }

        override fun onVideoStart(index: Int, config: VideoConfiguration) {
            main.post {
                pending = config
                CockpitSource.addListener(onSourceChanged)
                if (showsCockpit && !counted) {
                    counted = true
                    CockpitSource.screenAdded()
                }
                // Subito, anche senza un video mandato: il quadro mostra ora, data e meteo (o il salvaschermo scelto) finché non
                // arriva altro (utente, 23/12/2026: «è lì a fare niente»); un video mandato dall'utente prende il suo posto
                start(config)
            }
        }

        override fun onVideoFocus(projected: Boolean) {
            Log.i(TAG, "cluster video focus: ${if (projected) "projected" else "native"}")
            if (projected) encoder?.requestKeyFrame()
        }

        override fun onKeyFrameNeeded() {
            encoder?.requestKeyFrame()
        }
    }

    private fun start(config: VideoConfiguration) {
        val out = channel ?: return
        if (!showsCockpit) {
            Log.i(TAG, "video service that is not the cluster: left silent")
            return
        }
        val (w, h) = DirectSession.sizeOf(config.codecResolution)
        val dpi = (config.density.takeIf { it > 0 } ?: 160)
        val fps = if (config.frameRate.name.contains("60")) 60 else 30
        release(keepChannel = true)
        val newEncoder = DirectVideo(
            w, h, fps, (w.toLong() * h * 30 * 0.12).toInt().coerceIn(1_000_000, 6_000_000), maxFps = 30, hevc = false,
            onConfig = { data -> out.sendCodecConfig(data, 0, data.size) },
            onFrame = { data, pts, key ->
                val buffer = ByteArray(HEADROOM + data.size)
                System.arraycopy(data, 0, buffer, HEADROOM, data.size)
                out.sendFrame(buffer, HEADROOM, data.size, pts, key) {}
            },
        )
        encoder = newEncoder
        try {
            newEncoder.start()
            val surface = newEncoder.inputSurface ?: return
            host = CockpitWebHost(context, privateWindow = true, navigationGuard = false, showNavigation = true).also { it.attach(surface, w, h, dpi) }
            Log.i(TAG, "cluster started ${w}x$h dpi=$dpi $fps fps")
        } catch (error: Exception) {
            Log.w(TAG, "cluster failed: ${error.javaClass.simpleName} ${error.message}")
            release(keepChannel = true)
        }
    }

    fun release(keepChannel: Boolean = false) {
        if (!keepChannel) CockpitSource.removeListener(onSourceChanged)
        host?.release()
        host = null
        encoder?.stop()
        encoder = null
        if (!keepChannel) {
            channel = null
            if (counted) {
                counted = false
                CockpitSource.screenRemoved()
            }
        }
    }

    companion object {
        private const val TAG = "DirectCluster"
        private const val HEADROOM = 10

        /** Il canale per il servizio video [service] che non è lo schermo principale; [onCreated] riceve chi lo gestisce. */
        fun channelFor(service: Service, context: Context, main: Handler, onCreated: (DirectCluster) -> Unit): VideoChannel {
            val isCluster = service.mediaSinkService.hasDisplayType() &&
                service.mediaSinkService.displayType == aap_protobuf.service.media.sink.message.DisplayTypeOuterClass.DisplayType.DISPLAY_TYPE_CLUSTER
            val cluster = DirectCluster(context, main, isCluster)
            val channel = VideoChannel(service, cluster.listener, MediaCodecType.MEDIA_CODEC_VIDEO_H264_BP)
            cluster.channel = channel
            onCreated(cluster)
            return channel
        }
    }
}
