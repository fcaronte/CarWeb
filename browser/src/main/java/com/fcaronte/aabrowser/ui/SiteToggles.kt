package com.fcaronte.aabrowser.ui
import androidx.compose.ui.platform.LocalContext
import com.fcaronte.aabrowser.model.TabState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.adblock.AdBlockHost
import com.fcaronte.aabrowser.web.DesktopModeSites
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.web.UrlUtils
import com.fcaronte.aabrowser.web.WebViewScriptRouter

/** The AdBlock shield and the desktop/mobile choice for the active tab's site, with their toggles (tab bar and radial menu). */
internal class SiteToggles(
    val adBlockOff: Boolean?,
    val toggleAdBlock: () -> Unit,
    val desktopModeOn: Boolean?,
    val toggleDesktopMode: () -> Unit,
)

@Composable
internal fun rememberSiteToggles(
    activeTab: TabState?,
    showFeedback: (String?) -> Unit,
    reloadPage: () -> Unit,
    onInteraction: () -> Unit,
): SiteToggles {
    val context = LocalContext.current
            // Scudo dell'AdBlock per il sito della scheda attiva (barra schede e menu), come nella Wide:
            // null = niente sito (pagina locale), true = sito in whitelist (AdBlock spento)
            val adBlockSite = activeTab?.url
?.takeIf { UrlUtils.isWebUrl(it) && !LocalPlayer.isPlayerUrl(it) }
?.let { AdBlockHost.siteKey(it.toUri().host) }
            val whitelistVersion by AdBlockHost.whitelistVersion
            val adBlockOff = remember(adBlockSite, whitelistVersion) {
adBlockSite?.let { AdBlockHost.isWhitelisted(it) }
            }
            val adBlockOffMsg = adBlockSite?.let { stringResource(R.string.adblock_site_off, it) }
            val adBlockOnMsg = adBlockSite?.let { stringResource(R.string.adblock_site_on, it) }
            val toggleAdBlock: () -> Unit = {
adBlockSite?.let { site ->
    val disable = !AdBlockHost.isWhitelisted(site)
    if (disable) AdBlockHost.addToWhitelist(site) else AdBlockHost.removeFromWhitelist(site)
    showFeedback(if (disable) adBlockOffMsg else adBlockOnMsg)
    reloadPage()
}
onInteraction()
            }
            val desktopModeSite = activeTab?.url
?.takeIf {
    UrlUtils.isWebUrl(it) &&
            !LocalPlayer.isPlayerUrl(it) &&
            !WebViewScriptRouter.isDesktopRequired(it)
}
?.let { DesktopModeSites.siteKey(it.toUri().host) }
            val desktopModeSitesVersion by DesktopModeSites.version
            val desktopModeOn = remember(
activeTab?.url,
activeTab?.desktopModeOverride,
desktopModeSitesVersion
            ) {
desktopModeSite?.let {
    DesktopModeSites.isEnabledForUrl(
        activeTab?.url,
        activeTab?.desktopModeOverride
    )
}
            }
            val desktopModeOffMsg =
desktopModeSite?.let { stringResource(R.string.desktop_mode_site_off, it) }
            val desktopModeOnMsg =
desktopModeSite?.let { stringResource(R.string.desktop_mode_site_on, it) }
            val desktopModeRequiredMsg = stringResource(R.string.desktop_mode_required_notice)

            val toggleDesktopMode: () -> Unit = {
val site = desktopModeSite
val isEnabled = desktopModeOn
val activeUrl = activeTab?.url
if (activeUrl != null && WebViewScriptRouter.isDesktopRequired(activeUrl)) {
    showFeedback(desktopModeRequiredMsg)
} else if (site != null && isEnabled != null) {
    val enable = !isEnabled
    // Senza scelta per il sito vale il preferito della scheda, altrimenti mobile
    DesktopModeSites.setOverride(
        context, site, enable,
        baseline = activeTab?.desktopModeOverride ?: false
    )
    showFeedback(if (enable) desktopModeOnMsg else desktopModeOffMsg)
}
onInteraction()
            }
    return SiteToggles(adBlockOff, toggleAdBlock, desktopModeOn, toggleDesktopMode)
}
