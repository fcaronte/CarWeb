// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.web

import android.content.Context

/**
 * Suoni dei messaggi di WhatsApp Web e Telegram Web muti (assets/scripts/chat-sounds.js, all'inizio di quelle pagine
 * nella Main e nella Wide): sono audio come un video, quindi si sentivano anche col telefono in vibrazione. Vocali,
 * video e chiamate si sentono.
 */
object ChatSounds {

    val ORIGINS = setOf("https://web.whatsapp.com", "https://web.telegram.org")

    @Volatile
    private var source: String? = null

    fun script(context: Context): String =
        source ?: context.assets.open("scripts/chat-sounds.js").bufferedReader().use { it.readText() }.also { source = it }
}
