// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.web

import android.content.Context
import com.fcaronte.aabrowser.settings.AppSettings
import org.json.JSONObject

/** Automatic fullscreen for videos when playback is started by a user gesture. */
object AutoFullscreen {
    private const val OFF = "off"

    @Volatile
    private var source: String? = null

    fun script(context: Context): String {
        val mode = AppSettings.autoFullscreenVideo.value
        if (mode == OFF) return ""
        val text = source ?: context.assets.open("scripts/auto-fullscreen.js").bufferedReader().use { it.readText() }
            .also { source = it }
        return text.replace("/*AAB_MODE*/null", JSONObject.quote(mode))
    }
}
