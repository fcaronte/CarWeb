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

    fun page(context: Context, token: String, theme: String): WebResourceResponse {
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
            .put("back", app.getString(R.string.phone_back))
            .put("hidden", app.getString(R.string.phone_hidden_text))
            .put("sent", app.getString(R.string.phone_sent))
            .put("sendFailed", app.getString(R.string.phone_send_failed))
            .put("cannotReply", app.getString(R.string.phone_cannot_reply))
            .put("typeHint", app.getString(R.string.phone_type_hint))
            .put("dictationError", app.getString(R.string.phone_dictation_error))
            .put("noMic", app.getString(R.string.phone_no_mic))
            .put("noSpeech", app.getString(R.string.phone_no_speech))
        val config = JSONObject().put("token", token).put("strings", strings)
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
        "/api/phone/reply" -> reply(context, url.getQueryParameter("id"), url.getQueryParameter("text"))
        "/api/phone/dictate" -> dictate(context, url.getQueryParameter("op"))
        else -> null
    }

    private fun conversations(): JSONArray = JSONArray().apply {
        val hide = AppSettings.phoneHideText.value
        MessageStore.list().forEach { c ->
            val last = c.messages.last()
            put(
                JSONObject().put("id", c.id).put("app", c.appLabel).put("title", c.title)
                    .put("preview", if (hide) "" else last.text.take(160)).put("time", c.time).put("canReply", c.canReply)
            )
        }
    }

    private fun thread(id: String?): WebResourceResponse {
        val c = id?.let(MessageStore::find) ?: return status(404, "Not Found")
        val hide = AppSettings.phoneHideText.value
        val messages = JSONArray()
        c.messages.forEach { m ->
            messages.put(JSONObject().put("from", m.sender).put("text", if (hide) "" else m.text).put("time", m.time))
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
            if (m.sender.isNotBlank() && c.messages.map { it.sender }.distinct().size > 1) "${m.sender}: ${m.text}" else m.text
        }
        MessageSpeaker.speak(context, if (c.title.isNotBlank()) "${c.title}. $text" else text)
        return json(JSONObject().put("ok", true))
    }

    private fun reply(context: Context, id: String?, text: String?): WebResourceResponse {
        val c = id?.let(MessageStore::find) ?: return status(404, "Not Found")
        val body = text?.trim().orEmpty()
        if (body.isEmpty() || body.length > MAX_REPLY) return status(400, "Bad Request")
        val sent = MessageStore.sendReply(context, c, body)
        if (sent) MessageStore.markAsRead(context, c)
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

    private fun json(body: JSONObject): WebResourceResponse =
        response(body.toString().toByteArray(Charsets.UTF_8), "application/json", mapOf("Cache-Control" to "no-store"))

    private fun status(code: Int, reason: String): WebResourceResponse =
        WebResourceResponse("text/plain", "UTF-8", code, reason, mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(ByteArray(0)))

    private fun response(bytes: ByteArray, mime: String, headers: Map<String, String>): WebResourceResponse =
        WebResourceResponse(mime, "UTF-8", 200, "OK", headers, ByteArrayInputStream(bytes))
}
