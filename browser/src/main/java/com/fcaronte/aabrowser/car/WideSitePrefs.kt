package com.fcaronte.aabrowser.car
import com.fcaronte.aabrowser.car.WideScreen.Companion.TAG
import com.fcaronte.aabrowser.car.WideScreen.Companion.BACKDROP_JS
import com.fcaronte.aabrowser.car.WideScreen.Companion.FAVORITES_CACHE_MS
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.fcaronte.aabrowser.model.FavoriteSite
import com.fcaronte.aabrowser.model.FavoritesRepository
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.web.DesktopModeSites
import com.fcaronte.aabrowser.web.WebViewScriptRouter
import kotlinx.coroutines.flow.first

/** Per-site choices of the Wide: favorites lookup, desktop user agent, dark mode, backdrop colour. */

/** Desktop o mobile in base al sito (Google, WhatsApp, login, ...). Non tocca la home locale. */
internal fun WideScreen.isDazn(url: String?): Boolean =
    url?.contains("dazn.com", ignoreCase = true) == true

internal fun WideScreen.needsDesktopForUrl(url: String?): Boolean {
    if (url != null && url.startsWith(HomePage.BASE_URL)) return false
    // Come nel Main (DesktopModeSites.wantsDesktop): scelta per il sito, poi preferito, altrimenti mobile;
    // i siti "solo desktop" restano desktop. La scelta per il sito mancava: l'icona cambiava e la pagina no
    return DesktopModeSites.wantsDesktop(url, favoriteFor(url)?.isDesktopMode, daznDesktopForced)
}

/** Host senza "www.": "https://www.dazn.com/it" e "https://dazn.com" sono lo stesso sito. */
internal fun WideScreen.siteHost(url: String?): String? =
    url?.let { Uri.parse(it).host }?.lowercase()?.removePrefix("www.")?.takeIf { it.isNotEmpty() }

// I preferiti si leggono più volte per ogni pagina: basta rileggerli ogni tanto (si modificano dal telefono)
internal fun WideScreen.favorites(): List<FavoriteSite> {
    val now = SystemClock.uptimeMillis()
    favoritesCache?.takeIf { now - favoritesReadAt < FAVORITES_CACHE_MS }?.let { return it }
    val list = try {
        FavoritesRepository(carContext).loadFavorites()
    } catch (e: Exception) {
        Log.e(TAG, "Errore lettura preferiti", e)
        emptyList()
    }
    favoritesCache = list
    favoritesReadAt = now
    return list
}

/**
 * Preferito del sito della pagina: le sue impostazioni (desktop, zoom) valgono anche nella Wide, che a
 * differenza del Main non apre una scheda per preferito. Stesso host o un suo sottodominio
 * (preferito facebook.com, pagina m.facebook.com); vince il più specifico.
 */
internal fun WideScreen.favoriteFor(url: String?): FavoriteSite? {
    val host = siteHost(url) ?: return null
    return favorites()
        .mapNotNull { fav -> siteHost(fav.url)?.let { fav to it } }
        .filter { (_, favHost) -> host == favHost || host.endsWith(".$favHost") }
        .maxByOrNull { (_, favHost) -> favHost.length }
        ?.first
}

internal fun WideScreen.applyUserAgent(view: WebView, url: String?) {
    if (url != null && url.startsWith(HomePage.BASE_URL)) return
    if (needsDesktopForUrl(url)) {
        WebViewScriptRouter.setDesktopUserAgent(view, carContext)
    } else {
        WebViewScriptRouter.setMobileUserAgent(view, carContext)
    }
}

internal fun WideScreen.applyDarkMode(settings: WebSettings) {
    val darkPages = AppSettings.darkPages.value
    if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
        WebSettingsCompat.setForceDark(settings, WebSettingsCompat.FORCE_DARK_ON)
    }
    if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
        WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, darkPages)
    }
    if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK_STRATEGY)) {
        WebSettingsCompat.setForceDarkStrategy(
            settings,
            WebSettingsCompat.DARK_STRATEGY_PREFER_WEB_THEME_OVER_USER_AGENT_DARKENING
        )
    }
}

// ------------------------------------------------------------------
// Video a schermo intero
// ------------------------------------------------------------------

// ------------------------------------------------------------------
// Sfondo che segue il colore della pagina
// ------------------------------------------------------------------

internal fun WideScreen.sampleBackdrop(view: WebView?) {
    view?.evaluateJavascript(BACKDROP_JS) { raw ->
        parseCssColor(raw)?.let { color -> backdrop?.setBackgroundColor(color) }
    }
}

internal fun WideScreen.parseCssColor(raw: String?): Int? {
    val m = Regex("""rgba?\((\d+),\s*(\d+),\s*(\d+)(?:,\s*([\d.]+))?\)""")
        .find(raw ?: return null) ?: return null
    val alpha = m.groupValues[4].toFloatOrNull() ?: 1f
    if (alpha < 0.1f) return Color.WHITE
    return Color.rgb(
        m.groupValues[1].toInt().coerceIn(0, 255),
        m.groupValues[2].toInt().coerceIn(0, 255),
        m.groupValues[3].toInt().coerceIn(0, 255)
    )
}

// ------------------------------------------------------------------
// Misure della visible area (sidebar e inset)
// ------------------------------------------------------------------

internal fun WideScreen.surfaceScale(): Float = (if (surfaceDensity > 0) surfaceDensity.toFloat() else 160f) / 160f

internal fun WideScreen.sidebarSizeScale(): Float = AppSettings.wideSidebarSize.value / 100f
