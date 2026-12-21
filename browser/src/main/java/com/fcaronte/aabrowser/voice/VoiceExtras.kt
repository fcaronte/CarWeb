// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.voice

import android.content.Context
import android.media.AudioManager
import android.text.format.DateFormat
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.pages.HomeApi
import com.fcaronte.aabrowser.phone.MessageSpeaker
import com.fcaronte.aabrowser.settings.AppLocale
import android.os.Handler
import android.os.Looper
import java.util.Date

/** Comandi vocali che CarWeb fa da solo, senza aprire niente: il volume, l'ora e il meteo a voce. Uguali per la Main e la Wide. */
object VoiceExtras {
    private const val VOLUME_STEPS = 2

    /** Alza o abbassa il volume della musica del telefono (in modalità diretta è quello che l'auto riceve); il messaggio da mostrare. */
    fun volume(context: Context, up: Boolean): String {
        val audio = context.getSystemService(AudioManager::class.java)
        val direction = if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        repeat(VOLUME_STEPS) { audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0) }
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val percent = audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
        return AppLocale.wrap(context).getString(R.string.voice_volume, percent)
    }

    /**
     * L'ora o il meteo: il testo (da mostrare) arriva a [show] sul thread principale e viene anche letto a voce. Il meteo si legge
     * dalla cache dell'app, fuori dal thread principale.
     */
    fun say(context: Context, what: VoiceCommands.SayKind, show: (String) -> Unit) {
        val app = context.applicationContext
        Thread {
            val strings = AppLocale.wrap(app)
            val text = when (what) {
                VoiceCommands.SayKind.TIME ->
                    strings.getString(R.string.voice_say_time, DateFormat.getTimeFormat(app).format(Date()))
                VoiceCommands.SayKind.WEATHER -> {
                    val weather = runCatching { HomeApi.weather(app) }.getOrNull()
                    if (weather?.optBoolean("ok") == true) {
                        strings.getString(R.string.voice_say_weather, weather.optInt("temp"), weather.optString("text"))
                    } else {
                        strings.getString(R.string.voice_say_weather_none)
                    }
                }
            }
            Handler(Looper.getMainLooper()).post {
                show(text)
                MessageSpeaker.speak(app, text)
            }
        }.start()
    }
}
