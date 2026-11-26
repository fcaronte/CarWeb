package com.fcaronte.aabrowser.phone

import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Legge le notifiche del telefono (serve il permesso «accesso alle notifiche», che l'utente dà dalle Impostazioni di Android) per
 * mostrare le conversazioni nella pagina Telefono. Non salva niente su disco e non manda niente fuori dal telefono.
 */
class MessageListener : NotificationListenerService() {
    override fun onListenerConnected() {
        connected = true
        MessageStore.clear()
        activeNotifications?.forEach { MessageStore.onPosted(this, it) }
    }

    override fun onListenerDisconnected() {
        connected = false
        MessageStore.clear()
        // Android lo ricollega da solo; se no, lo si chiede
        runCatching { requestRebind(ComponentName(this, MessageListener::class.java)) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        MessageStore.onPosted(this, sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        MessageStore.remove(sbn.key)
    }

    companion object {
        @Volatile
        var connected = false
            private set
    }
}
