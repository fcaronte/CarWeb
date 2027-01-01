// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.web

import android.content.Context
import com.fcaronte.aabrowser.settings.AppSettings
import org.json.JSONObject

/** Automatic fullscreen for videos when playback is started by a user gesture. */
object AutoFullscreen {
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

    /** Vuoto se lo schermo intero automatico è spento o non vale per questa schermata ([wide]: Wide o Main). */
    fun script(context: Context, wide: Boolean): String {
        if (!applies(wide)) return ""
        val text = source ?: context.assets.open("scripts/auto-fullscreen.js").bufferedReader().use { it.readText() }
            .also { source = it }
        return text.replace("/*AAB_MODE*/null", JSONObject.quote("both"))
    }
}
