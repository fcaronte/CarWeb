// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.web

import android.content.Context
import com.fcaronte.aabrowser.settings.AppSettings
import org.json.JSONObject

/** Automatic fullscreen for videos when playback is started by a user gesture. */
object AutoFullscreen {
    /** Se lo schermo intero automatico vale per questa schermata ([wide]: Wide o Main). */
    fun applies(wide: Boolean): Boolean {
        if (!AppSettings.autoFullscreenEnabled.value) return false
        return when (AppSettings.autoFullscreenScope.value) {
            "wide" -> wide
            "main" -> !wide
            else -> true
        }
    }

    @Volatile
    private var source: String? = null

    fun script(context: Context): String {
        val text = source ?: context.assets.open("scripts/auto-fullscreen.js").bufferedReader().use { it.readText() }
            .also { source = it }
        return text.replace("/*AAB_MODE*/null", JSONObject.quote("both"))
    }
}
