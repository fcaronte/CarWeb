package com.fcaronte.aabrowser.direct

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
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
    private val onConfig: (ByteArray) -> Unit,
    private val onFrame: (data: ByteArray, ptsUs: Long, key: Boolean) -> Unit,
) {
    private var codec: MediaCodec? = null
    private var thread: Thread? = null
    private val running = AtomicBoolean(false)

    /** Superficie su cui disegna il display virtuale; vale dopo [start]. */
    var inputSurface: Surface? = null
        private set

    fun start() {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            // Alcuni codificatori ignorano queste due: le autoradio vogliono SPS/PPS prima di ogni fotogramma chiave
            setInteger("prepend-sps-pps-to-idr-frames", 1)
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
        }
        val created = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        created.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        inputSurface = created.createInputSurface()
        created.start()
        codec = created
        running.set(true)
        thread = Thread({ drain(created) }, "carweb-direct-video").also { it.start() }
        Log.i(TAG, "encoder ${width}x$height@$frameRate $bitRate bit/s")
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
                        else -> onFrame(data, info.presentationTimeUs, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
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
    }
}
