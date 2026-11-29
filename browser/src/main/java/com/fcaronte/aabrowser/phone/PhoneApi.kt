package com.fcaronte.aabrowser.phone

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceResponse
import androidx.core.app.NotificationManagerCompat
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.settings.AppLocale
import com.fcaronte.aabrowser.settings.AppSettings
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream

/**
 * La pagina «Telefono e messaggi» (`https://player.local/phone`, assets/player/phone.html|js|css): le conversazioni dalle
 * notifiche, lettura a voce e risposta dettata o scritta. Come le altre pagine dell'app i dati vogliono il token che sta solo
 * nell'HTML (un sito aperto in una scheda non può leggere i messaggi). Il testo dei messaggi passa solo da qui alla pagina: mai
 * nel registro. Le risposte sono richieste GET con il testo nell'indirizzo (la WebView non dà il corpo delle richieste).
 */
object PhoneApi {
    private const val MAX_REPLY = 1000

    fun hasAccess(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    /** [initial]: la scheda che si apre, «messages» o «calls» (la pagina /messages o /phone). */
    fun page(context: Context, token: String, theme: String, initial: String = "messages"): WebResourceResponse {
        val app = AppLocale.wrap(context)
        val strings = JSONObject()
            .put("title", app.getString(R.string.phone_title))
            .put("messages", app.getString(R.string.phone_messages))
            .put("calls", app.getString(R.string.phone_calls))
            .put("noAccess", app.getString(R.string.phone_no_access))
            .put("noMessages", app.getString(R.string.phone_no_messages))
            .put("reply", app.getString(R.string.phone_reply))
            .put("send", app.getString(R.string.phone_send))
            .put("dictate", app.getString(R.string.phone_dictate))
            .put("stop", app.getString(R.string.phone_stop))
            .put("listening", app.getString(R.string.phone_listening))
            .put("readAloud", app.getString(R.string.phone_read_aloud))
            .put("voiceNote", app.getString(R.string.phone_voice_note))
            .put("back", app.getString(R.string.phone_back))
            .put("hidden", app.getString(R.string.phone_hidden_text))
            .put("sent", app.getString(R.string.phone_sent))
            .put("sendFailed", app.getString(R.string.phone_send_failed))
            .put("cannotReply", app.getString(R.string.phone_cannot_reply))
            .put("typeHint", app.getString(R.string.phone_type_hint))
            .put("dictationError", app.getString(R.string.phone_dictation_error))
            .put("noMic", app.getString(R.string.phone_no_mic))
            .put("noSpeech", app.getString(R.string.phone_no_speech))
            .put("calls_no_permission", app.getString(R.string.phone_calls_no_permission))
            .put("calls_failed", app.getString(R.string.phone_calls_failed))
            .put("calls_missed", app.getString(R.string.phone_calls_missed))
            .put("calls_no_recent", app.getString(R.string.phone_calls_no_recent))
            .put("calls_recent", app.getString(R.string.phone_calls_recent))
            .put("calls_search", app.getString(R.string.phone_calls_search))
            .put("calls_call", app.getString(R.string.phone_calls_call))
            .put("calls_hangup", app.getString(R.string.phone_calls_hangup))
            .put("calls_decline", app.getString(R.string.phone_calls_decline))
            .put("calls_answer", app.getString(R.string.phone_calls_answer))
            .put("calls_in_progress", app.getString(R.string.phone_calls_in_progress))
            .put("calls_incoming", app.getString(R.string.phone_calls_incoming))
            .put("fav_title", app.getString(R.string.phone_favorites_title))
            .put("fav_add", app.getString(R.string.phone_favorite_add))
            .put("fav_remove", app.getString(R.string.phone_favorite_remove))
        val config = JSONObject().put("token", token).put("strings", strings).put("initial", initial)
        val html = app.assets.open("player/phone.html").bufferedReader().use { it.readText() }
            .replace("/*AAB_CONFIG*/", "window.AAB_PHONE = $config;")
            .replace("/*AAB_THEME*/", theme)
        return response(html.toByteArray(Charsets.UTF_8), "text/html", mapOf("Cache-Control" to "no-store", "X-Frame-Options" to "DENY"))
    }

    fun handle(context: Context, path: String, url: Uri): WebResourceResponse? = when (path) {
        "/api/phone/status" -> json(
            JSONObject().put("access", hasAccess(context)).put("connected", MessageListener.connected)
                .put("hideText", AppSettings.phoneHideText.value)
        )
        "/api/phone/messages" -> json(JSONObject().put("conversations", conversations()))
        "/api/phone/thread" -> thread(url.getQueryParameter("id"))
        "/api/phone/speak" -> speak(context, url.getQueryParameter("id"))
        "/api/phone/stop-speaking" -> {
            MessageSpeaker.stop()
            json(JSONObject().put("ok", true))
        }
        "/api/phone/voicenote" -> voiceNote(context, url.getQueryParameter("id"), url.getQueryParameter("op"), url.getQueryParameter("at")?.toLongOrNull())
        "/api/phone/reply" -> reply(context, url.getQueryParameter("id"), url.getQueryParameter("text"))
        "/api/phone/dictate" -> dictate(context, url.getQueryParameter("op"))
        "/api/phone/draft" -> draft(url.getQueryParameter("op"))
        "/api/phone/callstate" -> callState(context)
        "/api/phone/answer" -> json(JSONObject().put("ok", PhoneCalls.answer(context)))
        "/api/phone/hangup" -> json(JSONObject().put("ok", PhoneCalls.hangUp(context)))
        "/api/phone/call" -> json(JSONObject().put("ok", PhoneCalls.call(context, url.getQueryParameter("number").orEmpty())))
        "/api/phone/photo" -> photo(context, url.getQueryParameter("c"))
        "/api/phone/favorites" -> json(JSONObject().put("favorites", favorites(context)))
        "/api/phone/favorite" -> {
            val on = url.getQueryParameter("on") == "1"
            PhoneFavorites.toggle(
                context, url.getQueryParameter("name").orEmpty(), url.getQueryParameter("number").orEmpty(),
                url.getQueryParameter("c")?.toLongOrNull() ?: 0L, on
            )
            json(JSONObject().put("favorites", favorites(context)))
        }
        "/api/phone/recents" -> json(JSONObject().put("recents", recents(context)))
        "/api/phone/contacts" -> json(JSONObject().put("contacts", contacts(context, url.getQueryParameter("q").orEmpty())))
        else -> null
    }

    private fun conversations(): JSONArray = JSONArray().apply {
        val hide = AppSettings.phoneHideText.value
        MessageStore.list().forEach { c ->
            val last = c.messages.last()
            put(
                JSONObject().put("id", c.id).put("app", c.appLabel).put("title", c.title)
                    .put("preview", if (hide) "" else last.text.take(160)).put("time", c.time).put("canReply", c.canReply).put("voice", c.hasVoiceNote && !hide)
            )
        }
    }

    private fun thread(id: String?): WebResourceResponse {
        val c = id?.let(MessageStore::find) ?: return status(404, "Not Found")
        val hide = AppSettings.phoneHideText.value
        val messages = JSONArray()
        c.messages.forEach { m ->
            messages.put(
                JSONObject().put("from", m.sender).put("text", if (hide) "" else m.text).put("time", m.time)
                    // Un messaggio vocale di WhatsApp: la pagina mostra il suo tasto per ascoltarlo
                    .put("voice", c.isWhatsApp && m.isVoice && !hide)
            )
        }
        return json(
            JSONObject().put("id", c.id).put("app", c.appLabel).put("title", c.title).put("canReply", c.canReply)
                .put("messages", messages)
        )
    }

    // Legge i messaggi della conversazione, dal più vecchio, e li dice a voce; con il testo nascosto non legge niente
    private fun speak(context: Context, id: String?): WebResourceResponse {
        val c = id?.let(MessageStore::find) ?: return status(404, "Not Found")
        if (AppSettings.phoneHideText.value) return json(JSONObject().put("ok", false))
        val text = c.messages.takeLast(5).joinToString(". ") { m ->
            val said = MessageStore.spoken(context, m)
            if (m.sender.isNotBlank() && c.messages.map { it.sender }.distinct().size > 1) "${m.sender}: $said" else said
        }
        MessageSpeaker.speak(context, if (c.title.isNotBlank()) "${c.title}. $text" else text)
        return json(JSONObject().put("ok", true))
    }

    // Ascolta il vocale WhatsApp della conversazione (file letto con Shizuku); op=stop ferma. Con il testo nascosto no.
    private fun voiceNote(context: Context, id: String?, op: String?, at: Long?): WebResourceResponse {
        if (op == "stop") {
            VoiceNotePlayer.stop()
            return json(JSONObject().put("ok", true))
        }
        val c = id?.let(MessageStore::find) ?: return status(404, "Not Found")
        // Un messaggio vocale preciso (la sua ora) oppure, senza, l'ultimo della conversazione
        val voiceMessage = if (at != null) c.messages.firstOrNull { it.time == at && it.isVoice } else null
        if (AppSettings.phoneHideText.value || !c.isWhatsApp || (voiceMessage == null && !c.hasVoiceNote)) return json(JSONObject().put("ok", false))
        VoiceNotePlayer.play(context, c, messageTime = voiceMessage?.time)
        return json(JSONObject().put("ok", true))
    }

    private fun reply(context: Context, id: String?, text: String?): WebResourceResponse {
        val c = id?.let(MessageStore::find) ?: return status(404, "Not Found")
        val body = text?.trim().orEmpty()
        if (body.isEmpty() || body.length > MAX_REPLY) return status(400, "Bad Request")
        val sent = MessageStore.sendReply(context, c, body)
        if (sent) {
            MessageStore.markAsRead(context, c)
            PhoneVoice.clearDraft()
        }
        return json(JSONObject().put("ok", sent))
    }

    private fun dictate(context: Context, op: String?): WebResourceResponse {
        when (op) {
            "start" -> Dictation.start(context)
            "stop" -> Dictation.stop()
            "cancel" -> Dictation.cancel()
        }
        val state = Dictation.state()
        return json(JSONObject().put("phase", state.phase.name.lowercase()).put("text", state.text))
    }

    // La risposta dettata a voce in attesa di essere inviata: la pagina la mette nel campo di risposta
    private fun draft(op: String?): WebResourceResponse {
        if (op == "clear") PhoneVoice.clearDraft()
        val draft = PhoneVoice.draft
        return json(if (draft == null) JSONObject() else JSONObject().put("id", draft.id).put("title", draft.title).put("text", draft.text))
    }

    private fun callState(context: Context): WebResourceResponse {
        val status = PhoneCalls.status(context)
        return json(
            JSONObject().put("state", status.state.name.lowercase()).put("number", status.number).put("name", status.name)
                .put("missing", JSONArray(PhoneCalls.missing(context).map { it.substringAfterLast('.') }))
        )
    }

    private fun recents(context: Context) = JSONArray().apply {
        PhoneCalls.recents(context).forEach { e ->
            put(JSONObject().put("name", e.name).put("number", e.number).put("time", e.time).put("type", e.type).put("c", e.contactId))
        }
    }

    private fun contacts(context: Context, query: String) = JSONArray().apply {
        PhoneCalls.contacts(context, query).forEach { c -> put(JSONObject().put("name", c.name).put("number", c.number).put("c", c.contactId)) }
    }

    private fun favorites(context: Context) = JSONArray().apply {
        PhoneFavorites.list(context).forEach { f -> put(JSONObject().put("name", f.name).put("number", f.number).put("c", f.contactId)) }
    }

    // La foto di un contatto: un'immagine (la pagina ha il token nell'indirizzo); senza foto un 404 e la pagina mette l'iniziale
    private fun photo(context: Context, id: String?): WebResourceResponse {
        val bytes = id?.toLongOrNull()?.let { PhoneCalls.photo(context, it) } ?: return status(404, "Not Found")
        val mime = if (bytes.size > 3 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()) "image/png" else "image/jpeg"
        return WebResourceResponse(mime, null, 200, "OK", mapOf("Cache-Control" to "private, max-age=600"), ByteArrayInputStream(bytes))
    }

    private fun json(body: JSONObject): WebResourceResponse =
        response(body.toString().toByteArray(Charsets.UTF_8), "application/json", mapOf("Cache-Control" to "no-store"))

    private fun status(code: Int, reason: String): WebResourceResponse =
        WebResourceResponse("text/plain", "UTF-8", code, reason, mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(ByteArray(0)))

    private fun response(bytes: ByteArray, mime: String, headers: Map<String, String>): WebResourceResponse =
        WebResourceResponse(mime, "UTF-8", 200, "OK", headers, ByteArrayInputStream(bytes))
}
