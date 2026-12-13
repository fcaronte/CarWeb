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

    fun config(context: Context, screen: SaverScreen, token: String): JSONObject {
        val type = SaverSettings.type(context, screen)
        val items = JSONArray()
        val chosen = SaverSettings.file(context, screen)
        if (type == SaverType.MEDIA) SaverFiles.list(context).filter { chosen == SaverSettings.ALL_FILES || it.name == chosen }.forEach {
            items.put(JSONObject().put("src", "$FILE_PATH${it.name}?t=$token").put("video", SaverFiles.isVideo(it)))
        }
        val address = SaverSettings.url(context, screen)
        val link = if (type == SaverType.URL && address.isNotEmpty()) SaverAddress.resolve(address) else null
        return JSONObject()
            .put("token", token)
            .put("items", items)
            .put("link", link?.let { JSONObject().put("kind", it.first).put("src", it.second) } ?: JSONObject.NULL)
            .put("fit", SaverSettings.fit(context, screen))
            .put("interval", SaverSettings.interval(context, screen))
            .put("shuffle", SaverSettings.shuffle(context, screen))
            .put("info", SaverSettings.info(context, screen).key)
            .put("locale", AppLocale.wrap(context).resources.configuration.locales[0].toLanguageTag())
            .put("hour12", !DateFormat.is24HourFormat(context))
    }
}
