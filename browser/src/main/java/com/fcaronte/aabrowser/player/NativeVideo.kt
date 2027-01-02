package com.fcaronte.aabrowser.player

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.mediaservice.MediaSessionManager
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.utils.AppLog
import android.support.v4.media.session.PlaybackStateCompat
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.ConcurrentHashMap

/**
 * Reopens a YouTube progressive stream in bounded HTTP ranges. The underlying data source still handles
 * redirects and response validation; this class only limits the amount read by each connection.
 */
@OptIn(UnstableApi::class)
internal class ChunkedYoutubeDataSource(
    private val upstreamFactory: DataSource.Factory,
    private val chunkSizeBytes: Long,
) : DataSource {
    class Factory(
        private val upstreamFactory: DataSource.Factory,
        private val chunkSizeBytes: Long,
    ) : DataSource.Factory {
        private val transferListeners = mutableListOf<TransferListener>()

        fun addTransferListener(transferListener: TransferListener) {
            transferListeners += transferListener
        }

        override fun createDataSource(): DataSource =
            ChunkedYoutubeDataSource(upstreamFactory, chunkSizeBytes).also { dataSource ->
                transferListeners.forEach(dataSource::addTransferListener)
            }
    }

    private val transferListeners = mutableListOf<TransferListener>()
    private var upstream: DataSource? = null
    private var originalSpec: DataSpec? = null
    private var currentPosition = 0L
    private var remaining = C.LENGTH_UNSET.toLong()
    private var currentChunkRemaining = 0L
    private var totalLength = C.LENGTH_UNSET.toLong()
    private var chunkStartedAtMs = 0L
    private var chunkBytes = 0L
    private var currentUri: Uri? = null
    private var currentHeaders: Map<String, List<String>> = emptyMap()
    var responseCode: Int = 0
        private set

    override fun addTransferListener(transferListener: TransferListener) {
        transferListeners += transferListener
        upstream?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        closeQuietly()
        originalSpec = dataSpec
        currentUri = dataSpec.uri
        currentPosition = dataSpec.position
        remaining = dataSpec.length
        totalLength = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.position + dataSpec.length else C.LENGTH_UNSET.toLong()
        openNextChunk()
        return when {
            remaining != C.LENGTH_UNSET.toLong() -> remaining
            totalLength != C.LENGTH_UNSET.toLong() -> totalLength - currentPosition
            else -> C.LENGTH_UNSET.toLong()
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (true) {
            if (remaining == 0L) return C.RESULT_END_OF_INPUT
            if (currentChunkRemaining == 0L) {
                if (upstream == null) {
                    if (totalLength != C.LENGTH_UNSET.toLong() && currentPosition >= totalLength) return C.RESULT_END_OF_INPUT
                    openNextChunk()
                } else {
                    closeChunk()
                    if (remaining == 0L || (totalLength != C.LENGTH_UNSET.toLong() && currentPosition >= totalLength)) {
                        return C.RESULT_END_OF_INPUT
                    }
                    openNextChunk()
                }
            }
            val toRead = minOf(length.toLong(), currentChunkRemaining).toInt()
            val read = upstream?.read(buffer, offset, toRead) ?: C.RESULT_END_OF_INPUT
            if (read == C.RESULT_END_OF_INPUT) {
                closeChunk()
                currentChunkRemaining = 0L
                if (totalLength != C.LENGTH_UNSET.toLong() && currentPosition >= totalLength) return C.RESULT_END_OF_INPUT
                return C.RESULT_END_OF_INPUT
            }
            currentPosition += read
            currentChunkRemaining -= read
            if (remaining != C.LENGTH_UNSET.toLong()) remaining -= read
            chunkBytes += read
            return read
        }
    }

    override fun getUri(): Uri? = upstream?.uri ?: currentUri

    override fun getResponseHeaders(): Map<String, List<String>> = currentHeaders

    override fun close() {
        closeChunk()
        originalSpec = null
        currentUri = null
        currentHeaders = emptyMap()
    }

    private fun openNextChunk() {
        val spec = originalSpec ?: return
        val requestedLength = if (remaining == C.LENGTH_UNSET.toLong()) {
            chunkSizeBytes
        } else {
            minOf(chunkSizeBytes, remaining)
        }
        if (requestedLength <= 0L) return
        val chunkSpec = spec.subrange(currentPosition - spec.position, requestedLength)
        val dataSource = upstreamFactory.createDataSource()
        transferListeners.forEach(dataSource::addTransferListener)
        try {
            val opened = dataSource.open(chunkSpec)
            upstream = dataSource
            currentChunkRemaining = minOf(requestedLength, opened.takeIf { it != C.LENGTH_UNSET.toLong() } ?: requestedLength)
            currentHeaders = dataSource.responseHeaders
            responseCode = (dataSource as? DefaultHttpDataSource)?.responseCode ?: 0
            parseTotalLength(currentHeaders)
            chunkStartedAtMs = SystemClock.elapsedRealtime()
            chunkBytes = 0L
            AppLog.diagnosticI(
                "YoutubeNative",
                "chunk open client=${clientOf(spec.uri)} range=${chunkSpec.position}-${chunkSpec.position + requestedLength - 1} " +
                    "status=$responseCode"
            )
        } catch (error: HttpDataSource.InvalidResponseCodeException) {
            AppLog.diagnosticI(
                "YoutubeNative",
                "chunk error client=${clientOf(spec.uri)} range=${chunkSpec.position}-${chunkSpec.position + requestedLength - 1} " +
                    "status=${error.responseCode} error=${error.javaClass.simpleName}"
            )
            throw error
        }
    }

    private fun closeChunk() {
        val dataSource = upstream ?: return
        val elapsed = (SystemClock.elapsedRealtime() - chunkStartedAtMs).coerceAtLeast(1L)
        val speedKbps = chunkBytes * 1000L / elapsed / 1024L
        AppLog.diagnosticI(
            "YoutubeNative",
            "chunk close client=${clientOf(currentUri)} bytes=$chunkBytes durationMs=$elapsed speedKbps=$speedKbps"
        )
        try {
            dataSource.close()
        } finally {
            upstream = null
            currentChunkRemaining = 0L
            responseCode = 0
        }
    }

    private fun closeQuietly() {
        try {
            close()
        } catch (_: IOException) {
            upstream = null
        }
    }

    private fun parseTotalLength(headers: Map<String, List<String>>) {
        val contentRange = headers.entries.firstOrNull { it.key.equals("Content-Range", true) }
            ?.value?.firstOrNull()
        val total = Regex("/(\\d+)$").find(contentRange.orEmpty())?.groupValues?.getOrNull(1)?.toLongOrNull()
        if (total != null) totalLength = total
    }

    private fun clientOf(uri: Uri?): String =
        uri?.getQueryParameter("c")?.takeIf { it.matches(Regex("[A-Za-z0-9._-]{1,32}")) } ?: "unknown"
}

/** I canali IPTV per l'ExoPlayer: l'indirizzo vero e gli header restano in Kotlin, alla pagina arriva solo un numero. */
internal object NativeChannels {
    private class Entry(val url: String, val headers: Map<String, String>, val kind: String, val name: String, val logo: String?)

    private val entries = LinkedHashMap<Int, Entry>()
    private var next = 0

    @Synchronized
    fun register(url: String, headers: Map<String, String>, kind: String, name: String = "", logo: String? = null): Int {
        val id = ++next
        entries[id] = Entry(url, headers, kind, name, logo)
        if (entries.size > 64) entries.remove(entries.keys.first())
        return id
    }

    @Synchronized
    fun url(id: Int): String? = entries[id]?.url

    @Synchronized
    fun name(id: Int): String = entries[id]?.name.orEmpty()

    @Synchronized
    fun logo(id: Int): String? = entries[id]?.logo

    @Synchronized
    fun kind(id: Int): String = entries[id]?.kind.orEmpty()

    @Synchronized
    fun headers(id: Int): Map<String, String> = entries[id]?.headers.orEmpty()
}

/**
 * Sfasa l'audio rispetto al video di [delayMs]: positivo ritarda il suono (silenzio davanti), negativo lo anticipa (si scarta
 * l'inizio). ExoPlayer non ha uno sfasamento audio/video e la sua posizione segue i campioni suonati, quindi il video si
 * adegua: è lo stesso effetto di ritardare il video.
 */
@OptIn(UnstableApi::class)
internal class AudioDelayProcessor : BaseAudioProcessor() {
    @Volatile
    var delayMs: Int = 0

    // Potenziamento audio delle impostazioni, come il guadagno che nella pagina applica lo script; si legge a ogni buffer e segue i cambi dal vivo
    var gainDb: () -> Float = { 0f }
    var gainCompensationDb: () -> Float = { 0f }
    var diagnosticEnabled: () -> Boolean = { false }

    private var silenceBytes = 0
    private var dropBytes = 0
    private var lastDiagnosticGainDb: Float? = null

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET

    override fun onFlush() {
        val format = inputAudioFormat
        val bytes = (format.sampleRate.toLong() * Math.abs(delayMs) / 1000).toInt() * format.bytesPerFrame
        silenceBytes = if (delayMs > 0) bytes else 0
        dropBytes = if (delayMs < 0) bytes else 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (dropBytes > 0) {
            val skip = minOf(dropBytes, inputBuffer.remaining())
            inputBuffer.position(inputBuffer.position() + skip)
            dropBytes -= skip
        }
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(silenceBytes + size)
        // Il buffer nuovo parte a zeri: avanzare la posizione lascia il silenzio davanti
        if (silenceBytes > 0) {
            out.position(out.position() + silenceBytes)
            silenceBytes = 0
        }
        val originalGainDb = gainDb().coerceIn(0f, 15f)
        val compensationDb = gainCompensationDb()
        val currentGainDb = (originalGainDb + compensationDb).coerceIn(0f, 15f)
        val gain = Math.pow(10.0, currentGainDb / 20.0).toFloat()
        if (diagnosticEnabled() && lastDiagnosticGainDb != currentGainDb) {
            lastDiagnosticGainDb = currentGainDb
            AppLog.diagnosticI(
                "YoutubeNative",
                "audio processor originalGainDb=$originalGainDb compensationDb=$compensationDb " +
                    "effectiveGainDb=$currentGainDb linearGain=$gain delayMs=$delayMs " +
                    "sampleRate=${inputAudioFormat.sampleRate} channels=${inputAudioFormat.channelCount} " +
                    "encoding=${inputAudioFormat.encoding}"
            )
        }
        if (gain <= 1.001f) {
            out.put(inputBuffer)
        } else {
            val order = java.nio.ByteOrder.nativeOrder()
            inputBuffer.order(order)
            out.order(order)
            while (inputBuffer.remaining() >= 2) {
                out.putShort((inputBuffer.short * gain).toInt().coerceIn(-32768, 32767).toShort())
            }
        }
        out.flip()
    }

    override fun onReset() {
        silenceBytes = 0
        dropBytes = 0
        lastDiagnosticGainDb = null
    }
}

/**
 * Lo schermo intero dell'ExoPlayer: una vista nativa (video e tasti) che si mostra come il video a schermo intero della pagina
 * (onShowCustomView), così Main e Wide la trattano come ogni altro schermo intero. Serve alla TV (IPTV) e a YouTube (beta):
 * con YouTube, se la vista viene tolta dall'host (l'app va in background) il video si spegne ma l'audio continua.
 */
@OptIn(UnstableApi::class)
@SuppressLint("SetTextI18n")
internal class NativeVideo private constructor(
    private val host: WebView,
    private val onStep: ((Int) -> Unit)?,
    private val sidebar: (() -> Unit)?,
    private val onEnded: (String, Long) -> Unit,
    val videoId: String?,
    private val media: MediaSessionManager? = null,
    private var mediaTitle: String? = null,
    private var mediaArt: String? = null,
) : MediaSessionManager.Remote {
    private val context: Context = host.context
    private val ui = Handler(Looper.getMainLooper())
    private val delay = AudioDelayProcessor().also {
        it.delayMs = AppSettings.iptvAvSyncMs.value
        it.gainDb = { AppSettings.audioBoostDb.value }
        it.gainCompensationDb = { if (videoId != null) YOUTUBE_GAIN_COMPENSATION_DB else 0f }
        it.diagnosticEnabled = { videoId != null }
    }
    private var player: ExoPlayer? = null
    private var root: FrameLayout? = null
    private var playerView: PlayerView? = null
    private var syncLabel: TextView? = null
    private var bar: View? = null
    private var callback: WebChromeClient.CustomViewCallback? = null
    private var released = false
    private var endReason = "closed"
    private var closing = false
    private var lastPositionMs = 0L
    private var youtubeSiteTrack = ""
    private var youtubeRate = 1f
    private var youtube403Retries = 0
    private var youtubeRetryInProgress = false
    private var resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
    private class TransferStats {
        val bytes = AtomicLong()
        val initializing = AtomicLong()
        val started = AtomicLong()
        val ended = AtomicLong()
    }

    private class RequestInfo(
        val id: Long,
        val stream: String,
        val dataSpec: DataSpec,
        val playerPositionMs: Long,
        val createdAtMs: Long = SystemClock.elapsedRealtime(),
    ) {
        @Volatile var startedAtMs = 0L
        @Volatile var completedAtMs = 0L
        @Volatile var bytes = 0L
        @Volatile var httpStatus = 0
    }

    private val videoTransfer = TransferStats()
    private val audioTransfer = TransferStats()
    private val httpStatusByUri = ConcurrentHashMap<String, Int>()
    private val expectedStreamByUri = ConcurrentHashMap<String, String>()
    private val requestSequence = AtomicLong()
    private val requestsBySpec = Collections.synchronizedMap(IdentityHashMap<DataSpec, RequestInfo>())
    private val activeRequests = ConcurrentHashMap<Long, RequestInfo>()
    @Volatile
    private var lastKnownPlayerPositionMs = -1L
    private var bufferSinceMs = 0L
    private var lastBufferVideoBytes = 0L
    private var lastBufferAudioBytes = 0L
    private val reportBuffer = object : Runnable {
        override fun run() {
            val exo = player ?: return
            if (released || videoId == null || exo.playbackState != Player.STATE_BUFFERING) return
            val video = videoTransfer.bytes.get()
            val audio = audioTransfer.bytes.get()
            AppLog.diagnosticI(
                "YoutubeNative",
                "buffer elapsedMs=${SystemClock.elapsedRealtime() - bufferSinceMs} " +
                    "bufferedMs=${exo.totalBufferedDuration} videoBytes=${video - lastBufferVideoBytes} " +
                    "audioBytes=${audio - lastBufferAudioBytes} loading=${exo.isLoading} " +
                    "videoRequests=${videoTransfer.initializing.get()}/${videoTransfer.started.get()}/${videoTransfer.ended.get()} " +
                    "audioRequests=${audioTransfer.initializing.get()}/${audioTransfer.started.get()}/${audioTransfer.ended.get()} " +
                    "pending=${pendingRequestSummary()}"
            )
            lastBufferVideoBytes = video
            lastBufferAudioBytes = audio
            ui.postDelayed(this, BUFFER_REPORT_MS)
        }
    }
    // Il sito ha cambiato pagina (Home, altro video): il video nativo non ha più senso e si chiude, anche se era solo audio
    private val watchPage = object : Runnable {
        override fun run() {
            val id = videoId ?: return
            if (released) return
            if ((host.url ?: "").contains(id)) {
                ui.postDelayed(this, WATCH_MS)
            } else {
                closeQuietly()
            }
        }
    }
    private var zapRow: LinearLayout? = null
    private var zapScroll: View? = null
    private var centerBar: View? = null
    private var seekRow: View? = null
    private var seekBar: SeekBar? = null
    private var positionLabel: TextView? = null
    private var durationLabel: TextView? = null
    private var seeking = false
    private val updateSeek = object : Runnable {
        override fun run() {
            if (released) return
            refreshSeek()
            ui.postDelayed(this, SEEK_UPDATE_MS)
        }
    }
    private val hideBar = Runnable {
        bar?.visibility = View.GONE
        zapScroll?.visibility = View.GONE
        centerBar?.visibility = View.GONE
        seekRow?.visibility = View.GONE
    }

    private fun ensurePlayer(): ExoPlayer {
        player?.let { return it }
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf<AudioProcessor>(delay)).build()
        }.setEnableDecoderFallback(true)
        val exo = ExoPlayer.Builder(context, renderers)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        if (videoId != null) {
            exo.addAnalyticsListener(object : AnalyticsListener {
                override fun onLoadStarted(
                    eventTime: AnalyticsListener.EventTime,
                    loadEventInfo: LoadEventInfo,
                    mediaLoadData: MediaLoadData
                ) = reportYoutubeLoad("started", loadEventInfo, mediaLoadData, null, false)

                override fun onLoadCompleted(
                    eventTime: AnalyticsListener.EventTime,
                    loadEventInfo: LoadEventInfo,
                    mediaLoadData: MediaLoadData
                ) = reportYoutubeLoad("completed", loadEventInfo, mediaLoadData, null, false)

                override fun onLoadCanceled(
                    eventTime: AnalyticsListener.EventTime,
                    loadEventInfo: LoadEventInfo,
                    mediaLoadData: MediaLoadData
                ) = reportYoutubeLoad("canceled", loadEventInfo, mediaLoadData, null, false)

                override fun onLoadError(
                    eventTime: AnalyticsListener.EventTime,
                    loadEventInfo: LoadEventInfo,
                    mediaLoadData: MediaLoadData,
                    error: IOException,
                    wasCanceled: Boolean
                ) = reportYoutubeLoad("error", loadEventInfo, mediaLoadData, error, wasCanceled)
            })
        }
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                AppLog.i("NativeVideo", "player error code=${error.errorCodeName}")
                if (videoId != null) {
                    AppLog.diagnosticI("YoutubeNative", "player error code=${error.errorCode}")
                    if (isHttp403(error) && retryYoutubeAfter403()) return
                }
                finish("error")
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) = publishState(isPlaying)
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) = publishState(false)

            override fun onPlaybackStateChanged(state: Int) {
                publishState(false)
                if (videoId != null) reportYoutubeState(state)
                if (state == Player.STATE_READY) titleFromPage()
                // Un video di YouTube che finisce: la pagina passa al prossimo. Un canale dal vivo che finisce è un errore della rete
                if (state == Player.STATE_ENDED && videoId != null) finish("ended")
            }
        })
        player = exo
        pushMeta()
        return exo
    }

    private fun reportYoutubeLoad(
        event: String,
        info: LoadEventInfo,
        data: MediaLoadData,
        error: IOException?,
        wasCanceled: Boolean
    ) {
        val spec = info.dataSpec
        val uri = info.uri
        val stream = when (data.trackType) {
            C.TRACK_TYPE_VIDEO -> "video"
            C.TRACK_TYPE_AUDIO -> "audio"
            else -> expectedStreamByUri[uri.toString()]
                ?: expectedStreamByUri[spec.uri.toString()]
                ?: "unknown${data.trackType}"
        }
        val request = requestFor(info.dataSpec, data, uri) ?: requestForOrCreate(info.dataSpec, stream)
        val errorCode = (error as? HttpDataSource.InvalidResponseCodeException)?.responseCode
            ?: httpStatusByUri[uri.toString()]
            ?: httpStatusByUri[spec.uri.toString()]
            ?: request?.httpStatus
            ?: 0
        val format = data.trackFormat
        val headers = info.responseHeaders.entries
            .filter { it.key.equals("Content-Type", true) || it.key.equals("Content-Length", true) ||
                it.key.equals("Content-Range", true) || it.key.equals("Accept-Ranges", true) }
            .joinToString(",") { (key, values) -> "$key=${values.joinToString("|").take(120)}" }
        val errorHeaders = (error as? HttpDataSource.InvalidResponseCodeException)?.headerFields.orEmpty()
            .keys.filterNotNull().sorted().joinToString("|").take(240)
        AppLog.diagnosticI(
            "YoutubeNative",
            "load=$event requestId=${request?.id ?: 0} stream=$stream trackType=${data.trackType} " +
                "playerPosMs=${request?.playerPositionMs ?: -1} uriHost=${uri.host ?: ""} uriPath=${uri.path ?: ""} " +
                "position=${spec.position} length=${spec.length} bytes=${info.bytesLoaded} durationMs=${info.loadDurationMs} " +
                "httpStatus=$errorCode responseHeaders=${headers.ifBlank { "none" }} canceled=$wasCanceled " +
                "errorHeaders=${errorHeaders.ifBlank { "none" }} " +
                "mime=${format?.sampleMimeType ?: ""} codec=${format?.codecs ?: ""} bitrate=${format?.bitrate ?: -1} " +
                "requestAgeMs=${request?.let { SystemClock.elapsedRealtime() - it.createdAtMs } ?: -1} " +
                "requestError=${error?.javaClass?.simpleName ?: "none"} " +
                "errorCause=${error?.cause?.javaClass?.simpleName ?: "none"}"
        )
        if (event != "started") request?.let {
            it.completedAtMs = SystemClock.elapsedRealtime()
            activeRequests.remove(it.id)
        }
    }

    private fun requestFor(dataSpec: DataSpec, data: MediaLoadData, uri: android.net.Uri): RequestInfo? =
        requestsBySpec[dataSpec] ?: activeRequests.values.firstOrNull {
            it.dataSpec.uri == dataSpec.uri && it.dataSpec.position == dataSpec.position &&
                it.dataSpec.length == dataSpec.length &&
                (it.stream == "unknown${data.trackType}" || expectedStreamByUri[uri.toString()] == it.stream)
        }

    private fun requestForOrCreate(dataSpec: DataSpec, stream: String): RequestInfo {
        requestsBySpec[dataSpec]?.let { return it }
        val request = RequestInfo(
            requestSequence.incrementAndGet(),
            stream,
            dataSpec,
            lastKnownPlayerPositionMs
        )
        requestsBySpec[dataSpec] = request
        activeRequests[request.id] = request
        return request
    }

    private fun pendingRequestSummary(): String =
        activeRequests.values.sortedBy { it.id }.take(8).joinToString("|") {
            "${it.id}:${it.stream}:age=${SystemClock.elapsedRealtime() - it.createdAtMs}:bytes=${it.bytes}:status=${it.httpStatus}:pos=${it.dataSpec.position}:len=${it.dataSpec.length}"
        }.ifBlank { "none" }

    private fun reportYoutubeState(state: Int) {
        val exo = player ?: return
        lastKnownPlayerPositionMs = exo.currentPosition
        ui.removeCallbacks(reportBuffer)
        if (state == Player.STATE_BUFFERING) {
            bufferSinceMs = SystemClock.elapsedRealtime()
            lastBufferVideoBytes = videoTransfer.bytes.get()
            lastBufferAudioBytes = audioTransfer.bytes.get()
            ui.postDelayed(reportBuffer, BUFFER_REPORT_MS)
        }
        val video = exo.videoFormat
        val audio = exo.audioFormat
        AppLog.diagnosticI(
            "YoutubeNative",
            "state=$state playWhenReady=${exo.playWhenReady} posMs=${exo.currentPosition} " +
                "bufferedMs=${exo.totalBufferedDuration} video=${video?.width ?: -1}x${video?.height ?: -1} " +
                "videoBitrate=${video?.bitrate ?: -1} audioBitrate=${audio?.bitrate ?: -1}"
        )
    }

    /** Lo stato per il player di Android Auto (e i tasti del volante). */
    private fun publishState(start: Boolean) {
        val exo = player ?: return
        val state = when {
            exo.isPlaying -> PlaybackStateCompat.STATE_PLAYING
            exo.playWhenReady && exo.playbackState == Player.STATE_BUFFERING -> PlaybackStateCompat.STATE_BUFFERING
            else -> PlaybackStateCompat.STATE_PAUSED
        }
        val position = if (videoId != null) exo.currentPosition else 0L
        val buffering = state == PlaybackStateCompat.STATE_BUFFERING
        if (buffering != bufferingShown) {
            bufferingShown = buffering
            pushMeta()
        }
        AppLog.i("NativeVideo", "state=$state start=$start pos=${position / 1000}s")
        media?.remoteState(this, state, position, exo.playbackParameters.speed, start && state == PlaybackStateCompat.STATE_PLAYING)
    }

    override fun play() { AppLog.i("NativeVideo", "remote play"); player?.play() }
    override fun pause() { AppLog.i("NativeVideo", "remote pause"); player?.pause() }
    override fun skip(by: Int) { onStep?.invoke(by) }
    override fun seekTo(positionMs: Long) { if (videoId != null) player?.seekTo(positionMs) }

    private var mediaDuration = 0L
    private var bufferingShown = false

    // Titolo, copertina (YouTube) e, mentre carica, la scritta di caricamento al posto dell'artista: così non sembra una pausa
    private fun pushMeta() {
        media?.attachRemote(
            this, mediaTitle, videoId != null, onStep != null, mediaDuration,
            if (bufferingShown) context.getString(R.string.player_loading) else null,
            videoId?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" } ?: mediaArt
        )
    }

    private fun retitle(title: String?, durationMs: Long = 0) {
        mediaTitle = title
        mediaDuration = durationMs
        pushMeta()
    }

    // YouTube: il titolo è quello della pagina (il suo ultimo invio può essere del video prima) e la durata la conosce il player
    private var titled = false
    private fun titleFromPage() {
        if (titled || released || videoId == null) return
        val duration = player?.duration?.takeIf { it > 0 && it != C.TIME_UNSET } ?: return
        titled = true
        val title = host.title.orEmpty().removeSuffix(" - YouTube").trim()
        retitle(title.ifBlank { null }, duration)
    }

    /** Mette la vista a schermo intero dell'host. */
    private fun present() {
        val exo = ensurePlayer()
        val view = PlayerView(context).apply {
            useController = false
            setShutterBackgroundColor(Color.BLACK)
            resizeMode = this@NativeVideo.resizeMode
            player = exo
        }
        playerView = view
        val frame = FrameLayout(context).apply {
            setBackgroundColor(Color.BLACK)
            addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            setOnClickListener { toggleBar() }
        }
        val controls = buildBar()
        bar = controls
        frame.addView(controls, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        centerBar?.let { frame.addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)) }
        if (videoId == null) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }
            val scroll = android.widget.HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                setBackgroundColor(0x66000000)
                addView(row)
            }
            zapRow = row
            zapScroll = scroll
            frame.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        } else {
            val row = buildSeekRow()
            seekRow = row
            frame.addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
            ui.removeCallbacks(updateSeek)
            ui.post(updateSeek)
        }
        root = frame
        val client = host.webChromeClient
        if (client == null) {
            release()
            onEnded("error", lastPositionMs)
            return
        }
        val hidden = object : WebChromeClient.CustomViewCallback {
            override fun onCustomViewHidden() {
                if (released || callback !== this) return
                callback = null
                root = null
                val keepAudio = videoId != null && !closing && exo.playWhenReady
                if (keepAudio) {
                    // L'app è andata in background: il video si spegne, l'audio continua
                    view.player = null
                    exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
                    ui.removeCallbacks(hideBar)
                    ui.removeCallbacks(updateSeek)
                    seeking = false
                } else {
                    release()
                    onEnded(endReason, lastPositionMs)
                }
            }
        }
        callback = hidden
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false).build()
        client.onShowCustomView(frame, hidden)
        ui.postDelayed(hideBar, BAR_MS)
    }

    private fun button(label: String, action: () -> Unit): TextView = TextView(context).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 22f
        gravity = Gravity.CENTER
        minWidth = dp(56)
        minHeight = dp(48)
        setPadding(dp(18), dp(10), dp(18), dp(10))
        background = GradientDrawable().apply {
            setColor(0x99000000.toInt())
            cornerRadius = dp(24).toFloat()
        }
        setOnClickListener {
            action()
            ui.removeCallbacks(hideBar)
            ui.postDelayed(hideBar, BAR_MS)
        }
    }

    private fun View.textSizeBig() {
        (this as? TextView)?.textSize = 34f
        minimumWidth = dp(88)
        minimumHeight = dp(72)
    }

    private fun buildBar(): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        fun add(view: View) {
            row.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        }
        add(button("✕") { finish("closed") })
        if (sidebar != null) add(button("☰") { sidebar.invoke() })
        val center = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun addCenter(view: View) {
            view.textSizeBig()
            center.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(12)
                marginEnd = dp(12)
            })
        }
        if (onStep != null) addCenter(button("⏮\uFE0E") { onStep.invoke(-1) })
        fun glyph(exo: Player?) = when {
            exo == null || exo.isPlaying -> "❚❚"
            exo.playWhenReady && exo.playbackState == Player.STATE_BUFFERING -> "…"
            else -> "▶\uFE0E"
        }
        val playPause = button(glyph(player)) {}
        playPause.setOnClickListener {
            player?.let { if (it.isPlaying) it.pause() else it.play() }
            ui.removeCallbacks(hideBar)
            ui.postDelayed(hideBar, BAR_MS)
        }
        player?.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playPause.text = glyph(player) }
            override fun onPlaybackStateChanged(state: Int) { playPause.text = glyph(player) }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { playPause.text = glyph(player) }
        })
        addCenter(playPause)
        if (onStep != null) addCenter(button("⏭\uFE0E") { onStep.invoke(1) })
        centerBar = center
        val modes = listOf(
            AspectRatioFrameLayout.RESIZE_MODE_FIT to R.string.video_fit,
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM to R.string.video_fill,
            AspectRatioFrameLayout.RESIZE_MODE_FILL to R.string.video_stretch
        )
        var mode = modes.indexOfFirst { it.first == resizeMode }.coerceAtLeast(0)
        add(button(context.getString(modes[mode].second)) {}.also { fit ->
            fit.setOnClickListener {
                mode = (mode + 1) % modes.size
                resizeMode = modes[mode].first
                playerView?.resizeMode = resizeMode
                fit.text = context.getString(modes[mode].second)
                ui.removeCallbacks(hideBar)
                ui.postDelayed(hideBar, BAR_MS)
            }
        })
        add(button("−") { changeSync(-SYNC_STEP_MS) })
        val label = button("") {}
        label.setOnClickListener(null)
        syncLabel = label
        updateSyncLabel()
        add(label)
        add(button("+") { changeSync(SYNC_STEP_MS) })
        return android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    /** Barra di avanzamento (YouTube): si trascina o si tocca nel punto voluto (sulla Wide arrivano solo i tocchi). */
    private fun buildSeekRow(): View {
        fun time() = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 18f
        }
        val current = time()
        val total = time()
        val seek = SeekBar(context).apply {
            fun track(color: Int) = GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(4).toFloat()
            }
            progressDrawable = LayerDrawable(arrayOf(
                track(Color.WHITE),
                ClipDrawable(track(Color.RED), Gravity.START, ClipDrawable.HORIZONTAL)
            )).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
            minHeight = dp(8)
            maxHeight = dp(8)
            thumb = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.RED)
                setSize(dp(22), dp(22))
            }
            setPadding(dp(16), 0, dp(16), 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser) current.text = formatTime(progress.toLong())
                }

                override fun onStartTrackingTouch(seekBar: SeekBar) {
                    seeking = true
                    ui.removeCallbacks(hideBar)
                }

                override fun onStopTrackingTouch(seekBar: SeekBar) {
                    seeking = false
                    player?.seekTo(seekBar.progress.toLong())
                    ui.removeCallbacks(hideBar)
                    ui.postDelayed(hideBar, BAR_MS)
                }
            })
        }
        seekBar = seek
        positionLabel = current
        durationLabel = total
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(4))
            setBackgroundColor(0x99000000.toInt())
            // Un tocco sul margine non nasconde i comandi
            isClickable = true
            addView(current)
            addView(seek, LinearLayout.LayoutParams(0, dp(56), 1f))
            addView(total)
        }
    }

    private fun refreshSeek() {
        val exo = player ?: return
        val seek = seekBar ?: return
        if (seeking) return
        val duration = exo.duration
        val known = duration != C.TIME_UNSET && duration > 0
        seek.isEnabled = known
        seek.max = if (known) duration.toInt() else 0
        seek.progress = exo.currentPosition.toInt()
        positionLabel?.text = formatTime(exo.currentPosition)
        durationLabel?.text = if (known) formatTime(duration) else ""
    }

    private fun formatTime(ms: Long): String = DateUtils.formatElapsedTime(ms / 1000)

    private fun changeSync(by: Int) {
        val value = (delay.delayMs + by).coerceIn(-AppSettings.MAX_AV_SYNC_MS, AppSettings.MAX_AV_SYNC_MS)
        delay.delayMs = value
        AppSettings.setIptvAvSyncMs(context, value)
        updateSyncLabel()
        // L'audio già in coda non si cambia: si riparte dal punto attuale (o in diretta) per applicare il nuovo valore
        player?.let { if (videoId != null) it.seekTo(it.currentPosition) else it.seekToDefaultPosition() }
    }

    /** La fila dei canali vicini a quello in onda: la dà la pagina (tv.js), che tiene l'elenco. */
    private fun refreshZap() {
        val row = zapRow ?: return
        host.evaluateJavascript("window.__aabNativeList&&window.__aabNativeList()") { raw ->
            val list = try {
                (org.json.JSONTokener(raw).nextValue() as? String)?.let { org.json.JSONArray(it) }
            } catch (_: Exception) {
                null
            } ?: return@evaluateJavascript
            row.removeAllViews()
            var current: View? = null
            for (n in 0 until list.length()) {
                val item = list.getJSONObject(n)
                val chip = button(item.optString("n")) {
                    host.evaluateJavascript("window.__aabNativeZapTo&&window.__aabNativeZapTo(${item.optInt("i")})", null)
                }
                if (item.optBoolean("c")) {
                    current = chip
                    (chip.background as GradientDrawable).setColor(0xCC1565C0.toInt())
                }
                row.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
            }
            current?.let { chip -> row.post { (zapScroll as? android.widget.HorizontalScrollView)?.scrollTo(maxOf(0, chip.left - dp(48)), 0) } }
        }
    }

    private fun updateSyncLabel() {
        syncLabel?.text = context.getString(R.string.iptv_sync_value, delay.delayMs)
    }

    private fun toggleBar() {
        val view = bar ?: return
        ui.removeCallbacks(hideBar)
        if (view.visibility == View.VISIBLE) {
            hideBar.run()
        } else {
            view.visibility = View.VISIBLE
            zapScroll?.visibility = View.VISIBLE
            centerBar?.visibility = View.VISIBLE
            refreshSeek()
            seekRow?.visibility = View.VISIBLE
            ui.postDelayed(hideBar, BAR_MS)
        }
    }

    private fun load(url: String, headers: Map<String, String>, kind: String) {
        val exo = player ?: return
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(headers)
        headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.let { http.setUserAgent(it.value) }
        // Il tipo lo dà l'app (IptvProxy.kindOf): indovinarlo dall'indirizzo sceglierebbe a volte DASH, che non c'è
        val item = MediaItem.fromUri(url)
        val source = try {
            if (kind == "hls") HlsMediaSource.Factory(http).createMediaSource(item) else ProgressiveMediaSource.Factory(http).createMediaSource(item)
        } catch (e: Exception) {
            AppLog.i("NativeVideo", "source failed: ${e.javaClass.simpleName}")
            finish("error")
            return
        }
        exo.setMediaSource(source)
        exo.playWhenReady = true
        exo.prepare()
        refreshZap()
    }

    /** Video e audio separati (YouTube): due flussi uniti, da [startMs]. [audioUrl] nullo: un flusso solo. */
    private fun loadMerged(videoUrl: String, audioUrl: String?, userAgent: String, startMs: Long, rate: Float) {
        val exo = player ?: return
        fun source(url: String, stats: TransferStats, stream: String): MediaSource {
            expectedStreamByUri[url] = stream
            val listener = object : TransferListener {
                override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
                    if (isNetwork) {
                        stats.initializing.incrementAndGet()
                        requestForOrCreate(dataSpec, stream)
                    }
                }
                override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
                    if (isNetwork) {
                        stats.started.incrementAndGet()
                        val request = requestForOrCreate(dataSpec, stream)
                        request.startedAtMs = SystemClock.elapsedRealtime()
                        (source as? ChunkedYoutubeDataSource)?.responseCode?.takeIf { it != 0 }?.let {
                            request.httpStatus = it
                            httpStatusByUri[dataSpec.uri.toString()] = it
                        }
                    }
                }
                override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
                    if (isNetwork) {
                        stats.bytes.addAndGet(bytesTransferred.toLong())
                        requestForOrCreate(dataSpec, stream).bytes += bytesTransferred
                    }
                }
                override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
                    if (isNetwork) {
                        stats.ended.incrementAndGet()
                    }
                }
            }
            val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setUserAgent(userAgent)
            val chunked = ChunkedYoutubeDataSource.Factory(http, YOUTUBE_CHUNK_BYTES)
            val sourceFactory = ProgressiveMediaSource.Factory(chunked)
            chunked.addTransferListener(listener)
            return sourceFactory.createMediaSource(MediaItem.fromUri(url))
        }
        val sources = mutableListOf(source(videoUrl, videoTransfer, "video"))
        if (audioUrl != null) sources += source(audioUrl, audioTransfer, "audio")
        exo.setMediaSource(if (sources.size == 1) sources[0] else MergingMediaSource(*sources.toTypedArray()), startMs)
        exo.setPlaybackSpeed(rate)
        exo.playWhenReady = true
        exo.prepare()
    }

    private fun isHttp403(error: PlaybackException): Boolean {
        var cause: Throwable? = error
        while (cause != null) {
            if ((cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode == 403) return true
            cause = cause.cause
        }
        return false
    }

    private fun retryYoutubeAfter403(): Boolean {
        val id = videoId ?: return false
        if (youtubeRetryInProgress || youtube403Retries >= MAX_YOUTUBE_403_RETRIES || released || closing) return false
        val exo = player ?: return false
        youtubeRetryInProgress = true
        youtube403Retries++
        val retryPosition = maxOf(lastKnownPlayerPositionMs, exo.currentPosition, 0L)
        val retryNumber = youtube403Retries
        AppLog.diagnosticI(
            "YoutubeNative",
            "403 retry started attempt=$retryNumber/$MAX_YOUTUBE_403_RETRIES positionMs=$retryPosition"
        )
        Thread {
            val streams = YoutubeNative.resolve(id, youtubeSiteTrack)
            ui.post {
                youtubeRetryInProgress = false
                if (released || closing || player !== exo) return@post
                if (streams == null) {
                    AppLog.diagnosticI("YoutubeNative", "403 retry failed attempt=$retryNumber")
                    finish("error")
                    return@post
                }
                AppLog.diagnosticI(
                    "YoutubeNative",
                    "403 retry resolved attempt=$retryNumber ageMs=${SystemClock.elapsedRealtime() - streams.resolvedAtElapsedMs}"
                )
                loadMerged(streams.videoUrl, streams.audioUrl, streams.userAgent, retryPosition, youtubeRate)
            }
        }.start()
        return true
    }

    /** Chiude da dentro (× o errore): si toglie la vista dell'host e si avvisa la pagina una volta sola. */
    private fun finish(reason: String) {
        if (released) return
        endReason = reason
        closing = true
        if (root != null) {
            host.webChromeClient?.onHideCustomView()
            // Main non chiama il callback da onHideCustomView
            callback?.onCustomViewHidden()
        }
        if (!released) {
            release()
            onEnded(reason, lastPositionMs)
        }
    }

    private fun closeQuietly() {
        if (released) return
        closing = true
        if (root != null) {
            host.webChromeClient?.onHideCustomView()
            callback?.onCustomViewHidden()
        }
        release()
    }

    private fun release() {
        if (released) return
        ui.removeCallbacks(watchPage)
        ui.removeCallbacks(reportBuffer)
        httpStatusByUri.clear()
        expectedStreamByUri.clear()
        requestsBySpec.clear()
        activeRequests.clear()
        released = true
        ui.removeCallbacks(hideBar)
        ui.removeCallbacks(updateSeek)
        lastPositionMs = player?.currentPosition ?: lastPositionMs
        media?.detachRemote(this, lastPositionMs)
        player?.release()
        player = null
        playerView?.player = null
        if (active === this) active = null
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    companion object {
        private const val BAR_MS = 4000L
        private const val SEEK_UPDATE_MS = 500L
        private const val WATCH_MS = 1000L
        private const val BUFFER_REPORT_MS = 5000L
        private const val SYNC_STEP_MS = 50
        private const val YOUTUBE_CHUNK_BYTES = 1024L * 1024L
        private const val MAX_YOUTUBE_403_RETRIES = 2
        // Compensazione solo per l'audio YouTube nativo; 0f la disattiva senza toccare l'impostazione utente.
        private const val YOUTUBE_GAIN_COMPENSATION_DB = -1.2f

        @Volatile
        private var active: NativeVideo? = null

        /** Da chiamare sul thread UI. Se c'è già un canale in onda lo cambia senza richiudere lo schermo intero. */
        fun play(
            host: WebView,
            url: String,
            headers: Map<String, String>,
            kind: String,
            onStep: (Int) -> Unit,
            sidebar: (() -> Unit)?,
            media: MediaSessionManager?,
            title: String,
            art: String?,
            onEnded: (String) -> Unit,
        ) {
            val current = active
            if (current != null && current.host === host && !current.released && current.videoId == null) {
                current.mediaArt = art
                current.retitle(title)
                current.load(url, headers, kind)
                return
            }
            current?.let { it.finish("closed") }
            val video = NativeVideo(host, onStep, sidebar, { reason, _ -> onEnded(reason) }, null, media, title, art)
            active = video
            video.present()
            video.load(url, headers, kind)
        }

        /** Un video di YouTube già in onda (anche solo audio, in background): la vista torna a schermo intero. */
        fun resumeYoutube(host: WebView, videoId: String): Boolean {
            val current = active ?: return false
            if (current.host !== host || current.released || current.videoId != videoId || current.root != null) return false
            current.present()
            return true
        }

        fun playYoutube(
            host: WebView,
            videoId: String,
            streams: YoutubeNative.Streams,
            startMs: Long,
            rate: Float,
            onStep: (Int) -> Unit,
            sidebar: (() -> Unit)?,
            media: MediaSessionManager?,
            onEnded: (String, Long) -> Unit,
        ) {
            // Un altro video dal precedente/successivo: la pagina ha già il nuovo, non va riportata al punto del vecchio
            active?.closeQuietly()
            val video = NativeVideo(host, onStep, sidebar, onEnded, videoId, media)
            active = video
            video.present()
            video.ui.postDelayed(video.watchPage, WATCH_MS * 3)
            AppLog.diagnosticI(
                "YoutubeNative",
                "resolved URL ageMs=${SystemClock.elapsedRealtime() - streams.resolvedAtElapsedMs} " +
                    "audioPresent=${streams.audioUrl != null}"
            )
            video.youtubeSiteTrack = streams.siteTrack
            video.youtubeRate = rate
            video.loadMerged(streams.videoUrl, streams.audioUrl, streams.userAgent, startMs, rate)
        }
    }
}
