package com.fcaronte.aabrowser.mediaservice
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.PlaybackStateCompat
import com.fcaronte.aabrowser.R

/** The Android Auto player while a voice command listens (the «In ascolto…» state). */

// Toglie "In ascolto…" e rimette i metadati tenuti da parte. false = non era in ascolto
internal fun CarMediaService.endVoiceOverlay(): Boolean {
    if (!voiceListening) return false
    voiceListening = false
    mMediasessioncompat?.setMetadata(metadataUnderVoice ?: MediaMetadataCompat.Builder().build())
    metadataUnderVoice = null
    return true
}

internal fun CarMediaService.applyVoiceListening(listening: Boolean, text: String?) {
    if (!listening) {
        if (endVoiceOverlay()) updateNotification()
        return
    }
    // Solo in auto: sul telefono l'ascolto si vede già nell'app
    if (!voiceListening && !isInCar()) return
    val starting = !voiceListening
    if (starting) {
        metadataUnderVoice = mMediacontrollercompat?.metadata
        voiceListening = true
    }
    val title = "🎤 " + getString(R.string.voice_listening)
    val subtitle = text?.takeIf { it.isNotBlank() } ?: getString(R.string.voice_command_button)
    mMediasessioncompat?.setMetadata(
        MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, subtitle)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, title)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, subtitle)
            .build()
    )
    // La notifica solo all'inizio: il testo capito cambia più volte al secondo e Android scarta le notifiche
    // troppo fitte (Android Auto legge la sessione, non la notifica)
    if (starting) updateNotification()
}

/** Comando vocale senza nessuna schermata aperta: Android Auto mostra l'avviso, lo stato resta com'è. */
internal fun CarMediaService.showVoiceCommandNeedsApp() {
    val current = mMediacontrollercompat?.playbackState
    val builder = current?.let { PlaybackStateCompat.Builder(it) }
        ?: PlaybackStateCompat.Builder().setState(PlaybackStateCompat.STATE_NONE, 0, 1.0f)
    publishPlaybackState(
        builder.setErrorMessage(PlaybackStateCompat.ERROR_CODE_APP_ERROR, getString(R.string.voice_command_open_app))
            .build()
    )
}
