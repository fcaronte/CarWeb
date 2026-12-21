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
@Suppress("UNUSED_PARAMETER") // [screen]: tutto è in comune tra le schermate, salvo su quali valga (type)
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

    private fun prefs(context: Context): SharedPreferences {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("shared_v1", false)) migrate(prefs)
        return prefs
    }

    private val SHARED = listOf("wait", "info", "url", "home_only", "sound", "music", "file", "fit", "interval", "shuffle")

    /**
     * Fino alla 3.3 ogni schermata aveva le sue scelte (`type_main`, `wait_wide`…): ora sono in comune. Si tengono quelle della
     * Main, se il salvaschermo era acceso lì, altrimenti quelle della Wide; «su quali schermate» viene da dove era acceso.
     * Anche un file di backup di prima si legge così (il ripristino svuota il file, quindi la migrazione si rifà).
     */
    private fun migrate(prefs: SharedPreferences) {
        val all = prefs.all
        val mainOn = SaverType.of(all["type_main"] as? String) != SaverType.OFF
        val wideOn = SaverType.of(all["type_wide"] as? String) != SaverType.OFF
        val first = if (!mainOn && wideOn) "wide" else "main"
        val second = if (first == "main") "wide" else "main"
        prefs.edit {
            val legacyType = all["type_$first"] as? String
            if (legacyType != null) putString("type", legacyType)
            putString("scope", when { mainOn && wideOn -> "both"; wideOn -> "wide"; mainOn -> "main"; else -> "both" })
            SHARED.forEach { key ->
                when (val value = all["${key}_$first"] ?: all["${key}_$second"]) {
                    is String -> putString(key, value)
                    is Int -> putInt(key, value)
                    is Boolean -> putBoolean(key, value)
                }
            }
            putBoolean("shared_v1", true)
        }
    }

    /** Il tipo scelto (uguale per le due schermate), e su quali schermate vale: «main», «wide» o «both». */
    fun chosenType(context: Context) = SaverType.of(prefs(context).getString("type", null))
    fun setType(context: Context, value: SaverType) = prefs(context).edit { putString("type", value.key) }

    /** Parte da solo anche sullo schermo del dispositivo (smartphone, stereo Android), non solo su quelli dell'auto: spento di serie. */
    fun onDevice(context: Context) = prefs(context).getBoolean("on_device", false)
    fun setOnDevice(context: Context, value: Boolean) = prefs(context).edit { putBoolean("on_device", value) }

    /** Il salvaschermo va anche sul quadro strumenti (cockpit), se l'auto ce l'ha e la modalità passeggero è accesa: spento di serie. */
    fun onCockpit(context: Context) = prefs(context).getBoolean("on_cockpit", false)
    fun setOnCockpit(context: Context, value: Boolean) = prefs(context).edit { putBoolean("on_cockpit", value) }

    val SCOPES = listOf("both", "main", "wide")
    fun scope(context: Context) = prefs(context).getString("scope", null)?.takeIf { it in SCOPES } ?: "both"
    fun setScope(context: Context, value: String) = prefs(context).edit { putString("scope", value) }

    /** Il tipo che vale per questa schermata: spento se il salvaschermo non è attivo su di lei. */
    fun type(context: Context, screen: SaverScreen): SaverType {
        val scope = scope(context)
        return if (scope == "both" || scope == screen.key) chosenType(context) else SaverType.OFF
    }

    fun delay(context: Context, screen: SaverScreen) =
        prefs(context).getInt("wait", 120).takeIf { it in DELAYS } ?: 120
    fun setDelay(context: Context, screen: SaverScreen, seconds: Int) = prefs(context).edit { putInt("wait", seconds) }

    /** Le informazioni sopra il salvaschermo. Senza una scelta: con il meteo, se il meteo è già acceso e ha il permesso. */
    fun info(context: Context, screen: SaverScreen): SaverInfo {
        val chosen = prefs(context).getString("info", null)
        return if (chosen == null && AppSettings.weatherReady(context)) SaverInfo.WEATHER else SaverInfo.of(chosen)
    }
    fun setInfo(context: Context, screen: SaverScreen, value: SaverInfo) = prefs(context).edit { putString("info", value.key) }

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
        val chosen = prefs(context).getString("url", null)
        if (chosen == ALL_FILES && links.size > 1) return ALL_FILES
        return links.firstOrNull { it.url == chosen }?.url ?: links.firstOrNull()?.url.orEmpty()
    }

    /** Gli indirizzi da mostrare: uno solo, o tutti quelli salvati se la scelta è «tutti a rotazione». */
    fun urls(context: Context, screen: SaverScreen): List<String> {
        val chosen = url(context, screen)
        return if (chosen == ALL_FILES) links(context).map { it.url } else listOfNotNull(chosen.takeIf { it.isNotEmpty() })
    }

    /** Parte solo nella home di quella schermata (spento di serie: parte ovunque). */
    fun homeOnly(context: Context, screen: SaverScreen) = prefs(context).getBoolean("home_only", false)
    fun setHomeOnly(context: Context, screen: SaverScreen, value: Boolean) = prefs(context).edit { putBoolean("home_only", value) }

    /** Con l'audio dei video (foto e video dell'utente, indirizzi): spento di serie. */
    fun sound(context: Context, screen: SaverScreen) = prefs(context).getBoolean("sound", false)
    fun setSound(context: Context, screen: SaverScreen, value: Boolean) = prefs(context).edit { putBoolean("sound", value) }

    /** La musica in riproduzione sul telefono tra le informazioni del salvaschermo: spento di serie. */
    fun music(context: Context, screen: SaverScreen) = prefs(context).getBoolean("music", false)
    fun setMusic(context: Context, screen: SaverScreen, value: Boolean) = prefs(context).edit { putBoolean("music", value) }

    fun setUrl(context: Context, screen: SaverScreen, value: String) = prefs(context).edit { putString("url", value) }

    /** Il file di questa schermata, o [ALL_FILES]; uno che non c'è più vale come tutti. */
    fun file(context: Context, screen: SaverScreen): String {
        val chosen = storedFile(context, screen)
        return chosen?.takeIf { name -> SaverFiles.list(context).any { it.name == name } } ?: ALL_FILES
    }

    fun storedFile(context: Context, screen: SaverScreen) = prefs(context).getString("file", null)

    fun setFile(context: Context, screen: SaverScreen, value: String) = prefs(context).edit { putString("file", value) }

    fun fit(context: Context, screen: SaverScreen) =
        prefs(context).getString("fit", null)?.takeIf { it in FITS } ?: "auto"
    fun setFit(context: Context, screen: SaverScreen, value: String) = prefs(context).edit { putString("fit", value) }

    fun interval(context: Context, screen: SaverScreen) = prefs(context).getInt("interval", 30)
    fun setInterval(context: Context, screen: SaverScreen, seconds: Int) = prefs(context).edit { putInt("interval", seconds) }

    fun shuffle(context: Context, screen: SaverScreen) = prefs(context).getBoolean("shuffle", false)
    fun setShuffle(context: Context, screen: SaverScreen, value: Boolean) = prefs(context).edit { putBoolean("shuffle", value) }
}
