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
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.settings.AppSettings
import java.nio.ByteBuffer

/** I canali IPTV per l'ExoPlayer: l'indirizzo vero e gli header restano in Kotlin, alla pagina arriva solo un numero. */
internal object NativeChannels {
    private class Entry(val url: String, val headers: Map<String, String>)

    private val entries = LinkedHashMap<Int, Entry>()
    private var next = 0

    @Synchronized
    fun register(url: String, headers: Map<String, String>): Int {
        val id = ++next
        entries[id] = Entry(url, headers)
        if (entries.size > 64) entries.remove(entries.keys.first())
        return id
    }

    @Synchronized
    fun url(id: Int): String? = entries[id]?.url

    @Synchronized
    fun headers(id: Int): Map<String, String> = entries[id]?.headers.orEmpty()
}

/** Ritarda l'audio di [delayMs]: ExoPlayer non ha uno sfasamento audio/video, e qui lo si ottiene con un po' di silenzio. */
@OptIn(UnstableApi::class)
internal class AudioDelayProcessor : BaseAudioProcessor() {
    @Volatile
    var delayMs: Int = 0

    private var silenceBytes = 0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET

    override fun onFlush() {
        val format = inputAudioFormat
        silenceBytes = (format.sampleRate.toLong() * delayMs / 1000).toInt() * format.bytesPerFrame
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        val out = replaceOutputBuffer(silenceBytes + size)
        // Il silenzio è a zeri: il buffer nuovo parte già vuoto
        if (silenceBytes > 0) {
            out.position(out.position() + silenceBytes)
            silenceBytes = 0
        }
        out.put(inputBuffer)
        out.flip()
    }

    override fun onReset() {
        silenceBytes = 0
    }
}

/**
 * Lo schermo intero dell'ExoPlayer per l'IPTV: una vista nativa (video e tasti) che si mostra come il video a schermo intero
 * della pagina (onShowCustomView), così Main e Wide la trattano come ogni altro schermo intero.
 */
@OptIn(UnstableApi::class)
@SuppressLint("SetTextI18n")
internal class NativeVideo private constructor(
    private val host: WebView,
    private val onStep: (Int) -> Unit,
    private val sidebar: (() -> Unit)?,
    private val onEnded: (String) -> Unit,
) {
    private val context: Context = host.context
    private val ui = Handler(Looper.getMainLooper())
    private val delay = AudioDelayProcessor().also { it.delayMs = AppSettings.iptvAvSyncMs.value }
    private var player: ExoPlayer? = null
    private var root: FrameLayout? = null
    private var playerView: PlayerView? = null
    private var callback: WebChromeClient.CustomViewCallback? = null
    private var syncLabel: TextView? = null
    private var bar: View? = null
    private var released = false
    private var endReason = "closed"
    private val hideBar = Runnable { bar?.visibility = View.GONE }

    private fun show() {
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
                DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf<AudioProcessor>(delay)).build()
        }.setEnableDecoderFallback(true)
        val exo = ExoPlayer.Builder(context, renderers)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        exo.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                com.fcaronte.aabrowser.utils.AppLog.i("NativeVideo", "player error code=${error.errorCodeName}")
                finish("error")
            }
        })
        player = exo
        val view = PlayerView(context).apply {
            useController = false
            setShutterBackgroundColor(Color.BLACK)
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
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
        root = frame
        val client = host.webChromeClient
        val hidden = object : WebChromeClient.CustomViewCallback {
            override fun onCustomViewHidden() {
                if (released) return
                release()
                onEnded(endReason)
            }
        }
        callback = hidden
        if (client == null) {
            release()
            onEnded("error")
            return
        }
        client.onShowCustomView(frame, hidden)
        ui.postDelayed(hideBar, BAR_MS)
    }

    private fun button(label: String, action: () -> Unit): TextView = TextView(context).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 16f
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(8), dp(16), dp(8))
        background = GradientDrawable().apply {
            setColor(0x99000000.toInt())
            cornerRadius = dp(18).toFloat()
        }
        setOnClickListener {
            action()
            ui.removeCallbacks(hideBar)
            ui.postDelayed(hideBar, BAR_MS)
        }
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
        add(button("⏮") { onStep(-1) })
        add(button("⏭") { onStep(1) })
        val modes = listOf(
            AspectRatioFrameLayout.RESIZE_MODE_FIT to R.string.video_fit,
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM to R.string.video_fill,
            AspectRatioFrameLayout.RESIZE_MODE_FILL to R.string.video_stretch
        )
        var mode = 0
        val fit = button(context.getString(modes[0].second)) {}
        fit.setOnClickListener {
            mode = (mode + 1) % modes.size
            playerView?.resizeMode = modes[mode].first
            fit.text = context.getString(modes[mode].second)
            ui.removeCallbacks(hideBar)
            ui.postDelayed(hideBar, BAR_MS)
        }
        add(fit)
        add(button("−") { changeSync(-SYNC_STEP_MS) })
        val label = button("") {}
        syncLabel = label
        updateSyncLabel()
        label.setOnClickListener(null)
        add(label)
        add(button("+") { changeSync(SYNC_STEP_MS) })
        return row
    }

    private fun changeSync(by: Int) {
        val value = (delay.delayMs + by).coerceIn(0, AppSettings.MAX_AV_SYNC_MS)
        delay.delayMs = value
        AppSettings.setIptvAvSyncMs(context, value)
        updateSyncLabel()
        // L'audio già in coda non si cambia: si riparte dal punto in diretta per applicare il nuovo ritardo
        player?.seekToDefaultPosition()
    }

    private fun updateSyncLabel() {
        syncLabel?.text = context.getString(R.string.iptv_sync_value, delay.delayMs)
    }

    private fun toggleBar() {
        val view = bar ?: return
        ui.removeCallbacks(hideBar)
        if (view.visibility == View.VISIBLE) {
            view.visibility = View.GONE
        } else {
            view.visibility = View.VISIBLE
            ui.postDelayed(hideBar, BAR_MS)
        }
    }

    private fun load(url: String, headers: Map<String, String>) {
        val exo = player ?: return
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setDefaultRequestProperties(headers)
        headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.let { http.setUserAgent(it.value) }
        exo.setMediaSource(DefaultMediaSourceFactory(http).createMediaSource(MediaItem.fromUri(url)))
        exo.playWhenReady = true
        exo.prepare()
    }

    /** Chiude da dentro (× o errore): si toglie la vista dell'host e si avvisa la pagina una volta sola. */
    private fun finish(reason: String) {
        if (released) return
        endReason = reason
        host.webChromeClient?.onHideCustomView()
        // Main non chiama il callback da onHideCustomView
        callback?.onCustomViewHidden()
        if (!released) {
            release()
            onEnded(reason)
        }
    }

    private fun release() {
        if (released) return
        released = true
        ui.removeCallbacks(hideBar)
        player?.release()
        player = null
        playerView?.player = null
        if (active === this) active = null
    }

    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    companion object {
        private const val BAR_MS = 4000L
        private const val SYNC_STEP_MS = 50

        @Volatile
        private var active: NativeVideo? = null

        /** Da chiamare sul thread UI. Se c'è già un canale in onda lo cambia senza richiudere lo schermo intero. */
        fun play(
            host: WebView,
            url: String,
            headers: Map<String, String>,
            onStep: (Int) -> Unit,
            sidebar: (() -> Unit)?,
            onEnded: (String) -> Unit,
        ) {
            val current = active
            if (current != null && current.host === host && !current.released) {
                current.load(url, headers)
                return
            }
            val video = NativeVideo(host, onStep, sidebar, onEnded)
            active = video
            video.show()
            video.load(url, headers)
        }
    }
}
