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
        // La navigazione già in corso quando l'ascolto si collega (si scollega fuori dall'auto): la sua notifica non arriva più
        // come «nuova» finché Maps non la aggiorna
        runCatching { activeNotifications?.forEach { runCatching { probeNavigation(it) }; runCatching { NavCard.onPosted(this, it) } } }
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

    private val lastNavProbe = HashMap<String, Long>()

    /**
     * Solo diagnosi (21/12/2026, idea di una scheda con la svolta di Maps sopra il video): che campi mette nella notifica un'app
     * di navigazione (Maps, Waze) per poterla leggere. Mai testi, nomi di pacchetti o titoli: solo quali campi ci sono e la lunghezza.
     */
    private fun probeNavigation(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        val known = sbn.packageName == "com.google.android.apps.maps" || sbn.packageName == "com.waze"
        if (n.category != android.app.Notification.CATEGORY_NAVIGATION && !known) return
        val now = android.os.SystemClock.elapsedRealtime()
        // Una riga ogni 20 s per ogni app (il pacchetto serve solo come chiave in memoria, non va nel registro)
        if (now - (lastNavProbe[sbn.packageName] ?: 0L) < 20_000L) return
        lastNavProbe[sbn.packageName] = now
        val e = n.extras
        val title = e.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = e.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString().orEmpty()
        val sub = e.getCharSequence(android.app.Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val info = e.getCharSequence(android.app.Notification.EXTRA_INFO_TEXT)?.toString().orEmpty()
        val big = e.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val critical = e.getCharSequence("android.shortCriticalText")?.toString().orEmpty()
        val lines = e.getCharSequenceArray(android.app.Notification.EXTRA_TEXT_LINES)?.map { it.toString() }.orEmpty()
        DiagnosticLog.i(
            "NavNotification",
            "navigation notification: category=${n.category} ongoing=${sbn.isOngoing} titleLen=${title.length} titleHasDigit=${title.any { it.isDigit() }} " +
                "infoLen=${info.length}/${info.any { it.isDigit() }} bigLen=${big.length}/${big.any { it.isDigit() }} criticalLen=${critical.length}/${critical.any { it.isDigit() }} " +
                "lines=${lines.size}/${lines.any { l -> l.any { it.isDigit() } }} customView=${n.contentView != null} bigView=${n.bigContentView != null} " +
                "textLen=${text.length} textHasDigit=${text.any { it.isDigit() }} subLen=${sub.length} largeIcon=${n.getLargeIcon() != null} " +
                "pictureExtra=${e.containsKey(android.app.Notification.EXTRA_PICTURE)} chronometer=${e.getBoolean(android.app.Notification.EXTRA_SHOW_CHRONOMETER)} " +
                "actions=${n.actions?.size ?: 0} keys=${e.keySet().map { it.substringAfterLast('.') }.sorted()} " +
                // Con Maps avviato dall'auto la notifica è «promossa» (primaryInfo, secondaryInfo…): per ogni testo chiave:lunghezza/cifre
                "texts=${e.keySet().sorted().mapNotNull { k -> (e.get(k) as? CharSequence)?.let { v -> "${k.substringAfterLast('.')}:${v.length}/${v.any { it.isDigit() }}" } }}"
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        runCatching { probeNavigation(sbn) }
        runCatching { NavCard.onPosted(this, sbn) }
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
        NavCard.onRemoved(sbn)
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
