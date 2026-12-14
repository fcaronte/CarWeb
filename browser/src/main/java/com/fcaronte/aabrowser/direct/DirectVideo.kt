package com.fcaronte.aabrowser.direct

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Surface
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Codificatore H.264 (Baseline) che prende l'immagine di un display virtuale da una superficie e consegna i fotogrammi in
 * formato Annex-B: la configurazione (SPS/PPS) a parte, poi un fotogramma per volta. Gira su un thread suo.
 *
 * Con lo schermo fermo il codificatore ripete l'ultimo fotogramma (KEY_REPEAT_PREVIOUS_FRAME_AFTER): alcune autoradio
 * tolgono l'immagine se per troppo tempo non arriva niente.
 *
 * Per le autoradio il flusso H.264 (configurazione a parte, fotogrammi con 10 byte liberi davanti) segue quello che fa AARE.
 */
internal class DirectVideo(
    private val width: Int,
    private val height: Int,
    private val frameRate: Int,
    private val bitRate: Int,
    /** Tetto ai fotogrammi che vanno al codificatore (0 = nessuno): il display virtuale ne produce a 60 Hz comunque. */
    private val maxFps: Int = 0,
    /** H.265 (HEVC) al posto di H.264. */
    private val hevc: Boolean = false,
    private val onConfig: (ByteArray) -> Unit,
    private val onFrame: (data: ByteArray, ptsUs: Long, key: Boolean) -> Unit,
) {
    private var codec: MediaCodec? = null
    private var thread: Thread? = null
    private val running = AtomicBoolean(false)

    /** Fotogrammi e byte usciti dal codificatore dall'avvio, per le statistiche ([DirectStats]). */
    val framesOut = java.util.concurrent.atomic.AtomicLong()
    val bytesOut = java.util.concurrent.atomic.AtomicLong()

    /** Superficie su cui disegna il display virtuale; vale dopo [start]. */
    var inputSurface: Surface? = null
        private set

    fun start() {
        val format = MediaFormat.createVideoFormat(if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            if (maxFps > 0) setFloat("max-fps-to-encoder", maxFps.toFloat())
            setInteger(MediaFormat.KEY_PROFILE, if (hevc) MediaCodecInfo.CodecProfileLevel.HEVCProfileMain else MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            // Alcuni codificatori ignorano queste due: le autoradio vogliono SPS/PPS prima di ogni fotogramma chiave
            setInteger("prepend-sps-pps-to-idr-frames", 1)
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
        }
        val created = MediaCodec.createEncoderByType(if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC)
        created.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        inputSurface = created.createInputSurface()
        created.start()
        codec = created
        running.set(true)
        thread = Thread({ drain(created) }, "carweb-direct-video").also { it.start() }
        Log.i(TAG, "encoder ${if (hevc) "H.265" else "H.264"} ${width}x$height@$frameRate $bitRate bit/s")
    }

    /** L'autoradio ha perso fotogrammi o il progetto torna visibile: il prossimo fotogramma deve essere chiave. */
    fun requestKeyFrame() {
        val current = codec ?: return
        try {
            current.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        } catch (error: Exception) {
            Log.w(TAG, "sync frame request failed: ${error.javaClass.simpleName}")
        }
    }

    fun stop() {
        running.set(false)
        thread?.interrupt()
        thread = null
        val current = codec ?: return
        codec = null
        try {
            current.stop()
        } catch (_: Exception) {
        }
        try {
            current.release()
        } catch (_: Exception) {
        }
        inputSurface?.release()
        inputSurface = null
    }

    private fun drain(codec: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (running.get()) {
            val index = try {
                codec.dequeueOutputBuffer(info, 100_000L)
            } catch (error: Exception) {
                if (running.get()) Log.w(TAG, "encoder stopped: ${error.javaClass.simpleName}")
                return
            }
            if (index < 0) continue
            try {
                val buffer = codec.getOutputBuffer(index)
                if (buffer != null && info.size > 0) {
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val data = ByteArray(info.size)
                    buffer.get(data)
                    when {
                        info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0 -> onConfig(data)
                        else -> {
                            framesOut.incrementAndGet(); bytesOut.addAndGet(info.size.toLong())
                            onFrame(data, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                        }
                    }
                }
            } finally {
                try {
                    codec.releaseOutputBuffer(index, false)
                } catch (_: Exception) {
                }
            }
        }
    }

    companion object {
        private const val TAG = "DirectVideo"

        /** Codificatori video del telefono, per il registro e per scegliere H.265: «H.264 (hardware), H.265 (software)». */
        fun encoders(): String = try {
            val list = android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder }
            listOf("H.264" to MediaFormat.MIMETYPE_VIDEO_AVC, "H.265" to MediaFormat.MIMETYPE_VIDEO_HEVC).mapNotNull { (name, mime) ->
                val found = list.filter { info -> info.supportedTypes.any { it.equals(mime, true) } }
                if (found.isEmpty()) null else "$name (${if (found.any {
                    // Sotto Android 10 il sistema non lo dice: i codec software di Android si riconoscono dal nome
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) it.isHardwareAccelerated else !it.name.startsWith("OMX.google.")
                }) "hardware" else "software"})"
            }.joinToString().ifEmpty { "none" }
        } catch (_: Exception) {
            "unknown"
        }
    }
}
