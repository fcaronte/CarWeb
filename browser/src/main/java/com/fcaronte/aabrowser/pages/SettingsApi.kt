package com.fcaronte.aabrowser.pages

import android.text.format.Formatter
import android.annotation.SuppressLint
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceResponse
import androidx.compose.runtime.snapshots.Snapshot
import com.fcaronte.aabrowser.phone.MessageApps
import com.fcaronte.aabrowser.phone.MessageListener
import com.fcaronte.aabrowser.phone.MessageStore
import com.fcaronte.aabrowser.phone.PhoneMessagesGate
import com.fcaronte.aabrowser.phone.NavCard
import com.fcaronte.aabrowser.BuildConfig
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.phone.PhoneApi
import com.fcaronte.aabrowser.smartphone.ShizukuManager
import com.fcaronte.aabrowser.direct.DirectCertificate
import com.fcaronte.aabrowser.direct.DirectModeService
import com.fcaronte.aabrowser.direct.DirectAndroidAuto
import com.fcaronte.aabrowser.model.FavoritesRepository
import com.fcaronte.aabrowser.settings.AdBlockSettings
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.settings.SearchEngine
import com.fcaronte.aabrowser.settings.SidebarAction
import com.fcaronte.aabrowser.settings.SidebarHost
import com.fcaronte.aabrowser.settings.TabBarAction
import com.fcaronte.aabrowser.settings.TabBarMode
import com.fcaronte.aabrowser.settings.ThemeMode
import com.fcaronte.aabrowser.smartphone.VirtualSplit
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import com.fcaronte.aabrowser.adblock.AdBlockLists
import com.fcaronte.aabrowser.web.SitePermission
import com.fcaronte.aabrowser.web.SitePermissions
import com.fcaronte.aabrowser.web.SponsorBlock
import com.fcaronte.aabrowser.web.SslExceptions
import com.fcaronte.aabrowser.player.IptvSources
import com.fcaronte.aabrowser.settings.AppLocale
import com.fcaronte.aabrowser.settings.AutoOpenFavorite
import com.fcaronte.aabrowser.saver.SaverFiles
import com.fcaronte.aabrowser.saver.SaverInfo
import com.fcaronte.aabrowser.saver.SaverScreen
import com.fcaronte.aabrowser.saver.SaverSettings
import com.fcaronte.aabrowser.saver.SaverTest
import com.fcaronte.aabrowser.saver.SaverType
import com.fcaronte.aabrowser.input.BtInput
import com.fcaronte.aabrowser.settings.CacheSize
import com.fcaronte.aabrowser.update.GitHubRepo
import com.fcaronte.aabrowser.utils.QRCodeUtils
import com.fcaronte.aabrowser.update.UpdateManager
import com.fcaronte.aabrowser.update.WhatsNew

/**
 * Le impostazioni come pagina (https://player.local/settings, assets/player/settings.html): la stessa per la Main, che la
 * mostra in una WebView tutta sua, e per la Wide, che non ha schermate. Come le altre pagine di CarWeb Media i dati vogliono il
 * token che la pagina riceve nel suo HTML (LocalPlayer).
 *
 * Cosa mostrare lo dice [SettingsSchema]; qui ci sono i valori di ora ([values], [data]) e come si scrive ogni scelta
 * ([registry]): la pagina non può cambiare altro che quelle chiavi, con valori controllati. Quello che solo il telefono può
 * fare (selettori di file, finestre per indirizzi e password, riavvio, aprire un link) non passa di qui: lo chiede la pagina
 * al ponte della sua WebView (SettingsWebScreen), e dove il ponte non c'è (la Wide, l'auto) la pagina lo dice.
 */
object SettingsApi {
    /** Cosa deve fare o dire la pagina dopo una scelta o un'azione. */
    internal class Outcome(
        val restart: Boolean = false,
        val permission: String? = null,
        val notice: String? = null,
        val modalTitle: String? = null,
        val modalText: String? = null,
        val cacheLabel: String? = null,
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            if (restart) put("restart", true)
            permission?.let { put("permission", it) }
            notice?.let { put("notice", it) }
            if (modalText != null) put("modal", JSONObject().put("title", modalTitle.orEmpty()).put("text", modalText))
            cacheLabel?.let { put("cacheLabel", it) }
        }
    }

    // ------------------------------------------------------------------
    // Pagina e richieste
    // ------------------------------------------------------------------

    fun page(context: Context, token: String, theme: String): WebResourceResponse {
        val app = AppLocale.wrap(context)
        // Solo quello che serve prima della prima risposta: il resto dei testi arriva con i dati, nella lingua di ora
        val strings = JSONObject()
            .put("title", app.getString(R.string.settings_title))
            .put("back", app.getString(R.string.back_button))
            .put("error", app.getString(R.string.settings_page_error))
        val config = JSONObject().put("token", token).put("strings", strings)
        val html = app.assets.open("player/settings.html").bufferedReader().use { it.readText() }
            .replace("/*AAB_CONFIG*/", "window.AAB_SETTINGS = $config;")
            .replace("/*AAB_THEME*/", theme)
        return response(html.toByteArray(Charsets.UTF_8), "text/html", 200, "OK")
    }

    // Gira sul thread di lavoro di shouldInterceptRequest (qui anche il QR, che è lavoro da thread di lavoro)
    @SuppressLint("ThreadConstraint")
    fun handle(context: Context, path: String, url: Uri): WebResourceResponse? = when (path) {
        "/api/settings/get" -> json(snapshot(context, withCache = true))
        "/api/settings/set" -> {
            val key = url.getQueryParameter("key")
            val value = url.getQueryParameter("value")
            // Dopo la modifica la pagina riceve lo stato com'è davvero (un valore rifiutato non cambia niente)
            val outcome = if (key != null && value != null) apply(context, key, value) else null
            if (outcome != null) json(snapshot(context, withCache = false).put("result", outcome.toJson()))
            else response(ByteArray(0), "text/plain", 400, "Bad Request")
        }
        "/api/settings/do" -> {
            val name = url.getQueryParameter("act")
            val outcome = if (name != null) act(context, name, url.getQueryParameter("arg").orEmpty()) else null
            if (outcome != null) json(snapshot(context, withCache = false).put("result", outcome.toJson()))
            else response(ByteArray(0), "text/plain", 400, "Bad Request")
        }
        // Tutte le app del telefono: solo quando si tocca «Aggiungi un'app», leggerle prende tempo
        "/api/settings/apps" -> json(JSONObject().put("apps", appsJson(if (AppSettings.phoneAvailable()) MessageApps.all(context) else emptyList())))
        "/api/settings/qr" -> qr(context, url.getQueryParameter("link"))
        else -> null
    }

    /** Gli indirizzi che le Impostazioni aprono (telefono) o mostrano come codice QR (auto): per id, mai un indirizzo dalla pagina. */
    fun linkUrl(context: Context, id: String): String? = when (id) {
        "readme" -> GitHubRepo.readmeUrl()
        "faq" -> GitHubRepo.faqUrl()
        "github" -> GitHubRepo.pageUrl()
        "paypal" -> context.getString(R.string.url_paypal)
        "coffee" -> context.getString(R.string.url_buymeacoffee)
        else -> null
    }

    private fun qr(context: Context, link: String?): WebResourceResponse {
        val address = link?.let { linkUrl(context, it) }
        val bitmap = address?.let { QRCodeUtils.generateQRCode(it, 512) }
            ?: return response(ByteArray(0), "text/plain", 404, "Not Found")
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        return response(out.toByteArray(), "image/png", 200, "OK")
    }

    // ------------------------------------------------------------------
    // Scrivere le scelte
    // ------------------------------------------------------------------

    private class Setting(val read: (Context) -> String, val write: (Context, String) -> Outcome?)

    private val OK = Outcome()

    /** "1" / "0" come arrivano dalla pagina; altro = null (rifiutato). */
    internal fun parseFlag(value: String): Boolean? = when (value) {
        "1" -> true
        "0" -> false
        else -> null
    }

    private fun flagText(on: Boolean) = if (on) "1" else "0"

    private fun MutableMap<String, Setting>.flag(key: String, read: () -> Boolean, write: (Context, Boolean) -> Unit) {
        put(key, Setting({ flagText(read()) }) { c, v -> parseFlag(v)?.let { write(c, it); OK } })
    }

    private fun MutableMap<String, Setting>.flagWith(key: String, read: () -> Boolean, write: (Context, Boolean) -> Outcome?) {
        put(key, Setting({ flagText(read()) }) { c, v -> parseFlag(v)?.let { write(c, it) } })
    }

    private fun MutableMap<String, Setting>.pick(key: String, read: () -> String, write: (Context, String) -> Boolean) {
        put(key, Setting({ read() }) { c, v -> if (write(c, v)) OK else null })
    }

    /** Un numero intero di [range], solo i valori che il passo [step] raggiunge partendo dal minimo. */
    private fun MutableMap<String, Setting>.number(
        key: String, range: IntRange, step: Int, read: () -> Int, write: (Context, Int) -> Unit
    ) {
        put(key, Setting({ read().toString() }) { c, v ->
            v.toIntOrNull()?.takeIf { it in range && (it - range.first) % step == 0 }?.let { write(c, it); OK }
        })
    }

    /**
     * Le due righe di «Usa Preferito come pagina iniziale»: `<prefix>_enabled` (acceso sceglie la prima voce dell'elenco,
     * siti e poi app con la stella; spento nessuna) e `<prefix>_favorite`.
     */
    private fun MutableMap<String, Setting>.startPage(prefix: String, selected: () -> String?, select: (Context, String?) -> Unit) {
        put("${prefix}_enabled", Setting({ flagText(selected() != null) }) { c, v ->
            when (parseFlag(v)) {
                true -> {
                    if (selected() != null) OK
                    else autoOpenOptions(c).firstOrNull()?.let { select(c, it.first); OK }
                }
                false -> { select(c, null); OK }
                null -> null
            }
        })
        put("${prefix}_favorite", Setting({ selected().orEmpty() }) { c, v ->
            if (autoOpenOptions(c).any { it.first == v }) { select(c, v); OK } else null
        })
    }

    private val registry: Map<String, Setting> = buildMap {
        // --- App ---
        flag("force_theme", { AppSettings.forceTheme.value }) { c, v -> AppSettings.setForceTheme(c, v) }
        pick("theme_mode", { AppSettings.themeMode.value.name }) { c, v ->
            ThemeMode.entries.firstOrNull { it.name == v }?.also { AppSettings.setThemeMode(c, it) } != null
        }
        flag("tv_guide", { AppSettings.tvGuide.value }) { c, v -> AppSettings.setTvGuide(c, v) }
        flag("dashboard_three_columns", { AppSettings.dashboardThreeColumns.value }) { c, v -> AppSettings.setDashboardThreeColumns(c, v) }
        flag("open_dashboard_on_new_tab", { AppSettings.openDashboardOnNewTab.value }) { c, v -> AppSettings.setOpenDashboardOnNewTab(c, v) }
        // Pagina iniziale, una per la Main e una per la Wide
        startPage("auto_open", { AppSettings.autoOpenFavoriteId.value }) { c, id -> AppSettings.setAutoOpenFavoriteId(c, id) }
        startPage("wide_auto_open", { AppSettings.wideAutoOpenFavoriteId.value }) { c, id -> AppSettings.setWideAutoOpenFavoriteId(c, id) }
        // Schermo diviso all'avvio sull'auto: acceso sceglie la prima app dell'elenco, spento nessuna
        put("split_start_enabled", Setting({ flagText(AppSettings.splitStartApp.value.isNotEmpty()) }) { c, v ->
            when (parseFlag(v)) {
                true -> {
                    if (AppSettings.splitStartApp.value.isNotEmpty()) OK
                    else AutoOpenFavorite.splitOptions(c).firstOrNull()?.let { AppSettings.setSplitStartApp(c, it.first); OK }
                }
                false -> { AppSettings.setSplitStartApp(c, ""); OK }
                null -> null
            }
        })
        put("split_start_app", Setting({ AppSettings.splitStartApp.value }) { c, v ->
            if (AutoOpenFavorite.splitOptions(c).any { it.first == v }) { AppSettings.setSplitStartApp(c, v); OK } else null
        })
        pick("now_playing_bar", { AppSettings.nowPlayingBar.value }) { c, v ->
            (v == "direct" || v == "device" || v == "off").also { if (it) AppSettings.setNowPlayingBar(c, v) }
        }
        pick("split_start_scope", { AppSettings.splitStartScope.value }) { c, v ->
            (v == "direct" || v == "both").also { if (it) AppSettings.setSplitStartScope(c, v) }
        }
        run {
            val screen = SaverScreen.MAIN // tutto in comune: la schermata non conta
            put("saver_on_device", Setting({ flagText(SaverSettings.onDevice(it)) }) { c, v ->
                parseFlag(v)?.let { SaverSettings.setOnDevice(c, it); OK }
            })
            put("saver_on_cockpit", Setting({ flagText(SaverSettings.onCockpit(it)) }) { c, v ->
                parseFlag(v)?.let { SaverSettings.setOnCockpit(c, it); OK }
            })
            put("saver_scope", Setting({ SaverSettings.scope(it) }) { c, v ->
                if (v in SaverSettings.SCOPES) { SaverSettings.setScope(c, v); OK } else null
            })
            put("saver_type", Setting({ SaverSettings.chosenType(it).key }) { c, v ->
                SaverType.entries.firstOrNull { it.key == v }?.let { SaverSettings.setType(c, it); OK }
            })
            put("saver_delay", Setting({ SaverSettings.delay(it, screen).toString() }) { c, v ->
                v.toIntOrNull()?.takeIf { it in SaverSettings.DELAYS }?.let { SaverSettings.setDelay(c, screen, it); OK }
            })
            put("saver_url", Setting({ SaverSettings.url(it, screen) }) { c, v ->
                if (v == SaverSettings.ALL_FILES || SaverSettings.links(c).any { it.url == v }) { SaverSettings.setUrl(c, screen, v); OK } else null
            })
            put("saver_file", Setting({ SaverSettings.file(it, screen) }) { c, v ->
                if (v == SaverSettings.ALL_FILES || SaverFiles.list(c).any { it.name == v }) { SaverSettings.setFile(c, screen, v); OK } else null
            })
            put("saver_fit", Setting({ SaverSettings.fit(it, screen) }) { c, v ->
                if (v in SaverSettings.FITS) { SaverSettings.setFit(c, screen, v); OK } else null
            })
            put("saver_interval", Setting({ SaverSettings.interval(it, screen).toString() }) { c, v ->
                v.toIntOrNull()?.takeIf { it in SaverSettings.INTERVALS }?.let { SaverSettings.setInterval(c, screen, it); OK }
            })
            put("saver_home_only", Setting({ flagText(SaverSettings.homeOnly(it, screen)) }) { c, v ->
                parseFlag(v)?.let { SaverSettings.setHomeOnly(c, screen, it); OK }
            })
            put("saver_sound", Setting({ flagText(SaverSettings.sound(it, screen)) }) { c, v ->
                parseFlag(v)?.let { SaverSettings.setSound(c, screen, it); OK }
            })
            put("saver_music", Setting({ flagText(SaverSettings.music(it, screen)) }) { c, v ->
                parseFlag(v)?.let { SaverSettings.setMusic(c, screen, it); OK }
            })
            put("saver_shuffle", Setting({ flagText(SaverSettings.shuffle(it, screen)) }) { c, v ->
                parseFlag(v)?.let { SaverSettings.setShuffle(c, screen, it); OK }
            })
            put("saver_info", Setting({ SaverSettings.info(it, screen).key }) { c, v ->
                SaverInfo.entries.firstOrNull { it.key == v }?.let {
                    SaverSettings.setInfo(c, screen, it)
                    // Il meteo vuole la posizione: senza il permesso si chiede (sul telefono) o si dice di darlo da lì
                    val located = c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    if (it == SaverInfo.WEATHER && !located) Outcome(permission = "weather") else OK
                }
            })
        }
        flag("car_bottom_margin_on", { AppSettings.carBottomMarginOn.value }) { c, v -> AppSettings.setCarBottomMarginOn(c, v) }
        number("car_bottom_margin", 0..150, 5, { AppSettings.carBottomMargin.value }) { c, n -> AppSettings.setCarBottomMargin(c, n) }
        number("audio_boost", 0..15, 1, { AppSettings.audioBoostDb.value.roundToInt() }) { c, n -> AppSettings.setAudioBoostDb(c, n.toFloat()) }
        flag("autoplay", { AppSettings.autoplayMedia.value }) { c, v -> AppSettings.setAutoplayMedia(c, v) }
        pick("iptv_engine", { AppSettings.iptvEngine.value }) { c, v ->
            if (v in AppSettings.IPTV_ENGINES) {
                AppSettings.setIptvEngine(c, v)
                true
            } else false
        }
        flag("youtube_exoplayer", { AppSettings.youtubeExoplayer.value }) { c, v -> AppSettings.setYoutubeExoplayer(c, v) }
        number("iptv_av_sync", -AppSettings.MAX_AV_SYNC_MS..AppSettings.MAX_AV_SYNC_MS, 50, { AppSettings.iptvAvSyncMs.value }) { c, n -> AppSettings.setIptvAvSyncMs(c, n) }
        flag("auto_fullscreen_enabled", { AppSettings.autoFullscreenEnabled.value }) { c, v -> AppSettings.setAutoFullscreenEnabled(c, v) }
        pick("auto_fullscreen_scope", { AppSettings.autoFullscreenScope.value }) { c, v ->
            if (v in AppSettings.AUTO_FULLSCREEN_SCOPES) {
                AppSettings.setAutoFullscreenScope(c, v)
                true
            } else false
        }
        // Il lettore multimediale e il meteo si applicano al riavvio dell'app: la pagina lo chiede dove può (telefono)
        flagWith("media_player", { AppSettings.mediaPlayerEnabled.value }) { c, v ->
            AppSettings.setMediaPlayerEnabled(c, v)
            Outcome(restart = true)
        }
        flag("player_card_opens_main", { AppSettings.playerCardOpensMain.value }) { c, v -> AppSettings.setPlayerCardOpensMain(c, v) }
        pick("youtube_video_skip", { if (AppSettings.youtubeVideoSkip.value) "skip" else "seek" }) { c, v ->
            if (v == "skip" || v == "seek") { AppSettings.setYouTubeVideoSkip(c, v == "skip"); true } else false
        }
        flag("share_to_carweb", { AppSettings.shareToCarWeb.value }) { c, v -> AppSettings.setShareToCarWeb(c, v) }
        pick("share_always", { if (AppSettings.shareAlways.value) "always" else "car" }) { c, v ->
            if (v == "always" || v == "car") { AppSettings.setShareAlways(c, v == "always"); true } else false
        }
        flagWith("weather_widget", { AppSettings.weatherWidgetEnabled.value && AppSettings.mediaPlayerEnabled.value }) { c, v ->
            if (!AppSettings.mediaPlayerEnabled.value) null
            else {
                AppSettings.setWeatherWidgetEnabled(c, v)
                val located = c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                Outcome(restart = true, permission = if (v && !located) "weather" else null)
            }
        }
        flag("preload_favorites", { AppSettings.preloadFavorites.value }) { c, v -> AppSettings.setPreloadFavorites(c, v) }
        number("preload_favorites_count", 1..8, 1, { AppSettings.preloadFavoritesCount.value }) { c, n -> AppSettings.setPreloadFavoritesCount(c, n) }
        flag("persistent_navigation", { AppSettings.persistentNavigation.value }) { c, v -> AppSettings.setPersistentNavigation(c, v) }
        put("tab_bar_enabled", Setting({ flagText(AppSettings.tabBarMode.value != TabBarMode.OFF) }) { c, v ->
            parseFlag(v)?.let { on ->
                // Già acceso (anche "sempre visibile"): non si cambia la scelta fatta
                // Accendendola, «Nuova scheda apre la home» si accende con lei (21/12/2026, richiesta dell'utente): si può poi spegnere
                if (on && AppSettings.tabBarMode.value == TabBarMode.OFF) {
                    AppSettings.setTabBarMode(c, TabBarMode.ALWAYS_ON)
                    AppSettings.setOpenDashboardOnNewTab(c, true)
                }
                if (!on) AppSettings.setTabBarMode(c, TabBarMode.OFF)
                OK
            }
        })
        pick("tab_bar_actions", { TabBarAction.serialize(AppSettings.tabBarActions.value) }) { c, v ->
            AppSettings.setTabBarActions(c, TabBarAction.parse(v))
            true
        }
        number(
            "tab_bar_visible", 1..TabBarAction.MAX_VISIBLE, 1,
            { TabBarAction.visibleCount(AppSettings.tabBarVisibleCount.value, AppSettings.tabBarActions.value.size) }
        ) { c, n -> AppSettings.setTabBarVisibleCount(c, n) }
        flag("main_dock", { AppSettings.mainDock.value }) { c, v -> AppSettings.setMainDock(c, v) }
        pick("sidebar_actions", { SidebarAction.serialize(AppSettings.sidebarActions.value) }) { c, v ->
            // Home c'è sempre (SidebarAction.parse); un id sconosciuto si salta
            AppSettings.setSidebarActions(c, SidebarAction.parse(v))
            true
        }
        flag("virtual_apps_enabled", { AppSettings.virtualAppsEnabled.value }) { c, v -> AppSettings.setVirtualAppsEnabled(c, v) }
        flag("direct_mode", { AppSettings.directMode.value }) { c, v ->
            // Letto prima di chiudere la sessione: l'autoradio (o l'adattatore) con cui si era collegati in wireless
            val car = com.fcaronte.aabrowser.direct.DirectState.connectedCarAddress
            AppSettings.setDirectMode(c, v)
            // Il certificato si scarica da solo, se non c'è (la parte avanzata ha ancora scarica, importa ed elimina)
            if (v) DirectCertificate.ensureDownloaded(c)
            // Tocco esplicito dell'utente: se serve l'audio senza Shizuku, può chiedere subito la condivisione dello schermo
            com.fcaronte.aabrowser.direct.DirectModeService.apply(c, offerAudioConsent = true)
            // Spenta la modalità diretta, Android Auto torna se l'aveva disattivato CarWeb
            if (!v) com.fcaronte.aabrowser.direct.DirectAndroidAuto.restoreIfNeeded(c)
            if (!v && car != null) com.fcaronte.aabrowser.direct.DirectAndroidAuto.wakeForCar(c)
        }
        flag("direct_dev_server", { AppSettings.directDevServer.value }) { c, v ->
            AppSettings.setDirectDevServer(c, v)
            com.fcaronte.aabrowser.direct.DirectModeService.apply(c, offerAudioConsent = true)
        }
        flag("direct_dev_loopback", { AppSettings.directDevLoopback.value }) { c, v ->
            AppSettings.setDirectDevLoopback(c, v)
            com.fcaronte.aabrowser.direct.DirectModeService.apply(c, offerAudioConsent = true)
        }
        pick("direct_wireless_device", { AppSettings.directWirelessDevice.value }) { c, v ->
            if (v.isEmpty() || btDevices(c).any { it.first.equals(v, ignoreCase = true) }) { AppSettings.setDirectWirelessDevice(c, v); true } else false
        }
        flag("direct_wireless_learn", { AppSettings.directWirelessLearn.value }) { c, v -> AppSettings.setDirectWirelessLearn(c, v) }
        // Scegliere un'auto della lista la fa dimenticare (il valore torna sempre vuoto)
        pick("direct_known_cars", { "" }) { c, v ->
            if (v.isEmpty()) true
            else if (com.fcaronte.aabrowser.direct.DirectCars.isKnown(v)) { com.fcaronte.aabrowser.direct.DirectCars.forget(c, v); true } else false
        }
        pick("direct_handshake", { AppSettings.directHandshake.value }) { c, v ->
            if (v in listOf("auto", "builtin", "adapter")) { AppSettings.setDirectHandshake(c, v); true } else false
        }
        flag("direct_wireless_release_bt", { AppSettings.directWirelessReleaseBt.value }) { c, v -> AppSettings.setDirectWirelessReleaseBt(c, v) }
        pick("direct_wireless_release_bt_car", { AppSettings.directWirelessReleaseBtCar.value }) { c, v ->
            if (v.isEmpty() || btDevices(c).any { it.first.equals(v, ignoreCase = true) }) { AppSettings.setDirectWirelessReleaseBtCar(c, v); true } else false
        }
        flag("direct_cert_auto", { AppSettings.directCertAuto.value }) { c, v -> AppSettings.setDirectCertAuto(c, v); if (v) DirectCertificate.autoRenewIfDue(c, force = true) }
        number("direct_av_offset", -400..600, 10, { AppSettings.directAvOffsetMs.value }) { c, n -> AppSettings.setDirectAvOffsetMs(c, n) }
        // Quale auto sta regolando lo stepper qui sotto: quella collegata ora, o quella scelta a mano senza essere
        // collegati (richiesta dell'utente, 29/11/2026: cambiarli prima di collegarsi non restava memorizzato per
        // nessuna auto, finiva nel valore di base globale)
        pick("direct_dpi_car", { com.fcaronte.aabrowser.direct.DirectCars.dpiEditTarget ?: "" }) { c, v ->
            com.fcaronte.aabrowser.direct.DirectCars.dpiEditTarget = v.ifEmpty { null }
            true
        }
        // Per auto (quella di direct_dpi_car sopra: collegata ora, o scelta a mano); altrimenti il valore di base globale
        number(
            "direct_dpi_percent", 50..200, 5,
            { com.fcaronte.aabrowser.direct.DirectCars.dpiFor(com.fcaronte.aabrowser.direct.DirectCars.dpiTarget()) }
        ) { c, n ->
            val address = com.fcaronte.aabrowser.direct.DirectCars.dpiTarget()
            if (address != null) {
                com.fcaronte.aabrowser.direct.DirectCars.setDpi(c, address, n)
                // Riconnette solo se si sta cambiando l'auto DAVVERO collegata ora: scegliendo a mano un'altra auto
                // (non collegata) non deve far cadere quella in corso
                if (address == com.fcaronte.aabrowser.direct.DirectState.connectedCarAddress) {
                    com.fcaronte.aabrowser.direct.DirectState.applyDensity?.invoke()
                }
            } else {
                AppSettings.setDirectDpiPercent(c, n)
                // Col cavo USB non c'è un indirizzo Bluetooth dell'auto: vale il valore di base, e la sessione in corso va riaperta
                // (registro del 21/12/2026: cambiati i DPI via USB, nessuna riconnessione)
                com.fcaronte.aabrowser.direct.DirectState.applyDensity?.invoke()
            }
        }
        number("direct_phone_volume_percent", 0..100, 10, { AppSettings.directPhoneVolumePercent.value }) { c, n -> AppSettings.setDirectPhoneVolumePercent(c, n) }
        pick("direct_codec", { AppSettings.directCodec.value }) { c, v ->
            if (v == "h264" || v == "h265") { AppSettings.setDirectCodec(c, v); true } else false
        }
        pick("direct_fps_limit", { AppSettings.directFpsLimit.value }) { c, v ->
            if (v == "auto" || v == "30") { AppSettings.setDirectFpsLimit(c, v); true } else false
        }
        pick("direct_resolution", { AppSettings.directResolution.value }) { c, v ->
            if (v in listOf("auto", "highest", "lowest", "800x480", "1280x720", "1920x1080", "2560x1440")) { AppSettings.setDirectResolution(c, v); true } else false
        }
        pick("nav_card", { AppSettings.navCard.value }) { c, v ->
            if (v in listOf("off", "near", "always")) { AppSettings.setNavCard(c, v); true } else false
        }
        pick("nav_card_where", { AppSettings.navCardWhere.value }) { c, v ->
            if (v in listOf("default", "everywhere", "wide")) { AppSettings.setNavCardWhere(c, v); true } else false
        }
        pick("nav_card_position", { AppSettings.navCardPosition.value }) { c, v ->
            if (v in NavCard.Position.values().map { it.value }) { AppSettings.setNavCardPosition(c, v); true } else false
        }
        pick("direct_clock", { AppSettings.directClock.value }) { c, v ->
            if (v in listOf("off", "top_end", "top_start", "top_center", "bottom_center", "bottom_start", "bottom_end")) { AppSettings.setDirectClock(c, v); true } else false
        }
        flag("home_clock", { AppSettings.homeClock.value }) { c, v -> AppSettings.setHomeClock(c, v); com.fcaronte.aabrowser.model.FavoritesRepository.notifyExternalChange() }
        flag("direct_car_mic", { AppSettings.directCarMic.value }) { c, v -> AppSettings.setDirectCarMic(c, v) }
        flag("direct_keep_awake", { AppSettings.directKeepAwake.value }) { c, v -> AppSettings.setDirectKeepAwake(c, v) }
        flag("direct_aa_temporary", { AppSettings.directAndroidAutoTemporary.value }) { c, v -> AppSettings.setDirectAndroidAutoTemporary(c, v) }
        flag("phone_in_android_auto", { AppSettings.phoneInAndroidAuto.value }) { c, v -> AppSettings.setPhoneInAndroidAuto(c, v) }
        flag("phone_voice_confirm", { AppSettings.phoneVoiceConfirm.value }) { c, v -> AppSettings.setPhoneVoiceConfirm(c, v) }
        flag("phone_auto_read", { AppSettings.phoneAutoRead.value }) { c, v -> AppSettings.setPhoneAutoRead(c, v) }
        flag("phone_hide_text", { AppSettings.phoneHideText.value }) { c, v -> AppSettings.setPhoneHideText(c, v) }
        flag("phone_aa_alerts", { AppSettings.phoneAlerts.value }) { c, v -> AppSettings.setPhoneAlerts(c, v) }
        pick("phone_aa_alerts_kind", { if (AppSettings.phoneAlertsCalls.value) "all" else "messages" }) { c, v ->
            if (v == "all" || v == "messages") { AppSettings.setPhoneAlertsCalls(c, v == "all"); true } else false
        }
        flag("phone_aa_alerts_skip_native", { AppSettings.phoneAlertsSkipNative.value }) { c, v -> AppSettings.setPhoneAlertsSkipNative(c, v) }
        pick("phone_aa_alerts_style", { if (AppSettings.phoneAlertsAsNotification.value) "android_auto" else "carweb" }) { c, v ->
            if (v == "carweb" || v == "android_auto") { AppSettings.setPhoneAlertsAsNotification(c, v == "android_auto"); true } else false
        }
        flag("phone_aa_alerts_sound", { AppSettings.phoneAlertsSound.value }) { c, v -> AppSettings.setPhoneAlertsSound(c, v) }
        flag("direct_test_page", { AppSettings.directTestPage.value }) { c, v -> AppSettings.setDirectTestPage(c, v) }
        pick("virtual_standby_style", { if (AppSettings.virtualStandbyDark.value) "black" else "text" }) { c, v ->
            if (v == "text" || v == "black") { AppSettings.setVirtualStandbyDark(c, v == "black"); true } else false
        }
        flag("virtual_system_apps", { AppSettings.virtualSystemApps.value }) { c, v -> AppSettings.setVirtualSystemApps(c, v) }
        flag("virtual_standby", { AppSettings.virtualStandby.value }) { c, v -> AppSettings.setVirtualStandby(c, v) }
        pick("virtual_app_scale", { AppSettings.virtualAppScale.value.toString() }) { c, v ->
            v.toIntOrNull()?.takeIf { it in VIRTUAL_APP_SCALES }?.let { AppSettings.setVirtualAppScale(c, it) } != null
        }
        pick("virtual_app_scale_split", { AppSettings.virtualAppScaleSplit.value.toString() }) { c, v ->
            v.toIntOrNull()?.takeIf { it in listOf(50, 60, 70, 85, 100) }?.let { AppSettings.setVirtualAppScaleSplit(c, it) } != null
        }
        flag("virtual_app_audio_focus", { AppSettings.virtualAppAudioFocus.value }) { c, v -> AppSettings.setVirtualAppAudioFocus(c, v) }
        flag("virtual_split_enabled", { AppSettings.virtualSplitEnabled.value }) { c, v -> AppSettings.setVirtualSplitEnabled(c, v) }
        number(
            "virtual_split_fraction", VirtualSplit.MIN_PERCENT..VirtualSplit.MAX_PERCENT, VirtualSplit.STEP_PERCENT,
            { AppSettings.virtualSplitFraction.value }
        ) { c, n -> AppSettings.setVirtualSplitFraction(c, n) }
        number(
            "virtual_split_fraction_stacked", VirtualSplit.STACKED_MIN_PERCENT..VirtualSplit.STACKED_MAX_PERCENT, VirtualSplit.STEP_PERCENT,
            { AppSettings.virtualSplitFractionStacked.value }
        ) { c, n -> AppSettings.setVirtualSplitFractionStacked(c, n) }
        pick("virtual_split_side", { AppSettings.virtualSplitSide.value.name }) { c, v ->
            VirtualSplit.Side.entries.firstOrNull { it.name == v }?.also { AppSettings.setVirtualSplitSide(c, it) } != null
        }
        number(
            "bt_pointer_speed", BtInput.MIN_SPEED..BtInput.MAX_SPEED, BtInput.SPEED_STEP,
            { AppSettings.btPointerSpeed.value }
        ) { c, n -> AppSettings.setBtPointerSpeed(c, n) }
        number(
            "headunit_dpi", com.fcaronte.aabrowser.direct.HeadUnitScreen.MIN_DPI..com.fcaronte.aabrowser.direct.HeadUnitScreen.MAX_DPI,
            com.fcaronte.aabrowser.direct.HeadUnitScreen.DPI_STEP, { AppSettings.headUnitDpi.value }
        ) { c, n -> AppSettings.setHeadUnitDpi(c, n) }
        pick("headunit_resolution", { AppSettings.headUnitResolution.value }) { c, v ->
            (v in listOf("480", "720", "1080")).also { if (it) AppSettings.setHeadUnitResolution(c, v) }
        }
        // Acceso dopo l'avviso (SettingsSchema): da qui il certificato dell'autoradio si scarica da solo, in un thread suo
        flag("headunit_enabled", { AppSettings.headUnitEnabled.value }) { c, v ->
            AppSettings.setHeadUnitEnabled(c, v)
            if (v) Thread({ runCatching { com.fcaronte.aabrowser.direct.HeadUnitCertificate.ensureDownloaded(c) } }, "carweb-headunit-cert").start()
        }
        flag("headunit_autostart", { AppSettings.headUnitAutostart.value }) { c, v -> AppSettings.setHeadUnitAutostart(c, v) }
        pick("headunit_audio", { AppSettings.headUnitAudio.value }) { c, v ->
            (v in listOf("alarm", "accessibility", "off")).also { if (it) AppSettings.setHeadUnitAudio(c, v) }
        }
        flag("force_english", { AppSettings.forceEnglish.value }) { c, v -> AppSettings.setForceEnglish(c, v) }
        number("ui_scale", 50..150, 5, { (AppSettings.uiScale.value * 100).roundToInt() }) { c, n -> AppSettings.setUiScale(c, n / 100f) }
        flag("custom_search_engine", { AppSettings.customSearchEngine.value }) { c, v -> AppSettings.setCustomSearchEngine(c, v) }
        pick("search_engine", { AppSettings.searchEngine.value.name }) { c, v ->
            SearchEngine.entries.firstOrNull { it.name == v }?.also { AppSettings.setSearchEngine(c, it) } != null
        }

        // --- CarWebWide ---
        flag("wide_reopen_last_page", { AppSettings.wideReopenLastPage.value }) { c, v -> AppSettings.setWideReopenLastPage(c, v) }
        flag("wide_hide_fab_when_sidebar", { AppSettings.wideHideFabWhenSidebar.value }) { c, v -> AppSettings.setWideHideFabWhenSidebar(c, v) }
        flag("wide_sidebar_force_color", { AppSettings.wideSidebarForceColor.value }) { c, v -> AppSettings.setWideSidebarForceColor(c, v) }
        pick("wide_sidebar_color", { if (AppSettings.wideSidebarDark.value) "dark" else "light" }) { c, v ->
            (v == "dark" || v == "light").also { if (it) AppSettings.setWideSidebarDark(c, v == "dark") }
        }
        pick("wide_sidebar_size", { AppSettings.wideSidebarSize.value.toString() }) { c, v ->
            v.toIntOrNull()?.takeIf { it in AppSettings.wideSidebarSizes }?.let { AppSettings.setWideSidebarSize(c, it) } != null
        }

        // --- Modalità passeggero ---
        flag("passenger_mode", { AppSettings.passengerMode.value }) { c, v -> AppSettings.setPassengerMode(c, v) }
        flag("passenger_keyboard", { AppSettings.passengerKeyboard.value }) { c, v -> AppSettings.setPassengerKeyboard(c, v) }

        // --- Pagine web ---
        flag("dark_pages", { AppSettings.darkPages.value }) { c, v -> AppSettings.setDarkPages(c, v) }
        number("desktop_scale", 25..150, 5, { (AppSettings.desktopScale.value * 100).roundToInt() }) { c, n -> AppSettings.setDesktopScale(c, n / 100f) }
        number("display_scale", 25..150, 5, { (AppSettings.displayScale.value * 100).roundToInt() }) { c, n -> AppSettings.setDisplayScale(c, n / 100f) }
        flag("adblock", { AdBlockSettings.isEnabled.value }) { c, v -> AdBlockSettings.setEnabled(c, v) }
        pick("adblock_list", { AdBlockSettings.listKey.value }) { c, v ->
            val known = AdBlockLists.SOURCES.any { it.key == v }
            // Una lista a piacere vuole prima il suo indirizzo (la finestra del telefono)
            val custom = v == AdBlockLists.CUSTOM_KEY && AdBlockSettings.customListUrl.value.isNotBlank()
            if (known || custom) { AdBlockLists.choose(c, v); true } else false
        }
        flag("adblock_youtube", { AdBlockSettings.isYouTubeEnabled.value }) { c, v -> AdBlockSettings.setYouTubeEnabled(c, v) }
        flag("adblock_youtube_prune", { AdBlockSettings.isYouTubePruneEnabled.value }) { c, v -> AdBlockSettings.setYouTubePruneEnabled(c, v) }
        flag("force_max_youtube_quality", { AppSettings.forceMaxYouTubeQuality.value }) { c, v -> AppSettings.setForceMaxYouTubeQuality(c, v) }
        pick("youtube_quality", { AppSettings.youtubeQuality.value }) { c, v ->
            AppSettings.youtubeQualityOptions.any { it.first == v }.also { if (it) AppSettings.setYouTubeQuality(c, v) }
        }
        flag("sponsorblock", { AppSettings.sponsorBlock.value }) { c, v -> AppSettings.setSponsorBlock(c, v) }
        pick("sponsorblock_level", { AppSettings.sponsorBlockLevel.value }) { c, v ->
            (v in SponsorBlock.LEVELS).also { if (it) AppSettings.setSponsorBlockLevel(c, v) }
        }
        flag("multi_window", { AppSettings.multiWindow.value }) { c, v -> AppSettings.setMultiWindow(c, v) }
        flag("auto_site_permissions", { AppSettings.autoSitePermissions.value }) { c, v -> AppSettings.setAutoSitePermissions(c, v) }

        flag("check_updates", { AppSettings.checkUpdates.value }) { c, v ->
            AppSettings.setCheckUpdates(c, v)
            if (!v) UpdateManager.forgetUpdate(c)
        }

        // Solo build di prova: l'aggiornamento come con una versione vecchia (banner, notifica, download)
        put("debug_update_test", Setting({ c -> flagText(BuildConfig.DEBUG && UpdateManager.isTestingOldVersion(c)) }) { c, v ->
            if (!BuildConfig.DEBUG) null else parseFlag(v)?.let { UpdateManager.setTestingOldVersion(c, it); OK }
        })
    }

    /** Le chiavi che la pagina può scrivere (per il test che le confronta con le righe di [SettingsSchema]). */
    internal val settingKeys: Set<String> get() = registry.keys

    private val VIRTUAL_APP_SCALES = listOf(70, 85, 100, 125, 150)

    /** Applica una scelta della pagina; null se la chiave o il valore non sono validi. */
    internal fun apply(context: Context, key: String, value: String): Outcome? {
        val outcome = registry[key]?.write?.invoke(context, value)
        // Scritto fuori dalla UI di Compose (qui, o nella Wide senza nessuna schermata aperta): chi osserva lo stato lo sa solo
        // dopo la notifica, e la Wide si riadatta da lì (il dock si ricostruisce, la dimensione cambia)
        if (outcome != null) Snapshot.sendApplyNotifications()
        return outcome
    }

    // ------------------------------------------------------------------
    // Azioni (pulsanti)
    // ------------------------------------------------------------------

    /** Un'azione di un pulsante; null se il nome o l'argomento non sono validi. */
    internal fun act(context: Context, name: String, arg: String): Outcome? {
        val app = AppLocale.wrap(context)
        return when (name) {
            "favorites_reset" -> {
                FavoritesRepository(app).resetToDefaults()
                FavoritesRepository.notifyExternalChange()
                Outcome(notice = app.getString(R.string.status_loaded))
            }
            "favorites_add_defaults" -> {
                val added = FavoritesRepository(app).addMissingDefaults()
                if (added > 0) FavoritesRepository.notifyExternalChange()
                Outcome(
                    notice = if (added > 0) app.resources.getQuantityString(R.plurals.favorites_added_count, added, added)
                    else app.getString(R.string.no_new_favorites)
                )
            }
            "saver_url_remove" -> {
                SaverSettings.removeLink(context, arg.substringAfter('|'))
                OK
            }
            "saver_file_remove" -> {
                SaverFiles.remove(context, arg.substringAfter('|'))
                OK
            }
            "saver_test" -> when {
                SaverSettings.chosenType(context) == SaverType.OFF -> Outcome(notice = app.getString(R.string.saver_test_off))
                // Prova ogni schermata su cui è attivo: basta che una sia aperta
                SaverScreen.entries.filter { SaverSettings.type(context, it) != SaverType.OFF }.map { SaverTest.start(it) }.none { it } ->
                    Outcome(notice = app.getString(R.string.saver_test_closed))
                else -> OK
            }
            "saver_clear" -> {
                SaverFiles.clear(context)
                OK
            }
            "iptv_remove" -> {
                val section = sectionOf(arg.substringBefore('|')) ?: return null
                val id = arg.substringAfter('|', "").takeIf { it.isNotEmpty() } ?: return null
                IptvSources.remove(context, section, id)
                OK
            }
            "site_permission_remove" -> {
                val permission = SitePermission.entries.firstOrNull { it.key == arg.substringAfterLast('|') } ?: return null
                val origin = arg.substringBeforeLast('|').takeIf { it.isNotEmpty() } ?: return null
                SitePermissions.init(context)
                SitePermissions.remove(origin, permission)
                OK
            }
            // Punto 7, solo build di prova: la riga non esiste nello schema della release (SettingsSchema.direct), ma
            // il controllo resta anche qui, perché il bridge non deve mai eseguirla se qualcuno la richiamasse comunque
            "headunit_cert_download" -> try {
                com.fcaronte.aabrowser.direct.HeadUnitCertificate.download(context)
                Outcome(notice = app.getString(R.string.headunit_cert_done))
            } catch (error: Exception) {
                Outcome(notice = app.getString(R.string.headunit_cert_failed, error.message ?: error.javaClass.simpleName))
            }
            "headunit_server_on", "headunit_server_off" -> {
                val on = name == "headunit_server_on"
                if (!com.fcaronte.aabrowser.smartphone.ShizukuManager.hasPermission()) {
                    if (on) {
                        Outcome(notice = app.getString(R.string.headunit_server_noshizuku))
                    } else {
                        // Senza Shizuku l'app non può fermare Android Auto: apre la sua scheda di sistema, dove c'è «Arresto forzato»
                        val opened = try {
                            app.startActivity(
                                android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                    .setData(android.net.Uri.parse("package:com.google.android.projection.gearhead"))
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                            true
                        } catch (_: Exception) {
                            false
                        }
                        Outcome(notice = app.getString(if (opened) R.string.headunit_server_forcestop else R.string.headunit_server_noshizuku))
                    }
                } else {
                    val latch = java.util.concurrent.CountDownLatch(1)
                    var done = false
                    var detail = ""
                    com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.setHeadUnitServer(app, on) { ok, text ->
                        if (ok && on && text.startsWith("server on")) com.fcaronte.aabrowser.ui.HeadUnitState.markStarted(app, true)
                        if (ok && !on) com.fcaronte.aabrowser.ui.HeadUnitState.markStarted(app, false)
                        done = ok
                        detail = text
                        latch.countDown()
                    }
                    latch.await(40, java.util.concurrent.TimeUnit.SECONDS)
                    Outcome(
                        notice = if (done) app.getString(if (on) R.string.headunit_server_started else R.string.headunit_server_stopped)
                        else app.getString(R.string.headunit_server_failed, detail.ifBlank { "timeout" })
                    )
                }
            }
            "direct_cert_download" -> try {
                val stored = DirectCertificate.download(context)
                Outcome(notice = app.getString(R.string.direct_cert_done) + " " + directCertInfo(context, app))
            } catch (error: Exception) {
                Outcome(notice = app.getString(R.string.direct_cert_failed, error.message ?: error.javaClass.simpleName))
            }
            // Prova senza messaggi o chiamate vere: finti, solo per vedere le schede sull'auto e la pagina Messaggi
            "phone_alerts_test" -> {
                com.fcaronte.aabrowser.phone.CarAlerts.test(app)
                OK
            }
            "phone_test_message" -> {
                com.fcaronte.aabrowser.phone.MessageStore.injectTest("Mario Rossi", app.getString(R.string.phone_test_text))
                OK
            }
            "phone_test_voice" -> {
                com.fcaronte.aabrowser.phone.MessageStore.injectTest("Mario Rossi", "\u200e\uD83C\uDFA4 " + app.getString(R.string.phone_test_voice_text) + " (0:12)")
                OK
            }
            "phone_test_ringing" -> {
                com.fcaronte.aabrowser.phone.PhoneCalls.simulate(com.fcaronte.aabrowser.phone.PhoneCalls.State.RINGING, "+390212345678", "Mario Rossi")
                OK
            }
            "phone_test_call" -> {
                com.fcaronte.aabrowser.phone.PhoneCalls.simulate(com.fcaronte.aabrowser.phone.PhoneCalls.State.OFFHOOK, "+390212345678", "Mario Rossi")
                OK
            }
            "phone_test_end" -> {
                com.fcaronte.aabrowser.phone.PhoneCalls.simulate(com.fcaronte.aabrowser.phone.PhoneCalls.State.IDLE, "", "")
                OK
            }
            "phone_test_confirm" -> {
                com.fcaronte.aabrowser.phone.PhoneVoice.testDialog(app.getString(R.string.phone_say_calling, "Mario Rossi"))
                OK
            }
            "direct_cert_delete" -> {
                DirectCertificate.delete(context)
                OK
            }
            "direct_aa_disable", "direct_aa_enable", "direct_aa_suspend", "direct_aa_unsuspend" -> {
                val enable = name == "direct_aa_enable"
                if (ShizukuManager.status(context) != ShizukuManager.Status.READY) {
                    Outcome(notice = app.getString(R.string.direct_aa_need_shizuku))
                } else {
                    val done = java.util.concurrent.CountDownLatch(1)
                    var message = ""
                    val finish: (Boolean, String) -> Unit = { ok, reason ->
                        message = if (ok) app.getString(R.string.direct_aa_done) else reason
                        if (ok && enable) DirectAndroidAuto.allowNotifications(context)
                        done.countDown()
                    }
                    if (name.endsWith("suspend")) DirectAndroidAuto.setSuspended(context, name == "direct_aa_suspend", finish)
                    else DirectAndroidAuto.setEnabled(context, enable, finish)
                    done.await(8, java.util.concurrent.TimeUnit.SECONDS)
                    Outcome(notice = message.ifEmpty { app.getString(R.string.direct_aa_need_shizuku) })
                }
            }
            "direct_usb_default", "direct_usb_default_clear" -> {
                if (ShizukuManager.status(context) != ShizukuManager.Status.READY) {
                    Outcome(notice = app.getString(R.string.direct_aa_need_shizuku))
                } else {
                    val done = java.util.concurrent.CountDownLatch(1)
                    var message = app.getString(R.string.direct_aa_need_shizuku)
                    com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.setUsbAccessoryDefault(context, name == "direct_usb_default") { ok, reason ->
                        message = when {
                            ok -> app.getString(R.string.direct_aa_done)
                            reason == com.fcaronte.aabrowser.smartphone.VirtualDisplayService.NO_CABLE -> app.getString(R.string.direct_usb_need_cable)
                            else -> reason
                        }
                        done.countDown()
                    }
                    done.await(8, java.util.concurrent.TimeUnit.SECONDS)
                    Outcome(notice = message)
                }
            }
            "direct_share_grant" -> {
                if (ShizukuManager.status(context) != ShizukuManager.Status.READY) {
                    Outcome(notice = app.getString(R.string.direct_aa_need_shizuku))
                } else {
                    val done = java.util.concurrent.CountDownLatch(1)
                    var message = app.getString(R.string.direct_aa_need_shizuku)
                    com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.allowAutoScreenShare(context) { ok, reason ->
                        message = if (ok) app.getString(R.string.direct_share_done) else app.getString(R.string.direct_share_failed, reason)
                        done.countDown()
                    }
                    done.await(8, java.util.concurrent.TimeUnit.SECONDS)
                    Outcome(notice = message)
                }
            }
            "direct_share_copy" -> {
                val commands = com.fcaronte.aabrowser.direct.AutoScreenShare.commands(context)
                context.getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("CarWeb", commands))
                Outcome(notice = app.getString(R.string.direct_share_copied))
            }
            "direct_wireless_connect" -> {
                // Cavo già collegato: lo si apre adesso, senza un'autoradio Bluetooth scelta
                val usbAccessory = if (AppSettings.directMode.value) DirectModeService.attachedUsbAccessory(context) else null
                if (usbAccessory != null) {
                    DirectModeService.startUsb(context, usbAccessory, manual = true)
                    return Outcome(notice = app.getString(R.string.direct_usb_connecting))
                }
                val address = AppSettings.directWirelessDevice.value
                val missing = com.fcaronte.aabrowser.direct.wireless.WirelessConnector(context, com.fcaronte.aabrowser.direct.DirectLog).missingPermissions()
                // Con «disattiva temporaneamente» Android Auto (anche se è lui il collegato adesso) si spegne prima di collegare
                if (address.isNotEmpty() && missing.isEmpty()) {
                    val disabled = java.util.concurrent.CountDownLatch(1)
                    DirectAndroidAuto.disableForConnection(context) { disabled.countDown() }
                    disabled.await(8, java.util.concurrent.TimeUnit.SECONDS)
                }
                when {
                    address.isEmpty() -> Outcome(notice = app.getString(R.string.direct_wireless_no_device))
                    missing.isNotEmpty() -> Outcome(notice = app.getString(R.string.direct_wireless_missing))
                    // Senza Shizuku l'audio ha bisogno del consenso alla condivisione dello schermo: prima quello, poi il collegamento
                    com.fcaronte.aabrowser.direct.DirectConnectActivity.needsScreenSharing(context) -> {
                        context.startActivity(
                            android.content.Intent(context, com.fcaronte.aabrowser.direct.DirectProjectionActivity::class.java)
                                .putExtra(com.fcaronte.aabrowser.direct.DirectProjectionActivity.EXTRA_ADDRESS, address)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                        Outcome(notice = app.getString(R.string.direct_wireless_connecting))
                    }
                    DirectModeService.connectWireless(context, address) -> Outcome(notice = app.getString(R.string.direct_wireless_connecting))
                    else -> Outcome(notice = app.getString(R.string.direct_wireless_missing))
                }
            }
            "adblock_update" -> {
                AdBlockLists.refresh(context)
                OK
            }
            "whats_new" -> WhatsNew.latest(app)?.let {
                Outcome(modalTitle = app.getString(R.string.whats_new_title, it.versionName), modalText = it.text)
            }
            "cache_size" -> Outcome(cacheLabel = cacheLabel(context, app))
            "clear_data" -> clearData(context, app, arg.split(',').filter { it.isNotEmpty() }.toSet())
            "message_app" -> setMessageApp(context, arg.substringBefore('|'), arg.substringAfter('|'))
            else -> null
        }
    }

    private fun setMessageApp(context: Context, id: String, value: String): Outcome? {
        val on = parseFlag(value) ?: return null
        if (!MessageApps.isApp(context, id)) return null
        MessageApps.set(context, id, on)
        // Le sue notifiche già nella tendina compaiono o spariscono subito
        if (on) MessageListener.instance?.takeIf { PhoneMessagesGate.wanted }?.readActive() else MessageStore.removeApp(id)
        return Outcome()
    }

    private fun appsJson(apps: List<MessageApps.Entry>): JSONArray = JSONArray().apply {
        apps.forEach { put(JSONObject().put("id", it.app).put("label", it.label).put("on", it.on).put("shown", it.shown)) }
    }

    private fun sectionOf(name: String): IptvSources.Section? =
        IptvSources.Section.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }

    private fun clearData(context: Context, app: Context, what: Set<String>): Outcome? {
        if (what.isEmpty() || !what.all { it in CLEARABLE }) return null
        if ("cache" in what) onMain { AppSettings.clearCache(context) }
        if ("cookies" in what) onMain { AppSettings.clearCookies() }
        if ("certificates" in what) SslExceptions.clear(context)
        if ("permissions" in what) SitePermissions.clear(context)
        // In auto non c'è adb per svuotarlo prima di una prova (richiesta dell'utente, 29/11/2026): una spunta a
        // parte in questo stesso elenco, mai automatico insieme alla condivisione (rischio di svuotarlo per sbaglio)
        if ("log" in what) runCatching {
            Runtime.getRuntime().exec(arrayOf("logcat", "-c")).waitFor()
            com.fcaronte.aabrowser.utils.LogRecorder.clear(context)
        }
        return Outcome(notice = app.getString(R.string.data_cleared), cacheLabel = if ("cache" in what) cacheLabel(context, app) else null)
    }

    private val CLEARABLE = setOf("cache", "cookies", "certificates", "permissions", "log")

    private fun cacheLabel(context: Context, app: Context): String = app.getString(R.string.cache_label, CacheSize.calculate(context))

    /** La WebView e i cookie si toccano dal thread principale: la pagina chiede da un thread della WebView e aspetta. */
    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
            return
        }
        val done = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post {
            try {
                block()
            } finally {
                done.countDown()
            }
        }
        done.await(10, TimeUnit.SECONDS)
    }

    // ------------------------------------------------------------------
    // Cosa mostrare
    // ------------------------------------------------------------------

    /** I siti preferiti e le app del telefono con la stella (AutoOpenFavorite), come chiave e nome. */
    private fun autoOpenOptions(context: Context): List<Pair<String, String>> =
        AutoOpenFavorite.options(context, FavoritesRepository(AppLocale.wrap(context)).loadFavorites())

    /** Tutto quello che la pagina disegna e i valori di ora. [withCache]: anche la dimensione della cache (si legge dal disco). */
    internal fun snapshot(context: Context, withCache: Boolean): JSONObject {
        val app = AppLocale.wrap(context)
        val debug = BuildConfig.DEBUG
        return JSONObject()
            .put("strings", strings(app))
            .put("theme", LocalPlayer.themeCss(app))
            .put("sections", SettingsSchemaJson.sections(app, debug))
            .put("values", values(context, app))
            .put("data", data(context, app, withCache))
            .put("footer", footer(app))
    }

    private fun strings(app: Context): JSONObject = JSONObject()
        .put("title", app.getString(R.string.settings_title))
        .put("back", app.getString(R.string.back_button))
        .put("search", app.getString(R.string.settings_search))
        .put("searchApps", app.getString(R.string.phone_apps_search))
        .put("cancel", app.getString(android.R.string.cancel))
        .put("searchNone", app.getString(R.string.settings_search_none))
        .put("needsFirst", app.getString(R.string.settings_search_needs))
        .put("up", app.getString(R.string.tab_bar_action_up))
        .put("down", app.getString(R.string.tab_bar_action_down))
        .put("mainOnly", app.getString(R.string.sidebar_action_main_only))
        .put("error", app.getString(R.string.settings_page_error))
        .put("ok", app.getString(R.string.ok_button))
        .put("close", app.getString(R.string.close_button))
        .put("areYouSure", app.getString(R.string.are_you_sure))
        .put("restartNeeded", app.getString(R.string.settings_restart_needed))
        .put("weatherPermission", app.getString(R.string.weather_permission_toast))
        .put("allowed", app.getString(R.string.site_permission_allowed))
        .put("blocked", app.getString(R.string.site_permission_blocked))
        .put("siteState", app.getString(R.string.site_permission_state))
        .put("siteRemove", app.getString(R.string.site_permission_remove))
        .put("remove", app.getString(R.string.iptv_remove))
        .put("rename", app.getString(R.string.saver_file_rename))
        .put("qrTitle", app.getString(R.string.qr_code_title))
        .put("qrLabel", app.getString(R.string.qr_code_label))
        .put("logsPhoneOnly", app.getString(R.string.share_logs_phone_only))

    private fun footer(app: Context): JSONObject = JSONObject()
        .put("github", app.getString(R.string.settings_footer_github))
        .put("githubLabel", app.getString(R.string.github_label))
        .put("donation", app.getString(R.string.settings_footer_donation))
        .put("paypal", app.getString(R.string.paypal_label))
        .put("coffee", app.getString(R.string.buymeacoffee_label))

    /**
     * Valori che si leggono soltanto: servono alle condizioni, ai riassunti e ai massimi delle righe. Sono qui in un elenco
     * solo perché il test dello schema (SettingsSchemaTest) sappia quali chiavi ci sono oltre a quelle che si scrivono.
     */
    private val derived: Map<String, (Context, Context) -> String> = mapOf(
        "tab_bar_shown_count" to { _, _ -> AppSettings.tabBarActions.value.size.toString() },
        "tab_bar_has_choice" to { _, _ -> flagText(AppSettings.tabBarActions.value.size > 1) },
        "message_apps_count" to { c, _ -> if (AppSettings.phoneAvailable()) MessageApps.shown(c).count { it.on }.toString() else "0" },
        "sidebar_actions_count" to { _, _ -> AppSettings.sidebarActions.value.size.toString() },
        "has_whats_new" to { _, app -> flagText(WhatsNew.latest(app) != null) },
        "split_start_has_options" to { c, _ -> flagText(AutoOpenFavorite.splitOptions(c).isNotEmpty()) },
        "phone_available" to { _, _ -> flagText(AppSettings.phoneAvailable()) },
        "auto_open_has_options" to { c, _ -> flagText(autoOpenOptions(c).isNotEmpty()) },
        "saver_files_info" to { c, app -> app.getString(R.string.saver_files_count, SaverFiles.list(c).size, SaverFiles.MAX_FILES) },
        "saver_has_choice" to { c, _ -> flagText(SaverFiles.list(c).size > 1) },
        "saver_urls_count" to { c, _ -> SaverSettings.links(c).size.toString() },
        "saver_has_urls" to { c, _ -> flagText(SaverSettings.links(c).isNotEmpty()) },
        "saver_has_url_choice" to { c, _ -> flagText(SaverSettings.links(c).size > 1) },
        "saver_rotating" to { c, _ -> flagText(saverRotates(c)) },
        "adblock_custom_url" to { _, _ -> AdBlockSettings.customListUrl.value },
        "adblock_custom_set" to { _, _ -> flagText(AdBlockSettings.customListUrl.value.isNotBlank()) },
        "adblock_list_info" to { _, app -> adBlockInfo(app, AdBlockLists.info.value) },
        "phone_access_info" to { c, app -> app.getString(if (PhoneApi.hasAccess(c)) R.string.phone_access_on else R.string.phone_access_off) },
        "phone_calls_info" to { c, app -> app.getString(if (com.fcaronte.aabrowser.phone.PhoneCalls.missing(c).isEmpty()) R.string.phone_calls_perm_on else R.string.phone_calls_perm_off) },
        "direct_cert_info" to { c, app -> directCertInfo(c, app) },
        "direct_aa_info" to { c, app -> directAndroidAutoInfo(c, app) },
        "direct_audio_info" to { c, app -> directAudioInfo(c, app) },
        "direct_share_info" to { c, app -> directShareInfo(c, app, R.string.direct_share_desc) },
        "vapp_share_info" to { c, app -> directShareInfo(c, app, R.string.vapp_share_desc) },
        "vapp_mirror_a11y_info" to { c, app ->
            app.getString(if (com.fcaronte.aabrowser.smartphone.ScreenMirror.isAccessibilityEnabled(c)) R.string.vapp_mirror_a11y_on else R.string.vapp_mirror_a11y_off) +
                "\n" + app.getString(R.string.vapp_mirror_a11y_desc)
        },
        "vapp_mirror_sys_info" to { c, app ->
            app.getString(if (com.fcaronte.aabrowser.smartphone.ScreenMirror.canWriteSystemSettings(c)) R.string.vapp_mirror_sys_on else R.string.vapp_mirror_sys_off) +
                "\n" + app.getString(R.string.vapp_mirror_sys_desc)
        },
        "vapp_mirror_overlay_info" to { c, app ->
            app.getString(if (com.fcaronte.aabrowser.smartphone.ScreenMirrorDimOverlay.canDrawOverlays(c)) R.string.vapp_mirror_overlay_on else R.string.vapp_mirror_overlay_off) +
                "\n" + app.getString(R.string.vapp_mirror_overlay_desc)
        },
    )

    internal val derivedKeys: Set<String> get() = derived.keys

    /** Le autoradio accoppiate in Bluetooth che offrono Android Auto wireless: (indirizzo, nome). Vuoto senza il permesso. */
    @android.annotation.SuppressLint("MissingPermission")
    private fun btDevices(context: Context): List<Pair<String, String>> = try {
        if (context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= 31
        ) emptyList()
        else com.fcaronte.aabrowser.direct.wireless.WirelessConnector(context, com.fcaronte.aabrowser.direct.DirectLog)
            .findHeadUnits().map { it.address to (it.name ?: it.address) }
    } catch (_: Exception) {
        emptyList()
    }

    private fun directCertInfo(context: Context, app: Context): String {
        val stored = DirectCertificate.stored(context) ?: return app.getString(R.string.direct_cert_none)
        val day = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM, java.util.Locale.getDefault()).format(stored.notAfter)
        return when {
            stored.expired -> app.getString(R.string.direct_cert_expired, day)
            stored.origin == DirectCertificate.Origin.DOWNLOADED -> app.getString(R.string.direct_cert_downloaded, stored.version ?: "", day)
            else -> app.getString(R.string.direct_cert_imported, day)
        }
    }

    /** Come va l'audio verso l'autoradio: con Shizuku (automatico) o con la condivisione dello schermo (un tocco a ogni collegamento). */
    private fun directAudioInfo(context: Context, app: Context): String =
        if (com.fcaronte.aabrowser.smartphone.ShizukuManager.status(context) == com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.READY)
            app.getString(R.string.direct_audio_shizuku)
        else app.getString(R.string.direct_audio_screen_sharing)

    private fun directShareInfo(context: Context, app: Context, desc: Int): String {
        val state = if (com.fcaronte.aabrowser.direct.AutoScreenShare.active(context)) R.string.direct_share_on else R.string.direct_share_off
        return app.getString(state) + "\n" + app.getString(desc)
    }

    private fun directAndroidAutoInfo(context: Context, app: Context): String {
        val state = if (DirectAndroidAuto.suspended(context)) R.string.direct_aa_suspended else when (DirectAndroidAuto.state(context)) {
            DirectAndroidAuto.State.MISSING -> R.string.direct_aa_missing
            DirectAndroidAuto.State.ENABLED -> R.string.direct_aa_on
            DirectAndroidAuto.State.DISABLED -> R.string.direct_aa_off
        }
        return app.getString(state) + "\n" + app.getString(R.string.direct_aa_desc)
    }

    private fun values(context: Context, app: Context): JSONObject {
        val values = JSONObject()
        registry.forEach { (key, setting) -> values.put(key, setting.read(context)) }
        derived.forEach { (key, read) -> values.put(key, read(context, app)) }
        return values
    }

    /** Stato della lista dei siti pubblicitari: fonte, quanti siti, quando è stata scaricata. */
    private fun adBlockInfo(app: Context, info: AdBlockLists.Info): String {
        val locale = app.resources.configuration.locales[0]
        val state = when {
            info.updating -> app.getString(R.string.adblock_lists_updating)
            info.count == 0 -> app.getString(R.string.adblock_lists_none)
            else -> app.getString(
                R.string.adblock_lists_info,
                info.name,
                NumberFormat.getIntegerInstance(locale).format(info.count),
                DateFormat.getDateInstance(DateFormat.SHORT, locale).format(Date(info.updatedAt))
            )
        }
        return if (info.failed) state + " · " + app.getString(R.string.adblock_lists_failed) else state
    }

    // Il gruppo chiuso del salvaschermo dice solo quale tipo è scelto
    /** Il salvaschermo cambia da solo: tutti i file, o tutti gli indirizzi, a rotazione. */
    private fun saverRotates(c: Context) = when (SaverSettings.chosenType(c)) {
        SaverType.MEDIA -> SaverSettings.file(c, SaverScreen.MAIN) == SaverSettings.ALL_FILES
        SaverType.URL -> SaverSettings.url(c, SaverScreen.MAIN) == SaverSettings.ALL_FILES
        else -> false
    }

    private fun options(list: List<Pair<String, String>>) = JSONArray().apply {
        list.forEach { (value, text) -> put(JSONArray().put(value).put(text)) }
    }

    private fun actionsList(app: Context, id: String, label: Int, on: Boolean, essential: Boolean, mainOnly: Boolean) =
        JSONObject().put("id", id).put("label", app.getString(label)).put("on", on).put("essential", essential).put("mainOnly", mainOnly)

    /** Un elenco di una lista di TV, Radio o Podcast: solo nome e tipo, mai indirizzi né password. */
    private fun sourcesList(app: Context, section: IptvSources.Section): JSONArray {
        val isPodcast = section == IptvSources.Section.PODCAST
        return JSONArray().apply {
            IptvSources.list(app, section).forEach { source ->
                put(
                    JSONObject().put("id", source.id).put("title", source.name)
                        .put(
                            "sub",
                            when (source.type) {
                                IptvSources.Type.DEFAULT_M3U -> app.getString(R.string.iptv_source_default)
                                IptvSources.Type.DEFAULT_COUNTRY -> app.getString(R.string.radio_source_default)
                                IptvSources.Type.COUNTRY -> if (isPodcast) "Apple Podcasts" else "Radio Browser"
                                IptvSources.Type.RSS -> "RSS"
                                IptvSources.Type.M3U -> "M3U"
                                IptvSources.Type.LOCAL_M3U -> app.getString(R.string.iptv_source_local_m3u)
                                IptvSources.Type.XTREAM -> "Xtream"
                            }
                        )
                        .put("removable", source.type != IptvSources.Type.DEFAULT_M3U && source.type != IptvSources.Type.DEFAULT_COUNTRY)
                )
            }
        }
    }

    /** Gli elenchi che la pagina disegna: [withCache] = la dimensione della cache si legge dal disco, solo quando serve. */
    private val datasets: Map<String, (Context, Context, Boolean) -> JSONArray> = mapOf(
        "split_start_options" to { c, _, _ -> options(AutoOpenFavorite.splitOptions(c)) },
        "auto_open_options" to { c, _, _ -> options(autoOpenOptions(c)) },
        "saver_url_options" to { c, app, _ ->
            options(listOf(SaverSettings.ALL_FILES to app.getString(R.string.saver_file_all)) + SaverSettings.links(c).map { it.url to it.name })
        },
        "saver_file_options" to { _, app, _ ->
            options(listOf(SaverSettings.ALL_FILES to app.getString(R.string.saver_file_all)) + SaverFiles.labels(app))
        },
        "saver_file_list" to { _, app, _ ->
            JSONArray().apply {
                val files = SaverFiles.list(app).associateBy { it.name }
                SaverFiles.labels(app).forEach { (id, label) ->
                    val file = files[id] ?: return@forEach
                    val size = Formatter.formatShortFileSize(app, file.length())
                    val sub = if (SaverFiles.isVideo(file)) "▶ $size" else size
                    put(JSONObject().put("id", id).put("title", label).put("sub", sub))
                }
            }
        },
        "saver_urls" to { c, _, _ ->
            JSONArray().apply {
                SaverSettings.links(c).forEach { put(JSONObject().put("id", it.url).put("title", it.name).put("sub", it.url)) }
            }
        },
        "direct_known_cars_list" to { _, app, _ ->
            options(listOf("" to app.getString(R.string.direct_known_cars_none)) + com.fcaronte.aabrowser.direct.DirectCars.known().map { it.address to it.name })
        },
        "direct_dpi_car_list" to { _, app, _ ->
            options(listOf("" to app.getString(R.string.direct_dpi_car_none)) + com.fcaronte.aabrowser.direct.DirectCars.known().map { it.address to it.name })
        },
        "direct_bt_devices" to { c, app, _ -> options(listOf("" to app.getString(R.string.direct_wireless_none)) + btDevices(c)) },
        "wide_sidebar_size_options" to { _, _, _ -> options(AppSettings.wideSidebarSizes.map { it.toString() to "$it%" }) },
        "youtube_quality_options" to { _, _, _ -> options(AppSettings.youtubeQualityOptions) },
        "sponsorblock_options" to { _, app, _ ->
            options(
                listOf(
                    SponsorBlock.LEVEL_SPONSOR to app.getString(R.string.sponsorblock_level_sponsor),
                    SponsorBlock.LEVEL_DEFAULT to app.getString(R.string.sponsorblock_level_default),
                    SponsorBlock.LEVEL_ALL to app.getString(R.string.sponsorblock_level_all),
                )
            )
        },
        "adblock_list_options" to { _, app, _ ->
            options(AdBlockLists.SOURCES.map { it.key to it.name } + (AdBlockLists.CUSTOM_KEY to app.getString(R.string.adblock_lists_custom)))
        },
        // I tasti della barra delle schede e della sidebar: prima quelli mostrati, nell'ordine scelto, poi gli altri
        "tab_bar_actions" to { _, app, _ ->
            val shown = AppSettings.tabBarActions.value
            JSONArray().apply {
                (shown + TabBarAction.DEFAULT.filter { it !in shown }).forEach { action ->
                    put(actionsList(app, action.id, action.labelRes, action in shown, essential = false, mainOnly = false))
                }
            }
        },
        "sidebar_actions" to { _, app, _ ->
            val shown = AppSettings.sidebarActions.value
            JSONArray().apply {
                (shown + SidebarAction.ALL.filter { it !in shown }).forEach { action ->
                    put(
                        actionsList(
                            app, action.id, action.labelRes, action in shown,
                            essential = action.essential, mainOnly = !action.availableIn(SidebarHost.WIDE)
                        )
                    )
                }
            }
        },
        "iptv_tv" to { _, app, _ -> sourcesList(app, IptvSources.Section.TV) },
        "iptv_radio" to { _, app, _ -> sourcesList(app, IptvSources.Section.RADIO) },
        "iptv_podcast" to { _, app, _ -> sourcesList(app, IptvSources.Section.PODCAST) },
        // Siti con una scelta: per ognuno i permessi, con il valore (consentito o bloccato)
        "message_apps" to { c, _, _ -> appsJson(if (AppSettings.phoneAvailable()) MessageApps.shown(c) else emptyList()) },
        "site_permissions" to { c, app, _ ->
            JSONArray().apply {
                SitePermissions.sites(c).forEach { (origin, choices) ->
                    put(
                        JSONObject().put("id", origin).put("title", SitePermissions.displayName(origin))
                            .put(
                                "children",
                                JSONArray().apply {
                                    choices.entries.sortedBy { it.key.ordinal }.forEach { (permission, allowed) ->
                                        put(
                                            JSONObject().put("id", permission.key)
                                                .put("label", app.getString(permission.titleRes)).put("allowed", allowed)
                                        )
                                    }
                                }
                            )
                    )
                }
            }
        },
        // Cancella dati: la dimensione della cache si legge dal disco, quindi solo quando serve (la pagina tiene l'ultima)
        "clear_options" to { c, app, withCache ->
            JSONArray().apply {
                put(JSONObject().put("id", "cache").apply { if (withCache) put("label", cacheLabel(c, app)) })
                put(JSONObject().put("id", "cookies").put("label", app.getString(R.string.cookies_label)))
                put(JSONObject().put("id", "certificates").put("label", app.getString(R.string.certificates_label, SslExceptions.count(c))))
                put(JSONObject().put("id", "permissions").put("label", app.getString(R.string.site_permissions_clear_label, SitePermissions.count(c))))
                put(JSONObject().put("id", "log").put("label", app.getString(R.string.log_clear_label)))
            }
        },
    )

    /** Le chiavi degli elenchi che la pagina può chiedere (per il test dello schema). */
    internal val dataKeys: Set<String> get() = datasets.keys

    private fun data(context: Context, app: Context, withCache: Boolean): JSONObject {
        val data = JSONObject()
        datasets.forEach { (key, build) -> data.put(key, build(context, app, withCache)) }
        return data
    }

    // ------------------------------------------------------------------
    // Lo schema come JSON, con i testi nella lingua dell'app
    // ------------------------------------------------------------------


    private fun json(body: JSONObject): WebResourceResponse =
        response(body.toString().toByteArray(Charsets.UTF_8), "application/json", 200, "OK")

    private fun response(bytes: ByteArray, mime: String, status: Int, reason: String): WebResourceResponse =
        WebResourceResponse(
            mime, "utf-8", status, reason,
            mapOf("Cache-Control" to "no-store", "X-Frame-Options" to "DENY"),
            ByteArrayInputStream(bytes)
        )
}
