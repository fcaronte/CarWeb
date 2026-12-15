// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.saver

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.fcaronte.aabrowser.settings.AppSettings
import org.json.JSONArray
import org.json.JSONObject

class SaverLink(val name: String, val url: String)

/** Le scelte del salvaschermo, in un file di preferenze suo (entra nel backup esportato; le foto copiate no). */
object SaverSettings {
    const val PREFS = "screensaver"
    val INTERVALS = listOf(10, 30, 60, 300)
    /** Come foto e video stanno nello schermo: automatico, interi, riempiendolo (tagliati) o allungati. */
    val FITS = listOf("auto", "contain", "cover", "fill")
    /** Le attese senza tocchi tra cui scegliere, in secondi. */
    val DELAYS = listOf(15, 30, 60, 120, 180, 300, 600, 900, 1800)
    private const val MAX_LINKS = 20
    /** Nessun file scelto: girano tutti. */
    const val ALL_FILES = "all"

    private fun prefs(context: Context): SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun type(context: Context, screen: SaverScreen) = SaverType.of(prefs(context).getString("type_${screen.key}", null))
    fun setType(context: Context, screen: SaverScreen, value: SaverType) = prefs(context).edit { putString("type_${screen.key}", value.key) }

    fun delay(context: Context, screen: SaverScreen) =
        prefs(context).getInt("wait_${screen.key}", 120).takeIf { it in DELAYS } ?: 120
    fun setDelay(context: Context, screen: SaverScreen, seconds: Int) = prefs(context).edit { putInt("wait_${screen.key}", seconds) }

    /** Le informazioni sopra il salvaschermo. Senza una scelta: con il meteo, se il meteo è già acceso e ha il permesso. */
    fun info(context: Context, screen: SaverScreen): SaverInfo {
        val chosen = prefs(context).getString("info_${screen.key}", null)
        return if (chosen == null && AppSettings.weatherReady(context)) SaverInfo.WEATHER else SaverInfo.of(chosen)
    }
    fun setInfo(context: Context, screen: SaverScreen, value: SaverInfo) = prefs(context).edit { putString("info_${screen.key}", value.key) }

    /** Gli indirizzi salvati: l'elenco è in comune, ogni schermata sceglie il suo. */
    fun links(context: Context): List<SaverLink> = runCatching {
        val array = JSONArray(prefs(context).getString("links", "[]"))
        List(array.length()) { array.getJSONObject(it).let { link -> SaverLink(link.getString("name"), link.getString("url")) } }
    }.getOrDefault(emptyList())

    private fun saveLinks(context: Context, links: List<SaverLink>) = prefs(context).edit {
        val array = JSONArray()
        links.forEach { array.put(JSONObject().put("name", it.name).put("url", it.url)) }
        putString("links", array.toString())
    }

    /** Aggiunge l'indirizzo (o gli cambia nome, se c'è già); senza nome si vede l'indirizzo. */
    fun addLink(context: Context, name: String, url: String) {
        val others = links(context).filter { it.url != url }
        saveLinks(context, (others + SaverLink(name.ifEmpty { url.substringAfter("://").removePrefix("www.") }, url)).takeLast(MAX_LINKS))
    }

    fun removeLink(context: Context, url: String) = saveLinks(context, links(context).filter { it.url != url })

    /** L'indirizzo di questa schermata: quello scelto, [ALL_FILES] (tutti a rotazione), altrimenti il primo dell'elenco. */
    fun url(context: Context, screen: SaverScreen): String {
        val links = links(context)
        val chosen = prefs(context).getString("url_${screen.key}", null)
        if (chosen == ALL_FILES && links.size > 1) return ALL_FILES
        return links.firstOrNull { it.url == chosen }?.url ?: links.firstOrNull()?.url.orEmpty()
    }

    /** Gli indirizzi da mostrare: uno solo, o tutti quelli salvati se la scelta è «tutti a rotazione». */
    fun urls(context: Context, screen: SaverScreen): List<String> {
        val chosen = url(context, screen)
        return if (chosen == ALL_FILES) links(context).map { it.url } else listOfNotNull(chosen.takeIf { it.isNotEmpty() })
    }

    /** Parte solo nella home di quella schermata (spento di serie: parte ovunque). */
    fun homeOnly(context: Context, screen: SaverScreen) = prefs(context).getBoolean("home_only_${screen.key}", false)
    fun setHomeOnly(context: Context, screen: SaverScreen, value: Boolean) = prefs(context).edit { putBoolean("home_only_${screen.key}", value) }

    /** Con l'audio dei video (foto e video dell'utente, indirizzi): spento di serie. */
    fun sound(context: Context, screen: SaverScreen) = prefs(context).getBoolean("sound_${screen.key}", false)
    fun setSound(context: Context, screen: SaverScreen, value: Boolean) = prefs(context).edit { putBoolean("sound_${screen.key}", value) }

    fun setUrl(context: Context, screen: SaverScreen, value: String) = prefs(context).edit { putString("url_${screen.key}", value) }

    /** Il file di questa schermata, o [ALL_FILES]; uno che non c'è più vale come tutti. */
    fun file(context: Context, screen: SaverScreen): String {
        val chosen = storedFile(context, screen)
        return chosen?.takeIf { name -> SaverFiles.list(context).any { it.name == name } } ?: ALL_FILES
    }

    fun storedFile(context: Context, screen: SaverScreen) = prefs(context).getString("file_${screen.key}", null)

    fun setFile(context: Context, screen: SaverScreen, value: String) = prefs(context).edit { putString("file_${screen.key}", value) }

    fun fit(context: Context, screen: SaverScreen) =
        prefs(context).getString("fit_${screen.key}", null)?.takeIf { it in FITS } ?: "auto"
    fun setFit(context: Context, screen: SaverScreen, value: String) = prefs(context).edit { putString("fit_${screen.key}", value) }

    fun interval(context: Context, screen: SaverScreen) = prefs(context).getInt("interval_${screen.key}", 30)
    fun setInterval(context: Context, screen: SaverScreen, seconds: Int) = prefs(context).edit { putInt("interval_${screen.key}", seconds) }

    fun shuffle(context: Context, screen: SaverScreen) = prefs(context).getBoolean("shuffle_${screen.key}", false)
    fun setShuffle(context: Context, screen: SaverScreen, value: Boolean) = prefs(context).edit { putBoolean("shuffle_${screen.key}", value) }
}
