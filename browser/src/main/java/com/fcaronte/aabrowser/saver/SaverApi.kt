// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.saver

import android.content.Context
import android.text.format.DateFormat
import com.fcaronte.aabrowser.settings.AppLocale
import org.json.JSONArray
import org.json.JSONObject

/** La configurazione che la pagina https://player.local/saver riceve quando si apre. */
object SaverApi {
    const val PAGE_PATH = "/saver"
    const val FILE_PATH = "/saver/file/"
    const val CACHE_PATH = "/saver/cache/"

    /** Cosa suona ora sul telefono, per la pagina: niente copertina, solo il testo; vuoto se non suona niente o manca l'accesso. */
    fun music(context: Context): JSONObject {
        val now = com.fcaronte.aabrowser.ui.NowPlaying.snapshot(context)
        return if (now == null) JSONObject().put("ok", false)
        else JSONObject().put("ok", true).put("title", now.title).put("artist", now.artist).put("app", now.app).put("playing", now.playing)
    }

    /** Il quadro strumenti a riposo: solo ora, data e meteo su fondo scuro, qualunque sia la scelta del salvaschermo. */
    fun clockConfig(context: Context, token: String): JSONObject =
        config(context, SaverScreen.MAIN, token, clockOnly = true)

    fun config(context: Context, screen: SaverScreen, token: String, clockOnly: Boolean = false): JSONObject {
        val type = if (clockOnly) SaverType.DARK else SaverSettings.type(context, screen)
        val items = JSONArray()
        val chosen = SaverSettings.file(context, screen)
        val sound = !clockOnly && SaverSettings.sound(context, screen) && !mediaPlaying()
        if (type == SaverType.MEDIA) SaverFiles.list(context).filter { chosen == SaverSettings.ALL_FILES || it.name == chosen }.forEach {
            items.put(JSONObject().put("src", "$FILE_PATH${it.name}?t=$token").put("kind", if (SaverFiles.isVideo(it)) "video" else "image"))
        }
        // Gli indirizzi sono elementi come i file: uno solo, o tutti a rotazione
        if (type == SaverType.URL) SaverSettings.urls(context, screen).forEach {
            val (kind, src) = SaverAddress.resolve(it, sound)
            val item = JSONObject().put("src", src).put("kind", kind)
            if (kind == "video") {
                // Un video diretto: l'inizio si tiene su disco. Prima volta: si guarda dalla rete e intanto si scarica;
                // dalla seconda, dal disco (e se non parte, la pagina torna all'indirizzo vero)
                val cached = SaverVideoCache.file(context, src)
                if (cached != null) item.put("src", "$CACHE_PATH${cached.name}?t=$token").put("fallback", src)
                else SaverVideoCache.ensure(context, src)
            }
            items.put(item)
        }
        return JSONObject()
            .put("token", token)
            .put("items", items)
            .put("sound", sound)
            .put("fit", SaverSettings.fit(context, screen))
            .put("interval", SaverSettings.interval(context, screen))
            .put("shuffle", SaverSettings.shuffle(context, screen))
            .put("info", if (clockOnly) "weather" else SaverSettings.info(context, screen).key)
            .put("music", !clockOnly && SaverSettings.music(context, screen))
            .put("locale", AppLocale.wrap(context).resources.configuration.locales[0].toLanguageTag())
            .put("hour12", !DateFormat.is24HourFormat(context))
    }
}
