package com.fcaronte.aabrowser.phone

import android.content.Context
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.direct.DirectState
import com.fcaronte.aabrowser.settings.AppLocale
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.voice.VoiceCommands.PhoneAction
import java.text.Normalizer

/**
 * I comandi vocali del telefono: rispondere, rifiutare, chiamare, leggere e rispondere ai messaggi. Risponde a voce (la sintesi di
 * Android) e, dove serve, ascolta una conferma («sì, invia» o «annulla»): la conferma a voce si può spegnere nelle Impostazioni, e
 * comunque la risposta resta sulla pagina come bozza, da inviare anche con un tocco. Niente parte da solo se non è stato detto o
 * confermato. Il testo dei messaggi e i nomi non vanno nel registro. Dal thread principale.
 */
object PhoneVoice {
    /** La domanda di conferma sullo schermo dell'auto (scheda con Sì e No, anche a tocco). null = nessuna. */
    class Dialog(val question: String, val listening: Boolean)

    val dialog = androidx.compose.runtime.mutableStateOf<Dialog?>(null)
    private var pendingAnswer: ((Boolean) -> Unit)? = null

    /** Risposta a tocco (Sì o No) sulla scheda: ferma l'ascolto e vale come detta a voce. */
    fun answerByTap(yes: Boolean) {
        val callback = pendingAnswer ?: return
        pendingAnswer = null
        Dictation.cancel()
        dialog.value = null
        callback(yes)
    }

    /** Una domanda finta per provare la scheda con Sì e No (Impostazioni > Prova): un tocco la chiude. */
    fun testDialog(question: String) {
        pendingAnswer = { }
        dialog.value = Dialog(question, listening = true)
    }

    /** La domanda si vede subito (mentre la voce la dice), prima ancora di ascoltare. */
    private fun ask(question: String) {
        dialog.value = Dialog(question, listening = false)
    }

    /** La risposta dettata, in attesa di essere inviata (la pagina la mostra nel campo di risposta). */
    class Draft(val id: String, val title: String, val text: String)

    @Volatile
    var draft: Draft? = null
        private set

    fun clearDraft() {
        draft = null
    }

    fun run(context: Context, action: PhoneAction, who: String, openPage: () -> Unit) {
        val app = context.applicationContext
        val strings = AppLocale.wrap(app)
        // Telefono e messaggi: con la modalità diretta o con l'interruttore «anche con Android Auto»; altrimenti Android Auto fa da sé
        if (!AppSettings.phoneAvailable()) return
        when (action) {
            PhoneAction.ANSWER -> if (!PhoneCalls.answer(app)) say(app, strings.getString(R.string.phone_say_no_permission))
            PhoneAction.HANGUP -> if (!PhoneCalls.hangUp(app)) say(app, strings.getString(R.string.phone_say_no_permission))
            PhoneAction.CALL -> call(app, strings, who, openPage)
            PhoneAction.READ -> read(app, strings, MessageStore.list().firstOrNull(), openPage)
            PhoneAction.READ_FROM -> read(app, strings, findConversation(who), openPage, who)
            PhoneAction.REPLY -> reply(app, strings, who, openPage)
            PhoneAction.VOICE_NOTE -> voiceNote(app, strings, who, openPage)
        }
    }

    // ------------------------------------------------------------------ chiamare

    private fun call(app: Context, strings: Context, who: String, openPage: () -> Unit) {
        val digits = who.filter { it.isDigit() || it == '+' }
        val isNumber = digits.length >= 3 && digits.length >= who.count { !it.isWhitespace() } - 2
        val contact = if (isNumber) null else PhoneCalls.contacts(app, who, 5).firstOrNull()
        val number = if (isNumber) digits else contact?.number
        val name = if (isNumber) who else contact?.name
        if (number == null || name == null) {
            say(app, strings.getString(R.string.phone_say_not_found, who))
            return
        }
        if (!AppSettings.phoneVoiceConfirm.value) {
            if (!PhoneCalls.call(app, number)) say(app, strings.getString(R.string.phone_say_no_permission))
            return
        }
        val question = strings.getString(R.string.phone_say_calling, name)
        ask(question)
        say(app, question) {
            confirm(app) { yes ->
                if (yes) {
                    if (!PhoneCalls.call(app, number)) say(app, strings.getString(R.string.phone_say_no_permission))
                } else {
                    say(app, strings.getString(R.string.phone_say_cancelled))
                }
            }
        }
    }

    // ------------------------------------------------------------------ vocali

    private fun voiceNote(app: Context, strings: Context, who: String, openPage: () -> Unit) {
        val conversation = if (who.isBlank()) MessageStore.list().firstOrNull { it.hasVoiceNote } else findConversation(who)
        if (conversation == null || !conversation.hasVoiceNote || AppSettings.phoneHideText.value) {
            say(app, strings.getString(R.string.phone_say_no_voice))
            return
        }
        openPage()
        VoiceNotePlayer.play(app, conversation) { result ->
            if (result != VoiceNotePlayer.Result.PLAYING) say(app, strings.getString(R.string.phone_say_voice_failed))
        }
    }

    // ------------------------------------------------------------------ leggere

    private fun read(app: Context, strings: Context, conversation: MessageStore.Conversation?, openPage: () -> Unit, who: String = "") {
        if (conversation == null || AppSettings.phoneHideText.value) {
            say(app, if (who.isNotBlank()) strings.getString(R.string.phone_say_not_found, who) else strings.getString(R.string.phone_say_no_messages))
            return
        }
        val last = conversation.messages.last()
        say(app, strings.getString(R.string.phone_say_message_from, conversation.title, MessageStore.spoken(app, last))) {
            offerNext(app, strings, conversation, openPage)
        }
    }

    /** Dal messaggio nuovo (opzione «leggi i messaggi appena arrivano», spenta di serie). */
    fun autoRead(context: Context, conversation: MessageStore.Conversation) {
        // Solo con una sessione diretta DAVVERO in corso (non solo con l'impostazione "Modalità diretta" accesa,
        // altrimenti leggeva anche sul telefono, fuori dall'auto: bug segnalato dall'utente, 29/11/2026): con
        // Android Auto o sul telefono si legge a mano (tasto «Leggi a voce» della conversazione)
        if (!DirectState.active.value || !AppSettings.phoneAutoRead.value || AppSettings.phoneHideText.value) return
        if (PhoneCalls.status(context).state != PhoneCalls.State.IDLE) return
        val app = context.applicationContext
        val strings = AppLocale.wrap(context)
        say(app, strings.getString(R.string.phone_say_message_from, conversation.title, MessageStore.spoken(context, conversation.messages.last()))) {
            offerNext(app, strings, conversation) {}
        }
    }

    /**
     * Dopo aver letto un messaggio la voce propone cosa fare: un vocale di WhatsApp si può ascoltare («Vuoi ascoltare il vocale?»,
     * serve Shizuku per leggere il file), altrimenti, se l'app lo permette, si può rispondere con la dettatura («Vuoi rispondere a …?»).
     * Sono domande: niente parte senza un sì, detto o toccato.
     */
    private fun offerNext(app: Context, strings: Context, conversation: MessageStore.Conversation, openPage: () -> Unit) {
        val last = conversation.messages.lastOrNull() ?: return
        if (last.fromMe || PhoneCalls.status(app).state != PhoneCalls.State.IDLE) return
        if (conversation.hasVoiceNote &&
            com.fcaronte.aabrowser.smartphone.ShizukuManager.status(app) == com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.READY
        ) {
            val question = strings.getString(R.string.phone_say_offer_listen)
            ask(question)
            say(app, question) {
                confirm(app) { yes ->
                    if (yes) voiceNote(app, strings, conversation.title, openPage)
                }
            }
            return
        }
        if (conversation.canReply) {
            val question = strings.getString(R.string.phone_say_offer_reply, conversation.title)
            ask(question)
            say(app, question) {
                confirm(app) { yes ->
                    if (yes) replyTo(app, strings, conversation, openPage)
                }
            }
        }
    }

    // ------------------------------------------------------------------ rispondere

    private fun reply(app: Context, strings: Context, who: String, openPage: () -> Unit) {
        val conversation = findConversation(who)
        if (conversation == null) {
            say(app, strings.getString(R.string.phone_say_not_found, who))
            return
        }
        replyTo(app, strings, conversation, openPage)
    }

    /** La risposta dettata a una conversazione: detta la bozza, conferma (opzione) e invio con l'azione della notifica. */
    private fun replyTo(app: Context, strings: Context, conversation: MessageStore.Conversation, openPage: () -> Unit) {
        if (!conversation.canReply) {
            say(app, strings.getString(R.string.phone_say_cannot_reply, conversation.title))
            return
        }
        openPage()
        say(app, strings.getString(R.string.phone_say_reply_to, conversation.title)) {
            Dictation.start(app) { text ->
                if (text == null) {
                    say(app, strings.getString(R.string.phone_say_cancelled))
                    return@start
                }
                val current = Draft(conversation.id, conversation.title, text)
                draft = current
                if (!AppSettings.phoneVoiceConfirm.value) {
                    say(app, strings.getString(R.string.phone_say_draft_ready))
                    return@start
                }
                val question = strings.getString(R.string.phone_say_confirm, conversation.title, text)
                ask(question)
                say(app, question) {
                    confirm(app) { yes ->
                        // Se nel frattempo è stata inviata o tolta dalla pagina, non si fa niente
                        if (draft !== current) return@confirm
                        if (yes) {
                            val sent = MessageStore.find(conversation.id)?.let { MessageStore.sendReply(app, it, text) } == true
                            draft = null
                            say(app, strings.getString(if (sent) R.string.phone_say_sent else R.string.phone_say_cannot_reply, conversation.title))
                        } else {
                            draft = null
                            say(app, strings.getString(R.string.phone_say_cancelled))
                        }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ pezzi

    private fun say(app: Context, text: String, onDone: (() -> Unit)? = null) = MessageSpeaker.speak(app, text, onDone)

    /** Ascolta una risposta breve: vero per «sì / invia», falso per «no / annulla» o se non si capisce. */
    private fun confirm(app: Context, onAnswer: (Boolean) -> Unit) {
        val question = dialog.value?.question ?: ""
        var done = false
        val finish: (Boolean) -> Unit = { yes ->
            if (!done) {
                done = true
                pendingAnswer = null
                dialog.value = null
                onAnswer(yes)
            }
        }
        pendingAnswer = { yes -> done = true; onAnswer(yes) }
        dialog.value = Dialog(question, listening = true)
        // Se non si capisce niente si riprova una volta (e la scheda resta con i tasti Sì e No), poi si annulla
        fun listen(attempt: Int) {
            Dictation.start(app, bias = (YES_WORDS + NO_WORDS).take(60)) { heard ->
                if (done) return@start
                if (heard == null && attempt < 1) listen(attempt + 1) else finish(heard != null && isYes(heard))
            }
        }
        listen(0)
    }

    private fun findConversation(who: String): MessageStore.Conversation? {
        val wanted = fold(who)
        if (wanted.isEmpty()) return MessageStore.list().firstOrNull()
        return MessageStore.list().firstOrNull { fold(it.title).contains(wanted) || wanted.contains(fold(it.title)) }
    }

    private fun fold(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").trim()

    internal fun isYes(text: String): Boolean {
        val heard = fold(text)
        if (NO_WORDS.any { heard == it || heard.startsWith("$it ") }) return false
        return YES_WORDS.any { heard == it || heard.startsWith("$it ") || heard.endsWith(" $it") || heard.contains(" $it ") }
    }

    // Le parole del sì e del no nelle 11 lingue dell'app (senza accenti, minuscole)
    private val YES_WORDS = listOf(
        "si", "invia", "inviala", "manda", "mandala", "conferma", "ok", "vai",
        "yes", "send", "send it", "confirm", "go ahead",
        "envia", "enviar", "envialo", "vale", "dale",
        "oui", "envoie", "envoyer", "confirme",
        "ja", "senden", "sende", "bestatige",
        "sim", "enviar", "manda",
        "да", "отправь", "отправить", "подтверждаю",
        "igen", "kuldd", "kuldes", "rendben",
        "نعم", "ارسل", "أرسل", "تأكيد",
        "हाँ", "हां", "भेजो", "ठीक है",
        "是", "好", "发送", "确认"
    )
    private val NO_WORDS = listOf(
        "no", "annulla", "cancella", "non inviare", "non mandare",
        "cancel", "don't send", "do not send", "stop",
        "cancela", "cancelar", "no envies",
        "non", "annule", "annuler", "n'envoie pas",
        "nein", "abbrechen", "nicht senden",
        "nao", "nao envies",
        "нет", "отмена", "отмени", "не отправляй",
        "nem", "megse", "ne kuldd",
        "لا", "الغاء", "إلغاء", "لا ترسل",
        "नहीं", "रद्द", "मत भेजो",
        "不", "取消", "别发", "不发"
    )
}
