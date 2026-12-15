// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.saver

/**
 * Il salvaschermo delle schermate dell'auto: le scelte e le regole senza Android (con i test, SaverTest). Ogni schermata ha il
 * suo (tipo, attesa, informazioni sopra); le foto, i video e l'indirizzo sono in comune.
 */
enum class SaverScreen(val key: String) { MAIN("main"), WIDE("wide") }

enum class SaverType(val key: String) {
    OFF("off"), DARK("dark"), MEDIA("media"), URL("url");

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: OFF
    }
}

enum class SaverInfo(val key: String) {
    NONE("none"), TIME("time"), DATE("date"), WEATHER("weather");

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: DATE
    }
}

/** Da quanto ogni schermata dell'auto non viene toccata. */
object SaverIdle {
    private val last = HashMap<SaverScreen, Long>()

    @Synchronized
    fun touched(screen: SaverScreen, now: Long) {
        last[screen] = now
    }

    /** Millisecondi senza tocchi; la prima volta si comincia a contare da adesso. */
    @Synchronized
    fun idle(screen: SaverScreen, now: Long): Long = now - last.getOrPut(screen) { now }

    fun due(type: SaverType, delaySeconds: Int, idle: Long): Boolean = type != SaverType.OFF && idle >= delaySeconds * 1_000L
}

/** Cosa è l'indirizzo scelto: un'immagine, un video (diretti) o una pagina da mostrare in un riquadro. */
object SaverAddress {
    private val IMAGES = setOf("jpg", "jpeg", "png", "gif", "webp", "avif", "bmp")
    private val VIDEOS = setOf("mp4", "webm", "m4v", "mov", "ogv")
    private val YOUTUBE_ID = Regex("[A-Za-z0-9_-]{11}")

    /** Coppia (tipo: "image", "video" o "page"; indirizzo da caricare). Un video di YouTube diventa il lettore incorporato, muto. */
    fun resolve(address: String, sound: Boolean = false): Pair<String, String> {
        youTubeEmbed(address, sound)?.let { return "page" to it }
        val extension = address.substringBefore('#').substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase()
        return when (extension) {
            in IMAGES -> "image" to address
            in VIDEOS -> "video" to address
            else -> "page" to address
        }
    }

    fun youTubeEmbed(address: String, sound: Boolean = false): String? {
        val uri = runCatching { java.net.URI(address.trim()) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
        val path = uri.path.orEmpty()
        val id = when {
            host == "youtu.be" -> path.removePrefix("/")
            host != "youtube.com" -> null
            path == "/watch" -> uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("v=") }?.removePrefix("v=")
            path.startsWith("/shorts/") -> path.removePrefix("/shorts/")
            path.startsWith("/live/") -> path.removePrefix("/live/")
            path.startsWith("/embed/") -> path.removePrefix("/embed/")
            else -> null
        }?.trimEnd('/') ?: return null
        if (!YOUTUBE_ID.matches(id)) return null
        return "https://www.youtube.com/embed/$id?autoplay=1&mute=${if (sound) 0 else 1}&controls=0&loop=1&playlist=$id&playsinline=1&rel=0&modestbranding=1&iv_load_policy=3&disablekb=1&fs=0"
    }
}
