package com.fcaronte.aabrowser.mediaservice
import android.app.Service
import androidx.core.app.ServiceCompat
import com.fcaronte.aabrowser.mediaservice.CarMediaService.Companion.NOTIFICATION_ID
import com.fcaronte.aabrowser.mediaservice.CarMediaService.Companion.TAG
import android.app.Notification
import android.content.pm.ServiceInfo
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.PlaybackStateCompat
import com.fcaronte.aabrowser.utils.AppLog

/** The player notification of the media service. */

// Notifica del player; null se non c'è niente da mostrare (nessuna pagina col player e niente meteo)
internal fun CarMediaService.playerNotification(): Notification? {
    val state = mMediacontrollercompat?.playbackState?.state ?: PlaybackStateCompat.STATE_NONE
    if (state == PlaybackStateCompat.STATE_NONE || state == PlaybackStateCompat.STATE_STOPPED) return null
    if (mCarmedianotificationmanager == null || mMediacontrollercompat == null) return null
    return mCarmedianotificationmanager!!.getNotification(
        mMediacontrollercompat!!.metadata,
        mMediacontrollercompat?.playbackState,
        sessionToken
    )
}

internal fun CarMediaService.updateNotification() {
    val notification = playerNotification()
    val currentTitle = mMediacontrollercompat?.metadata?.getString(MediaMetadataCompat.METADATA_KEY_TITLE)
    val currentState = mMediacontrollercompat?.playbackState?.state
    AppLog.d(TAG, "updateNotification: state=$currentState, title='$currentTitle'")
    if (notification == null) {
        removeNotification()
        return
    }
    // startForeground pubblica già la notifica: pubblicarla due volte raddoppiava gli invii, e oltre circa
    // cinque al secondo Android li scarta
    if (!startForegroundWith(notification)) mCarmedianotificationmanager?.notify(notification)
}

internal fun CarMediaService.startForegroundWith(notification: Notification): Boolean {
    return try {
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        true
    } catch (e: Exception) {
        AppLog.e(TAG, "Error in startForeground: ${e.message}", e)
        com.fcaronte.aabrowser.utils.DiagnosticLog.w(TAG, "player: startForeground refused (${e.javaClass.simpleName})")
        false
    }
}

// La notifica del servizio in primo piano si toglie con stopForeground: cancel() da solo la lascia
internal fun CarMediaService.removeNotification() {
    try {
        stopForeground(Service.STOP_FOREGROUND_REMOVE)
    } catch (_: Exception) {}
    mCarmedianotificationmanager?.cancel()
}
