// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.phone

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.settings.AppLocale
import com.fcaronte.aabrowser.utils.DiagnosticLog

/**
 * Un messaggio ripubblicato come notifica di CarWeb fatta come Android Auto la vuole (conversazione con «rispondi» e «segna come
 * letto»): l'auto la mostra sopra qualsiasi app, la legge e si risponde a voce; la risposta va all'app originale. Solo con
 * l'auto collegata (lo decide [CarAlerts]). Sul telefono è silenziosa e si cancella da sola: quando l'originale sparisce,
 * quando si risponde o si segna letta, quando l'auto si stacca, e comunque dopo [TIMEOUT_MS].
 */
object CarMessageNotification {
    private const val TAG = "CarAlerts"
    private const val CHANNEL = "car_messages"
    private const val NOTIFICATION_TAG = "car_message"
    private const val TIMEOUT_MS = 30 * 60_000L
    const val ACTION_REPLY = "com.fcaronte.aabrowser.CAR_MESSAGE_REPLY"
    const val ACTION_READ = "com.fcaronte.aabrowser.CAR_MESSAGE_READ"
    const val EXTRA_CONVERSATION = "conversation"
    const val EXTRA_KEY = "key"
    const val REPLY_TEXT = "car_reply"

    /** [key]: la chiave della notifica originale; [conversationId]: la conversazione a cui rispondere. */
    fun post(context: Context, conversationId: String, key: String, title: String, text: String, time: Long) {
        val app = AppLocale.wrap(context)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) {
            DiagnosticLog.w(TAG, "car notification not posted: CarWeb notifications are off on the phone")
            return
        }
        createChannel(context)
        val id = key.hashCode()
        val sender = Person.Builder().setName(title).setKey(conversationId).build()
        val style = NotificationCompat.MessagingStyle(Person.Builder().setName(app.getString(R.string.phone_car_me)).setKey("me").build())
            .addMessage(text.ifBlank { app.getString(R.string.phone_car_hidden) }, time, sender)

        fun intent(action: String) = Intent(context, CarMessageReceiver::class.java)
            .setAction(action)
            .putExtra(EXTRA_CONVERSATION, conversationId)
            .putExtra(EXTRA_KEY, key)

        // La risposta di Android Auto scrive il testo nell'intent: deve poterlo modificare
        val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val reply = NotificationCompat.Action.Builder(
            R.drawable.ic_notification_car, app.getString(R.string.phone_car_reply),
            PendingIntent.getBroadcast(context, id, intent(ACTION_REPLY), PendingIntent.FLAG_UPDATE_CURRENT or mutable)
        )
            .addRemoteInput(RemoteInput.Builder(REPLY_TEXT).setLabel(app.getString(R.string.phone_car_reply)).build())
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .build()
        val read = NotificationCompat.Action.Builder(
            R.drawable.ic_notification_car, app.getString(R.string.phone_car_read),
            PendingIntent.getBroadcast(context, id, intent(ACTION_READ), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        )
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()

        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification_car)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setStyle(style)
            .addAction(reply)
            .addInvisibleAction(read)
            .setAutoCancel(true)
            .setTimeoutAfter(TIMEOUT_MS)
            .build()
        runCatching { manager.notify(NOTIFICATION_TAG, id, notification) }
            .onSuccess { DiagnosticLog.i(TAG, "car notification posted") }
            .onFailure { DiagnosticLog.w(TAG, "car notification not posted: ${it.javaClass.simpleName}") }
    }

    /**
     * La categoria «Messaggi in auto» delle notifiche di CarWeb: si crea appena si sceglie questo modo (e all'avvio, se è
     * scelto), così si trova nelle impostazioni di Android prima del primo messaggio. Importanza alta perché Android Auto la
     * mostri subito; senza suono né vibrazione sul telefono (in auto suona lui).
     */
    fun createChannel(context: Context) {
        val name = AppLocale.wrap(context).getString(R.string.phone_car_channel)
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        )
    }

    /** L'originale è sparita (letta, cancellata) o la nostra è stata usata. */
    fun remove(context: Context, key: String) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_TAG, key.hashCode()) }
    }

    /** Fuori dall'auto non ne resta nessuna (anche quelle di prima di un riavvio dell'app). */
    fun clearAll(context: Context) {
        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.activeNotifications.filter { it.tag == NOTIFICATION_TAG }.forEach { manager.cancel(NOTIFICATION_TAG, it.id) }
        }
    }
}

/** «Rispondi» e «segna come letto» della notifica in auto: passano all'app originale, e la nostra si toglie. */
class CarMessageReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra(CarMessageNotification.EXTRA_KEY) ?: return
        val conversation = intent.getStringExtra(CarMessageNotification.EXTRA_CONVERSATION)?.let(MessageStore::find)
        if (intent.action == CarMessageNotification.ACTION_REPLY) {
            val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(CarMessageNotification.REPLY_TEXT)?.toString()
            val sent = conversation != null && !text.isNullOrBlank() && MessageStore.sendReply(context, conversation, text)
            DiagnosticLog.i("CarAlerts", "reply from the car: sent=$sent")
        }
        conversation?.let { MessageStore.markAsRead(context, it) }
        CarMessageNotification.remove(context, key)
    }
}
