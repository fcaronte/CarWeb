package com.fcaronte.aabrowser.player

import android.content.Context
import android.os.SystemClock
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.utils.AppLog
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.net.HttpURLConnection
import java.net.URL

/**
 * YouTube (beta): il video a schermo intero del sito passa all'ExoPlayer (NativeVideo). Gli indirizzi dei flussi li ricava
 * NewPipeExtractor (https://github.com/TeamNewPipe/NewPipeExtractor, GPL-3.0), che segue da solo i cambi di YouTube.
 */
internal object YoutubeNative {
    class Streams(
        val videoUrl: String,
        val audioUrl: String?,
        val userAgent: String,
        val siteTrack: String = "",
        val resolvedAtElapsedMs: Long = SystemClock.elapsedRealtime(),
    )

    private const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"
    private const val DEFAULT_MAX_HEIGHT = 1080

    // Livello di qualità del player del sito -> altezza massima
    private fun heightOf(level: String): Int = when (level) {
        "tiny" -> 144; "small" -> 240; "medium" -> 360; "large" -> 480; "hd720" -> 720; "hd1080" -> 1080
        "hd1440" -> 1440; "hd2160" -> 2160; "hd2880", "highres" -> 4320
        else -> DEFAULT_MAX_HEIGHT
    }

    @Volatile
    private var source: String? = null

    @Volatile
    private var initialised = false

    fun script(context: Context): String = source ?: context.assets.open("scripts/youtube-native.js").bufferedReader().use { it.readText() }
        .also { source = it }

    private object Http : Downloader() {
        override fun execute(request: Request): Response {
            val connection = URL(request.url()).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = request.httpMethod()
                connection.connectTimeout = 15_000
                connection.readTimeout = 20_000
                connection.setRequestProperty("User-Agent", DESKTOP_UA)
                request.headers().forEach { (name, values) ->
                    connection.setRequestProperty(name, values.joinToString(","))
                }
                request.dataToSend()?.let {
                    connection.doOutput = true
                    connection.outputStream.use { out -> out.write(it) }
                }
                val code = connection.responseCode
                if (code == 429) throw ReCaptchaException("reCaptcha Challenge requested", request.url())
                val stream = if (code >= 400) connection.errorStream else connection.inputStream
                val body = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                return Response(code, connection.responseMessage, connection.headerFields.filterKeys { it != null }, body, connection.url.toString())
            } finally {
                connection.disconnect()
            }
        }
    }

    /** I flussi di un video (rete: non sul thread UI). Nulla se non si riesce. */
    fun resolve(videoId: String, siteTrack: String = ""): Streams? = try {
        val maxHeight = if (AppSettings.forceMaxYouTubeQuality.value) heightOf(AppSettings.youtubeQuality.value) else DEFAULT_MAX_HEIGHT
        synchronized(this) {
            if (!initialised) {
                val locale = java.util.Locale.getDefault()
                NewPipe.init(Http, org.schabi.newpipe.extractor.localization.Localization(locale.language, locale.country))
                initialised = true
            }
        }
        val info = StreamInfo.getInfo("https://www.youtube.com/watch?v=$videoId")
        val language = java.util.Locale.getDefault().language
        val usable = info.audioStreams.filter { !it.content.isNullOrEmpty() && it.isUrl }
            .filter { it.audioTrackType != org.schabi.newpipe.extractor.stream.AudioTrackType.DESCRIPTIVE }
        // Più tracce (doppiaggi): quella nella lingua dell'app, altrimenti l'originale, come sceglie il sito
        val wanted = try {
            org.json.JSONObject(siteTrack).let { it.optString("id") to it.optString("name") }
        } catch (_: Exception) {
            "" to ""
        }
        AppLog.diagnosticI("YoutubeNative", "site audio track id=${wanted.first} name=${wanted.second}")
        AppLog.i("YoutubeNative", "site track=$wanted tracks=" + usable.map { "${it.audioTrackId}/${it.audioTrackName}/${it.audioLocale}/${it.audioTrackType}" }.distinct())
        // La traccia che il sito sta suonando, se la si riconosce (id, nome o lingua dell'id)
        val chosen = usable.filter { wanted.first.isNotEmpty() && it.audioTrackId == wanted.first }
            .ifEmpty { usable.filter { wanted.second.isNotEmpty() && it.audioTrackName.equals(wanted.second, ignoreCase = true) } }
            .ifEmpty {
                val code = wanted.first.substringBefore('.').substringBefore('-').substringBefore('_').lowercase()
                usable.filter { code.length in 2..3 && it.audioLocale?.language == code }
            }
        val track = chosen.ifEmpty { usable.filter { it.audioLocale?.language == language } }.ifEmpty {
            usable.filter { it.audioTrackType == org.schabi.newpipe.extractor.stream.AudioTrackType.ORIGINAL }
        }.ifEmpty { usable }
        val audio = track.filter { it.format?.suffix == "m4a" }.ifEmpty { track }.maxByOrNull { it.averageBitrate }
        audio?.let {
            AppLog.diagnosticI(
                "YoutubeNative",
                "selected audio id=${it.audioTrackId.orEmpty()} name=${it.audioTrackName.orEmpty()} " +
                    "locale=${it.audioLocale?.toLanguageTag().orEmpty()} type=${it.audioTrackType} " +
                    "codec=${it.codec.orEmpty()} format=${it.format?.suffix.orEmpty()} mime=${it.format?.mimeType.orEmpty()} " +
                    "bitrate=${it.bitrate} averageBitrate=${it.averageBitrate} itag=${it.itag} formatId=${it.formatId}"
            )
        } ?: AppLog.diagnosticI("YoutubeNative", "selected audio none")
        // Senza audio separato serve un flusso completo; H.264 (mp4) si decodifica con l'hardware
        val videos = info.videoOnlyStreams.filter { it.isUrl && it.height <= maxHeight }
            .sortedWith(
                compareByDescending<org.schabi.newpipe.extractor.stream.VideoStream> { it.height }
                    .thenByDescending { it.format?.suffix == "mp4" }
                    .thenByDescending { it.codec?.startsWith("av01") != true }
            )
        val muxed = info.videoStreams.filter { it.isUrl && it.height <= maxHeight }.maxByOrNull { it.height }
        val video = videos.firstOrNull()
        when {
            video != null && audio != null -> {
                logUrlLifetime(video.content, audio.content)
                Streams(video.content, audio.content, userAgentFor(video.content), siteTrack)
            }
            muxed != null -> {
                logUrlLifetime(muxed.content, null)
                Streams(muxed.content, null, userAgentFor(muxed.content), siteTrack)
            }
            else -> null
        }
    } catch (e: Exception) {
        AppLog.i("YoutubeNative", "resolve failed: ${e.javaClass.simpleName}")
        null
    }

    // Alcuni flussi si aprono solo con lo user agent del client che li ha chiesti
    private fun userAgentFor(url: String): String = when {
        "c=IOS" in url -> "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
        "c=ANDROID" in url -> "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip"
        else -> DESKTOP_UA
    }

    private fun logUrlLifetime(videoUrl: String, audioUrl: String?) {
        fun ttl(url: String): Long? =
            Regex("[?&]expire=(\\d+)").find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()
                ?.minus(System.currentTimeMillis() / 1000L)
        AppLog.diagnosticI(
            "YoutubeNative",
            "resolved URL ttlSec video=${ttl(videoUrl) ?: -1} audio=${audioUrl?.let { ttl(it) } ?: -1}"
        )
    }
}
