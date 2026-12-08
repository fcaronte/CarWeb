package com.fcaronte.aabrowser.voice

import java.net.URI

/** Le regole, senza Android, della scheda della Main che fa da specchio alla Wide (`ui/WideMirror`). */
object WideSync {
    /** Un video o una pagina web: CarWeb Media tiene da sé il suo stato e Spotify sincronizza per account. */
    fun canMirror(url: String): Boolean {
        val host = parse(url)?.host?.lowercase() ?: return false
        return host != "player.local" && host != "home.local" && host != "open.spotify.com"
    }

    /** Lo stesso video di YouTube (parametro `v`), o la stessa pagina: il punto (`t`) e m./www. non contano. */
    fun sameVideo(first: String, second: String): Boolean {
        val a = key(first) ?: return false
        return a == key(second)
    }

    /** [url] di un video di YouTube con il punto [seconds]; le altre pagine restano come sono. */
    fun urlAt(url: String, seconds: Long): String {
        if (key(url)?.startsWith("yt:") != true) return url
        val base = url.replace(Regex("([?&])t=[^&#]*&?"), "$1").trimEnd('&', '?')
        return "$base${if (base.contains('?')) "&" else "?"}t=${seconds}s"
    }

    private fun key(url: String): String? {
        val uri = parse(url) ?: return null
        val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
        val query = uri.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() && !it.startsWith("t=") }
        val video = query.firstOrNull { it.startsWith("v=") }
        if (host.endsWith("youtube.com") && video != null) return "yt:" + video.removePrefix("v=")
        return host + uri.rawPath.orEmpty().trimEnd('/') + "?" + query.joinToString("&")
    }

    private fun parse(url: String): URI? = runCatching { URI(url) }.getOrNull()
}
