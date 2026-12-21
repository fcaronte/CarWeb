// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import aap_protobuf.service.mediaplayback.message.MediaPlaybackMetadataOuterClass.MediaPlaybackMetadata
import aap_protobuf.service.mediaplayback.message.MediaPlaybackStatusOuterClass.MediaPlaybackStatus
import com.google.protobuf.ByteString
import net.prototux.aare.aap.channels.MediaPlaybackChannel
import java.io.ByteArrayOutputStream

/**
 * Dice all'autoradio cosa suona sul telefono (titolo, artista, copertina, in riproduzione o in pausa) sul canale «playback»
 * che l'autoradio dichiara per i suoi riquadri e il quadro strumenti (richiesta dell'utente, 21/12/2026). Le stesse sessioni
 * multimediali della barra «in riproduzione» della home; serve l'accesso alle notifiche. I titoli non vanno nel registro.
 */
internal class DirectNowPlaying(private val context: Context, private val channel: MediaPlaybackChannel) {
    private val main = Handler(Looper.getMainLooper())
    private var stopped = false
    private var lastKey: String? = null
    private val listener: (com.fcaronte.aabrowser.ui.NowPlaying.Info?) -> Unit = { info -> send(info) }

    fun start() {
        main.post {
            if (stopped) return@post
            com.fcaronte.aabrowser.ui.NowPlaying.listeners.add(listener)
            com.fcaronte.aabrowser.ui.NowPlaying.start(context)
            com.fcaronte.aabrowser.ui.NowPlaying.recompute()
            send(com.fcaronte.aabrowser.ui.NowPlaying.info.value)
        }
    }

    fun stop() {
        stopped = true
        main.post {
            com.fcaronte.aabrowser.ui.NowPlaying.listeners.remove(listener)
            com.fcaronte.aabrowser.ui.NowPlaying.stop()
        }
    }

    private fun send(info: com.fcaronte.aabrowser.ui.NowPlaying.Info?) {
        if (stopped) return
        val key = info?.let { "${it.title}|${it.artist}|${it.playing}|${it.app}" } ?: ""
        if (key == lastKey) return
        lastKey = key
        try {
            if (info == null) {
                channel.status(MediaPlaybackStatus.newBuilder().setState(MediaPlaybackStatus.State.STOPPED).build())
                Log.i(TAG, "playback info: nothing playing")
                return
            }
            val meta = MediaPlaybackMetadata.newBuilder().setSong(info.title).setArtist(info.artist)
            jpeg(info.art)?.let { meta.setAlbumArt(ByteString.copyFrom(it)) }
            channel.metadata(meta.build())
            channel.status(
                MediaPlaybackStatus.newBuilder()
                    .setState(if (info.playing) MediaPlaybackStatus.State.PLAYING else MediaPlaybackStatus.State.PAUSED)
                    .setMediaSource(info.app)
                    .build()
            )
            Log.i(TAG, "playback info sent to the car (playing=${info.playing}, art=${info.art != null})")
        } catch (error: Throwable) {
            Log.w(TAG, "playback info failed: ${error.javaClass.simpleName}")
        }
    }

    // Una copertina piccola: l'autoradio la mostra in un riquadro, e un file grande rallenterebbe il canale
    private fun jpeg(art: Bitmap?): ByteArray? {
        art ?: return null
        return runCatching {
            val side = 256
            val scaled = if (art.width > side || art.height > side) {
                val scale = side.toFloat() / maxOf(art.width, art.height)
                Bitmap.createScaledBitmap(art, (art.width * scale).toInt().coerceAtLeast(1), (art.height * scale).toInt().coerceAtLeast(1), true)
            } else art
            ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        }.getOrNull()
    }

    private companion object {
        const val TAG = "DirectNowPlaying"
    }
}
