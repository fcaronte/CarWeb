// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.web

import android.content.Context

/** Lo script che fa prendere al video tutta la pagina (assets/scripts/cockpit-player.js): cockpit e finestrella (PiP). */
internal object VideoCover {
    /** Per togliere di nuovo la copertura dalla pagina. */
    const val OFF_SCRIPT = "window.__aabCockpit && window.__aabCockpit.off();"

    /** Da mettere in coda a [script]: "true" se un video è stato trovato. */
    const val FOUND_SCRIPT = ";!!document.querySelector('video[data-aab-cockpit]')"

    /** [fit]: fit, fill o stretch; [sound]: toglie anche il muto (il cockpit: il sito parte muto perché nessuno ha toccato);
     * [keepPlaying]: il video andava e deve continuare anche se il sito lo ferma mentre la schermata cambia. */
    fun script(context: Context, fit: String, sound: Boolean, keepPlaying: Boolean = false): String =
        context.assets.open("scripts/cockpit-player.js").bufferedReader().use { it.readText() }
            .replace("/*AAB_ARGS*/null", "{fit:'$fit',sound:$sound,keep:$keepPlaying}")
}
