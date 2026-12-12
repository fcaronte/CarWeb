// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.cockpit

import com.fcaronte.aabrowser.player.IptvProxy

/**
 * Un video di CarWeb Media (TV, file della cartella, video condiviso) mandato sul cockpit: lì non si apre la pagina intera
 * ma [URL], una pagina dell'app con il solo video (assets/player/cockpit.html). [src] è sempre un percorso dell'app: la
 * pagina che lo manda non può far caricare altro.
 */
object CockpitMedia {
    const val PATH = "/cockpit"
    const val URL = "https://player.local$PATH"

    class Item(val src: String, val kind: String, val title: String, val seconds: Float)

    @Volatile
    var item: Item? = null
        private set

    private val KINDS = setOf("file", "hls", "ts", "flv")

    fun isAppVideo(src: String, kind: String): Boolean =
        kind in KINDS && !src.contains("..") && !src.contains('\\') &&
            (src.startsWith("/media/") || src.startsWith("/api/shared?") || src.startsWith(IptvProxy.STREAM_PATH))

    fun send(src: String, kind: String, title: String, seconds: Float) {
        val from = if (seconds.isFinite()) seconds.coerceAtLeast(0f) else 0f
        item = Item(src, kind, title.take(120), from)
        CockpitSource.start(URL, from)
    }
}
