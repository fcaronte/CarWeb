package com.fcaronte.aabrowser.player

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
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
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.mediaservice.MediaSessionManager
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.utils.AppLog
import android.support.v4.media.session.PlaybackStateCompat
import java.nio.ByteBuffer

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

    private var silenceBytes = 0
    private var dropBytes = 0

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
        val gain = Math.pow(10.0, gainDb().coerceIn(0f, 15f) / 20.0).toFloat()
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
    private var resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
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
    private val hideBar = Runnable {
        bar?.visibility = View.GONE
        zapScroll?.visibility = View.GONE
        centerBar?.visibility = View.GONE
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
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                AppLog.i("NativeVideo", "player error code=${error.errorCodeName}")
                finish("error")
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) = publishState(isPlaying)
            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) = publishState(false)

            override fun onPlaybackStateChanged(state: Int) {
                publishState(false)
                if (state == Player.STATE_READY) titleFromPage()
                // Un video di YouTube che finisce: la pagina passa al prossimo. Un canale dal vivo che finisce è un errore della rete
                if (state == Player.STATE_ENDED && videoId != null) finish("ended")
            }
        })
        player = exo
        pushMeta()
        return exo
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
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setUserAgent(userAgent)
        val factory = ProgressiveMediaSource.Factory(http)
        val sources = mutableListOf<MediaSource>(factory.createMediaSource(MediaItem.fromUri(videoUrl)))
        if (audioUrl != null) sources += factory.createMediaSource(MediaItem.fromUri(audioUrl))
        exo.setMediaSource(if (sources.size == 1) sources[0] else MergingMediaSource(*sources.toTypedArray()), startMs)
        exo.setPlaybackSpeed(rate)
        exo.playWhenReady = true
        exo.prepare()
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
        released = true
        ui.removeCallbacks(hideBar)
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
        private const val WATCH_MS = 1000L
        private const val SYNC_STEP_MS = 50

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
            video.loadMerged(streams.videoUrl, streams.audioUrl, streams.userAgent, startMs, rate)
        }
    }
}
