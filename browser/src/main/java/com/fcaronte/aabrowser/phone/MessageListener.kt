package com.fcaronte.aabrowser.phone

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.fcaronte.aabrowser.utils.DiagnosticLog

/**
 * Legge le notifiche del telefono (serve il permesso «accesso alle notifiche», che l'utente dà dalle Impostazioni di Android) per
 * mostrare le conversazioni nella pagina Telefono. Non salva niente su disco e non manda niente fuori dal telefono.
 */
class MessageListener : NotificationListenerService() {
    override fun onListenerConnected() {
        instance = this
        DiagnosticLog.i(TAG, "notification listener connected")
        MessageStore.clear()
        if (PhoneMessagesGate.wanted) readActive()
        PhoneMessagesGate.listenerChanged()
    }

    override fun onListenerDisconnected() {
        instance = null
        DiagnosticLog.i(TAG, "notification listener disconnected")
        MessageStore.clear()
        // Lo scollegamento può essere voluto (fuori dall'auto): se serve ancora, lo richiede il gate
        PhoneMessagesGate.listenerChanged()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** Le notifiche già nella tendina: i messaggi arrivati mentre non si ascoltava e una chiamata in corso. */
    fun readActive() {
        runCatching {
            activeNotifications?.forEach {
                noteIfCall(it)
                MessageStore.onPosted(this, it)
            }
        }.onFailure { DiagnosticLog.w(TAG, "cannot read the active notifications: ${it.javaClass.simpleName}") }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        noteIfCall(sbn)
        // Fuori dall'auto, nell'attesa prima dello scollegamento (vedi PhoneMessagesGate), si ignora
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
        CarMessageNotification.remove(this, sbn.key)
    }

    companion object {
        private const val TAG = "PhoneGate"

        /** Il servizio collegato adesso, null se scollegato. */
        @Volatile
        var instance: MessageListener? = null
            private set

        val connected: Boolean get() = instance != null
    }
}
