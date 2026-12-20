// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.mediaservice

import android.graphics.Bitmap
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.graphics.drawable.toBitmap
import com.fcaronte.aabrowser.R

/**
 * Il player di Android Auto (e la notifica) per un'app del telefono che suona sullo schermo dell'auto senza averne uno suo
 * (AppAudioFocus): nome e icona dell'app, pausa e play. Intanto quello che arriva dalle pagine e dal meteo si tiene da parte
 * e torna alla fine.
 */
internal class AppOnPlayer(
    val packageName: String,
    var metadataUnder: MediaMetadataCompat?,
    var stateUnder: PlaybackStateCompat?,
    val onPlayPause: (Boolean) -> Unit,
    // Senza il focus preso da noi: se una pagina si mette a suonare la scheda le lascia il posto
    val yieldsToPage: Boolean,
)

internal fun CarMediaService.showApp(packageName: String, yieldsToPage: Boolean, onPlayPause: (Boolean) -> Unit) {
    if (!settingsPreferences.getBoolean("media_player_enabled", true)) return
    // Dopo un'installazione il servizio è solo agganciato, non avviato come servizio in primo piano: senza questo la notifica non usciva (utente, 20/12/2026)
    CarMediaService.startServiceIfEnabled(this)
    val previous = appOnPlayer
    val metadataUnder = if (previous != null) previous.metadataUnder
    else if (voiceListening) metadataUnderVoice else mMediacontrollercompat?.metadata
    val stateUnder = if (previous != null) previous.stateUnder else mMediacontrollercompat?.playbackState
    appOnPlayer = AppOnPlayer(packageName, metadataUnder, stateUnder, onPlayPause, yieldsToPage)

    var label = getString(R.string.app_name)
    var icon: Bitmap? = null
    runCatching {
        val info = packageManager.getApplicationInfo(packageName, 0)
        label = packageManager.getApplicationLabel(info).toString()
        icon = packageManager.getApplicationIcon(info).toBitmap(256, 256)
    }
    val subtitle = getString(R.string.vapp_playing)
    val metadata = MediaMetadataCompat.Builder()
        .putString(MediaMetadataCompat.METADATA_KEY_TITLE, label)
        .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, subtitle)
        .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, label)
        .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, subtitle)
        .apply {
            icon?.let {
                putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it)
                putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, it)
            }
        }
        .build()
    if (voiceListening) metadataUnderVoice = metadata else mMediasessioncompat?.setMetadata(metadata)
    mMediasessioncompat?.isActive = true
    if (!androidAutoAskedInCar && isInCar()) {
        // Android Auto non ha mai chiesto il player da quando l'auto è collegata: si prova a rifargli vedere la sessione
        com.fcaronte.aabrowser.utils.DiagnosticLog.i(CarMediaService.TAG, "player: Android Auto has not asked in the car: nudging the session")
        mMediasessioncompat?.isActive = false
        mMediasessioncompat?.isActive = true
        notifyChildrenChanged("root")
    }
    showAppState(true)
}

internal fun CarMediaService.showAppState(playing: Boolean) {
    if (appOnPlayer == null) return
    mMediasessioncompat?.setPlaybackState(
        PlaybackStateCompat.Builder()
            .setActions(0L)
            .setState(
                if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1.0f
            )
            .build()
    )
    updateNotification()
    // Com'è la sessione dopo aver messo la scheda (nel registro del 20/12 la notifica mancava solo al primo avvio dopo un'installazione)
    com.fcaronte.aabrowser.utils.DiagnosticLog.i(
        CarMediaService.TAG,
        "player: app card set: state=${mMediacontrollercompat?.playbackState?.state} active=${mMediasessioncompat?.isActive} " +
            "notification=${playerNotification() != null} inCar=${isInCar()} voice=$voiceListening"
    )
}

internal fun CarMediaService.hideApp() {
    val app = appOnPlayer ?: return
    appOnPlayer = null
    setSessionMetadata(app.metadataUnder ?: MediaMetadataCompat.Builder().build())
    publishPlaybackState(app.stateUnder ?: PlaybackStateCompat.Builder().setState(PlaybackStateCompat.STATE_NONE, 0, 1.0f).build())
    updateNotification()
}
