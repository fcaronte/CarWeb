package com.fcaronte.aabrowser.pages

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceResponse
import com.fcaronte.aabrowser.BuildConfig
import com.fcaronte.aabrowser.smartphone.ShizukuAppBridge
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import com.fcaronte.aabrowser.settings.AppLocale
import com.fcaronte.aabrowser.input.WideTouchProbe

/**
 * Pagina di prova dei tocchi della Wide (`https://player.local/touchtest`, solo build debug) e la sua API sotto
 * `/api/touchtest/`… (token come le altre pagine di CarWeb Media). Il lavoro è di [WideTouchProbe].
 */
object TouchTestApi {
    const val PAGE_PATH = "/touchtest"

    fun isTouchTestUrl(url: String?): Boolean {
        val uri = url?.let(Uri::parse) ?: return false
        return uri.scheme == "https" && uri.host == "player.local" && uri.path in setOf("/touchtest", "/touchtest/")
    }

    fun page(context: Context, token: String, theme: String): WebResourceResponse {
        if (!BuildConfig.DEBUG) return status(404, "Not Found")
        val app = AppLocale.wrap(context)
        val config = JSONObject().put("token", token)
        val html = app.assets.open("player/touchtest.html").bufferedReader().use { it.readText() }
            .replace("/*AAB_CONFIG*/", "window.AAB_TOUCHTEST = $config;")
            .replace("/*AAB_THEME*/", theme)
        return response(html.toByteArray(Charsets.UTF_8), "text/html", mapOf("Cache-Control" to "no-store", "X-Frame-Options" to "DENY"))
    }

    fun handle(context: Context, path: String, url: Uri): WebResourceResponse? {
        if (!BuildConfig.DEBUG) return null
        return when (path) {
            "/api/touchtest/start" -> {
                WideTouchProbe.start(context)
                json(WideTouchProbe.state(context))
            }

            "/api/touchtest/stop" -> {
                WideTouchProbe.stop(context)
                json(WideTouchProbe.state(context))
            }

            "/api/touchtest/poll" -> json(WideTouchProbe.poll(context, url.getQueryParameter("since")?.toLongOrNull() ?: 0L))
            "/api/touchtest/reset" -> {
                WideTouchProbe.reset()
                json(WideTouchProbe.state(context))
            }

            "/api/touchtest/targets" -> {
                WideTouchProbe.setTargetsNote(url.getQueryParameter("data").orEmpty())
                json(JSONObject().put("ok", true))
            }

            "/api/touchtest/report" -> {
                // Le righe del servizio (stato del monitor e display) si chiedono al servizio, senza aspettare più di 2 s
                val info = CompletableFuture<String>()
                ShizukuAppBridge.touchMonitorInfo(context) { info.complete(it) }
                val serviceInfo = try {
                    info.get(2, TimeUnit.SECONDS)
                } catch (_: Exception) {
                    "servizio: nessuna risposta"
                }
                val text = WideTouchProbe.report(context, serviceInfo)
                response(text.toByteArray(Charsets.UTF_8), "text/plain", mapOf("Cache-Control" to "no-store"))
            }

            else -> null
        }
    }

    private fun json(body: JSONObject): WebResourceResponse =
        response(body.toString().toByteArray(Charsets.UTF_8), "application/json", mapOf("Cache-Control" to "no-store"))

    private fun status(code: Int, reason: String): WebResourceResponse =
        WebResourceResponse("text/plain", "UTF-8", code, reason, mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(ByteArray(0)))

    private fun response(bytes: ByteArray, mime: String, headers: Map<String, String>): WebResourceResponse =
        WebResourceResponse(mime, "UTF-8", 200, "OK", headers, ByteArrayInputStream(bytes))
}
