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
        if (PhoneMessagesGate.wanted) activeNotifications?.forEach { MessageStore.onPosted(this, it) }
    }

    override fun onListenerDisconnected() {
        connected = false
        MessageStore.clear()
        // Android lo ricollega da solo; se no, lo si chiede
        runCatching { requestRebind(ComponentName(this, MessageListener::class.java)) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        noteIfCall(sbn)
        // Il componente resta sempre acceso (vedi PhoneMessagesGate): fuori dall'auto si ignora qui, non si spegne il listener
        if (!PhoneMessagesGate.wanted) return
        MessageStore.onPosted(this, sbn)
    }

    /** La notifica di una chiamata (app telefono): il titolo è chi chiama, per la scheda sull'auto. */
    private fun noteIfCall(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val notification = sbn.notification ?: return
        if (notification.category != android.app.Notification.CATEGORY_CALL) return
        val title = notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString() ?: return
        PhoneCalls.noteCallNotification(title)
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
