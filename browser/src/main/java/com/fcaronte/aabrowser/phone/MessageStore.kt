package com.fcaronte.aabrowser.phone

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import java.security.MessageDigest

/**
 * Le conversazioni delle app di messaggi, dalle notifiche (servizio [MessageListener]): chi scrive, gli ultimi messaggi e l'azione
 * «rispondi» che l'app ha messo nella notifica. Solo in memoria: il testo dei messaggi non si salva su disco e non va mai nel
 * registro. Chiamate da più thread: tutto sincronizzato.
 */
object MessageStore {
    private const val FRESH_MS = 20_000L

    class Msg(val sender: String, val text: String, val time: Long, val fromMe: Boolean) {
        /** Un vocale (WhatsApp lo scrive nella notifica con il microfono 🎤 e la durata). */
        val isVoice: Boolean get() = !fromMe && isVoiceText(text)
    }

    /**
     * Il testo di un messaggio come lo dice la voce: senza emoji (la sintesi leggeva «microfono») e un vocale come «messaggio
     * vocale di 12 secondi».
     */
    fun spoken(context: Context, message: Msg): String {
        val app = com.fcaronte.aabrowser.settings.AppLocale.wrap(context)
        if (message.isVoice) {
            val match = Regex("\\((\\d{1,2}):(\\d{2})\\)").find(message.text)
            val seconds = match?.let { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }
            return if (seconds != null && seconds > 0) {
                app.resources.getQuantityString(com.fcaronte.aabrowser.R.plurals.phone_say_voice_seconds, seconds, seconds)
            } else app.getString(com.fcaronte.aabrowser.R.string.phone_say_voice_plain)
        }
        return message.text.replace(Regex("[\\p{So}\\p{Cs}\\p{Cf}\\uFE0F]"), "").replace(Regex("\\s+"), " ").trim()
    }

    // WhatsApp mette segni invisibili (direzione del testo, U+200E…) prima del 🎤: si tolgono prima di guardare. Un vocale ha il
    // microfono (🎤 🎙 🎧) all'inizio, oppure, scritto a parole, «vocale / voice / …» seguito dalla durata (0:12)
    internal fun isVoiceText(text: String): Boolean {
        val clean = text.filter { it.isLetterOrDigit() || it.isSurrogate() || it in ".,:;()-+ " }.trimStart()
        if (clean.startsWith("\uD83C\uDFA4") || clean.startsWith("\uD83C\uDFA7") || clean.startsWith("\uD83C\uDF99")) return true
        val duration = Regex("\\(\\d{1,2}:\\d{2}(:\\d{2})?\\)\\s*$").containsMatchIn(clean)
        val words = Regex("(?i)(vocal|voice|vocale|audio|sprachnachricht|mensaje de voz|message vocal|mensagem de voz|голос|hangüzenet|رسالة صوتية|वॉइस|语音)")
        return duration && words.containsMatchIn(clean) && !clean.startsWith("\uD83D")
    }

    class Conversation(
        val id: String,
        val key: String,
        val app: String,
        val appLabel: String,
        var title: String,
        var messages: List<Msg>,
        var time: Long,
        var reply: Notification.Action?,
        var markRead: Notification.Action?,
    ) {
        val canReply: Boolean get() = reply != null

        /** WhatsApp (anche Business): i suoi vocali si possono ascoltare. */
        val isWhatsApp: Boolean get() = app == "com.whatsapp" || app == "com.whatsapp.w4b"

        /** L'ultimo messaggio è un vocale di WhatsApp: si può ascoltare (serve Shizuku per leggere il file). */
        val hasVoiceNote: Boolean
            get() = (app == "com.whatsapp" || app == "com.whatsapp.w4b") && messages.lastOrNull()?.isVoice == true
    }

    private const val MAX_CONVERSATIONS = 40
    private const val MAX_MESSAGES = 20

    private val conversations = LinkedHashMap<String, Conversation>()
    private val listeners = mutableListOf<() -> Unit>()

    @Synchronized
    fun list(): List<Conversation> = conversations.values.sortedByDescending { it.time }

    @Synchronized
    fun find(id: String): Conversation? = conversations.values.firstOrNull { it.id == id }

    @Synchronized
    fun clear() {
        conversations.clear()
    }

    @Synchronized
    fun remove(key: String) {
        conversations.remove(key)
    }

    /** Un messaggio arrivato adesso, per il riquadro sullo schermo dell'auto (si toglie da solo dopo qualche secondo). */
    class Banner(val title: String, val text: String, val id: String, val time: Long, val handledByAndroidAuto: Boolean = false)

    val banner = androidx.compose.runtime.mutableStateOf<Banner?>(null)

    /** Un messaggio finto per provare la pagina, il riquadro e la lettura senza un messaggio vero (Impostazioni > Prova). */
    fun injectTest(title: String, text: String, app: String = "com.whatsapp") {
        val now = System.currentTimeMillis()
        val conversation = Conversation(
            id = "test", key = "test", app = app, appLabel = "WhatsApp", title = title,
            messages = listOf(Msg(title, text, now, fromMe = false)), time = now, reply = null, markRead = null,
        )
        synchronized(this) { conversations["test"] = conversation }
        listeners.toList().forEach { it() }
        val hide = com.fcaronte.aabrowser.settings.AppSettings.phoneHideText.value
        banner.value = Banner(title, if (hide) "" else text, conversation.id, now)
    }

    @Synchronized
    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    /** Una notifica nuova o aggiornata: se è un messaggio entra tra le conversazioni, altrimenti si ignora. */
    fun onPosted(context: Context, sbn: StatusBarNotification) {
        val conversation = parse(context, sbn) ?: return
        var isNew = false
        synchronized(this) {
            val before = conversations[sbn.key]
            isNew = before == null || before.messages.last().time < conversation.messages.last().time
            conversations[sbn.key] = conversation
            while (conversations.size > MAX_CONVERSATIONS) {
                val oldest = conversations.values.minByOrNull { it.time } ?: break
                conversations.remove(oldest.key)
            }
        }
        listeners.toList().forEach { it() }
        // Lettura a voce dei messaggi appena arrivati (opzione, spenta di serie): solo se la notifica ha un messaggio nuovo
        // Solo i messaggi di adesso: all'avvio il servizio rilegge le notifiche già presenti (anche di messaggi letti da tempo) e
        // non devono comparire come nuovi né essere letti a voce
        val fresh = System.currentTimeMillis() - sbn.postTime < FRESH_MS
        if (isNew && fresh) {
            val last = conversation.messages.last()
            if (!last.fromMe) PhoneVoice.autoRead(context, conversation)
            // Solo la forma del testo (mai il contenuto): serve a capire come WhatsApp scrive i vocali
            android.util.Log.i(
                "MessageStore",
                "new message: len=${last.text.length} prefix=${last.text.take(3).map { if (it.isLetterOrDigit()) "x" else "U+%04X".format(it.code) }} voice=${last.isVoice}"
            )
            if (!last.fromMe) {
                val hide = com.fcaronte.aabrowser.settings.AppSettings.phoneHideText.value
                val text = if (hide) "" else last.text
                val native = handledByAndroidAuto(context, sbn)
                banner.value = Banner(conversation.title, text, conversation.id, System.currentTimeMillis(), native)
                CarAlerts.onMessage(context, conversation.id, conversation.key, conversation.title, text, native)
            }
        }
    }

    /**
     * Android Auto questo messaggio lo mostra già: l'app si dichiara per l'auto, oppure la notifica è fatta come l'auto la
     * vuole (conversazione con «rispondi» e «segna come letto», o l'estensione per l'auto).
     */
    private fun handledByAndroidAuto(context: Context, sbn: StatusBarNotification): Boolean {
        val declared = runCatching {
            context.packageManager.getApplicationInfo(sbn.packageName, android.content.pm.PackageManager.GET_META_DATA)
                .metaData?.containsKey("com.google.android.gms.car.application") == true
        }.getOrDefault(false)
        if (declared) return true
        val notification = sbn.notification ?: return false
        @Suppress("DEPRECATION")
        if (NotificationCompat.CarExtender(notification).unreadConversation != null) return true
        if (NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification) == null) return false
        val meanings = (0 until NotificationCompat.getActionCount(notification)).mapNotNull { NotificationCompat.getAction(notification, it)?.semanticAction } +
            NotificationCompat.getInvisibleActions(notification).map { it.semanticAction }
        return Notification.Action.SEMANTIC_ACTION_REPLY in meanings && Notification.Action.SEMANTIC_ACTION_MARK_AS_READ in meanings
    }

    // Una notifica normale: non fissa, e non una chiamata, un lettore, un avanzamento o un servizio in corso
    private fun isOrdinary(notification: Notification): Boolean =
        notification.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) == 0 &&
            notification.category !in setOf(
                Notification.CATEGORY_CALL, Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_PROGRESS,
                Notification.CATEGORY_SERVICE, Notification.CATEGORY_NAVIGATION,
            )

    /** Un'app spenta dalle Impostazioni: le sue conversazioni spariscono subito. */
    fun removeApp(app: String) {
        synchronized(this) { conversations.values.removeAll { it.app == app } }
        listeners.toList().forEach { it() }
    }

    private fun parse(context: Context, sbn: StatusBarNotification): Conversation? {
        if (sbn.packageName == context.packageName) return null
        // Solo le app scelte (MessageApps)
        if (!MessageApps.accepts(context, sbn.packageName)) return null
        val notification = sbn.notification ?: return null
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        val isMessage = notification.category == Notification.CATEGORY_MESSAGE || style != null
        if (!isMessage && !(MessageApps.isAdded(context, sbn.packageName) && isOrdinary(notification))) return null

        val extras = notification.extras
        val messages = if (style != null) {
            val me = style.user
            style.messages.takeLast(MAX_MESSAGES).mapNotNull { message ->
                val text = message.text?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val name = message.person?.name?.toString().orEmpty()
                // Dopo una risposta l'app aggiorna la notifica con il messaggio dell'utente (la persona è quella del suo stile):
                // non è un messaggio arrivato, né da leggere a voce né da mostrare nel riquadro
                val key = message.person?.key
                val mine = (key != null && key == me.key) ||
                    (name.isNotBlank() && name == me.name?.toString().orEmpty())
                Msg(name, text, message.timestamp, fromMe = mine)
            }
        } else {
            val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()
            if (text.isNullOrBlank()) emptyList()
            else listOf(Msg(extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(), text, sbn.postTime, fromMe = false))
        }
        if (messages.isEmpty()) return null

        val title = style?.conversationTitle?.toString()?.takeIf { it.isNotBlank() }
            ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.takeIf { it.isNotBlank() }
            ?: messages.last().sender
        val label = try {
            context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        } catch (_: Exception) {
            sbn.packageName
        }
        val actions = notification.actions.orEmpty()
        // Il significato del tasto passa da NotificationCompat: l'azione di sistema lo ha solo da Android 9
        fun meaning(action: Notification.Action) = NotificationCompat.getAction(notification, actions.indexOf(action))?.semanticAction
        val reply = actions.firstOrNull { meaning(it) == Notification.Action.SEMANTIC_ACTION_REPLY && !it.remoteInputs.isNullOrEmpty() }
            ?: actions.firstOrNull { action -> action.remoteInputs?.any { it.allowFreeFormInput } == true }
        val markRead = actions.firstOrNull { meaning(it) == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ }
        return Conversation(
            id = idOf(sbn.key), key = sbn.key, app = sbn.packageName, appLabel = label, title = title,
            messages = messages, time = sbn.postTime, reply = reply, markRead = markRead,
        )
    }

    /** Manda [text] come risposta con l'azione della notifica (la stessa del tasto «Rispondi» di Android). Vero se partita. */
    fun sendReply(context: Context, conversation: Conversation, text: String): Boolean {
        val action = conversation.reply ?: return false
        val inputs = action.remoteInputs ?: return false
        val input = inputs.firstOrNull { it.allowFreeFormInput } ?: inputs.first()
        return try {
            val intent = Intent()
            val results = Bundle().apply { putCharSequence(input.resultKey, text) }
            RemoteInput.addResultsToIntent(inputs, intent, results)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) RemoteInput.setResultsSource(intent, RemoteInput.SOURCE_FREE_FORM_INPUT)
            action.actionIntent.send(context, 0, intent)
            true
        } catch (_: PendingIntent.CanceledException) {
            false
        }
    }

    /** «Segna come letto» dell'app, se l'ha messo nella notifica. */
    fun markAsRead(context: Context, conversation: Conversation) {
        val action = conversation.markRead ?: return
        try {
            action.actionIntent.send(context, 0, Intent())
        } catch (_: PendingIntent.CanceledException) {
        }
    }

    /** Un id che la pagina può usare senza conoscere la chiave della notifica né il nome dell'app. */
    private fun idOf(key: String): String =
        MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
}
