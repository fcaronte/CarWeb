package com.fcaronte.aabrowser.web

import android.content.Intent
import com.fcaronte.aabrowser.smartphone.VirtualApps
import android.net.Uri
import com.fcaronte.aabrowser.utils.AppLog

object UrlUtils {

    // dominio.tld, con eventuale porta, path, query, fragment
    private val domainRegex = Regex(
        """^(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\.)+[a-zA-Z]{2,}(?::\d{1,5})?(?:[/?#].*)?$"""
    )
    private val ipRegex = Regex(
        """^\d{1,3}(?:\.\d{1,3}){3}(?::\d{1,5})?(?:[/?#].*)?$"""
    )

    /** Indirizzo web vero (http/https con un host): per gli URL che arrivano dalle pagine tramite AndroidBridge. */
    fun isWebUrl(url: String?): Boolean {
        val uri = url?.let { Uri.parse(it.trim()) } ?: return false
        return (uri.scheme == "http" || uri.scheme == "https") && !uri.host.isNullOrBlank()
    }

    /** Il video di YouTube a [url] che riparte da [seconds] (il parametro `t`, al posto di quello che aveva). */
    fun youTubeAt(url: String, seconds: Float): String {
        val base = url.replace(Regex("([?&])t=[^&]*"), "$1").trimEnd('&', '?')
        return "$base${if (base.contains('?')) "&" else "?"}t=${seconds.toInt()}s"
    }

    /** La pagina di un'app sul Play Store (o `market://`): dall'auto non ci si va mai. */
    fun isStoreUrl(url: String): Boolean =
        url.startsWith("market:", ignoreCase = true) ||
                Regex("^https?://play\\.google\\.com/store(/|\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(url)

    /** L'indirizzo di Maps dentro un link `intent://` diretto all'app Maps; altrimenti null. */
    fun intentMapsLink(uri: String): String? = try {
        val intent = Intent.parseUri(uri, Intent.URI_INTENT_SCHEME)
        intent.dataString?.takeIf { intent.`package` == VirtualApps.MAPS_PACKAGE && VirtualApps.isMapsLink(it) }
    } catch (e: Exception) {
        null
    }

    /**
     * L'indirizzo web dietro un link `intent://` (invece di aprire un'app): il suo `browser_fallback_url`, se è un indirizzo web, o
     * un indirizzo https dei dati; altrimenti null. Mai un `javascript:`: un iframe (es. una pubblicità) con quel ripiego faceva
     * eseguire il suo codice nella pagina.
     */
    fun intentFallbackUrl(uri: String): String? = try {
        val intent = Intent.parseUri(uri, Intent.URI_INTENT_SCHEME)
        val target = intent.getStringExtra("browser_fallback_url")?.takeIf { isWebUrl(it) }
            ?: intent.dataString?.takeIf { it.startsWith("https://") }
        // Un ripiego sul Play Store si ignora: loadUrl non ripassa dal blocco, e si resta sulla pagina
        target?.takeUnless { isStoreUrl(it) }
    } catch (e: Exception) {
        AppLog.w("UrlUtils", "Intent parse error: ${e.javaClass.simpleName}")
        null
    }

    private fun looksLikeUrl(input: String): Boolean {
        if (input.isBlank() || input.any { it.isWhitespace() }) return false
        return domainRegex.matches(input) || ipRegex.matches(input)
    }

    private fun looksLikeLocalhost(input: String): Boolean =
        input.startsWith("localhost", ignoreCase = true) ||
                input.startsWith("127.0.0.1") ||
                input.startsWith("10.") ||
                input.startsWith("192.168.") ||
                input.startsWith("[::1]")

    /**
     * L'URL da caricare se l'input è un indirizzo, altrimenti null.
     * - URL con schema       → invariato
     * - sembra un dominio/IP → aggiunge https://
     * Un testo con spazi non è mai un indirizzo (es. "10.000 passi" non è un IP locale).
     */
    fun asUrlOrNull(rawInput: String): String? {
        val input = rawInput.trim()
        if (input.isEmpty()) return null

        return when {
            input.startsWith("http://", true) ||
                    input.startsWith("https://", true) -> input

            input.startsWith("about:", true) ||
                    input.startsWith("file:", true) ||
                    input.startsWith("intent:", true) ||
                    input.startsWith("data:", true) ||
                    input.startsWith("mailto:", true) ||
                    input.startsWith("tel:", true) -> input

            input.any { it.isWhitespace() } -> null

            looksLikeLocalhost(input) || looksLikeUrl(input) -> "https://$input"

            else -> null
        }
    }

    /**
     * Converte l'input dell'utente in un URL caricabile: l'indirizzo se lo è ([asUrlOrNull]),
     * altrimenti la ricerca sul motore indicato.
     */
    fun normalizeInput(rawInput: String, searchBaseUrl: String): String {
        val input = rawInput.trim()
        if (input.isEmpty()) return "about:blank"

        return asUrlOrNull(input) ?: (searchBaseUrl + Uri.encode(input))
    }
}