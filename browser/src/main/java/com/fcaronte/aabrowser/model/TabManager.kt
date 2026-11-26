package com.fcaronte.aabrowser.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.fcaronte.aabrowser.smartphone.VirtualApps
import com.fcaronte.aabrowser.pages.LocalPlayer
import com.fcaronte.aabrowser.voice.VoiceCommands
import java.net.URI
import java.util.UUID

data class TabState(
    val id: String = UUID.randomUUID().toString(),
    val url: String,
    val title: String = "New Tab",
    val faviconUrl: String? = null,
    val isLoading: Boolean = false,
    val desktopModeOverride: Boolean? = null,
    val mobileZoomOverride: Float? = null,
    val desktopZoomOverride: Float? = null
)

object TabManager {
    val tabs = mutableStateListOf<TabState>()
    var activeTabIndex by mutableIntStateOf(-1)
        private set

    val activeTab: TabState?
        get() = if (activeTabIndex in tabs.indices) tabs[activeTabIndex] else null

    // Due pagine web affiancate nello schermo diviso della Main: la scheda attiva e la sua compagna. Vale finché la scheda
    // attiva è una delle due; chiudendo una delle due, o passando a una terza scheda, la coppia finisce
    private var sideBySide by mutableStateOf<Pair<String, String>?>(null)

    /** La scheda affiancata alla scheda attiva, se la coppia è valida (due pagine web, entrambe aperte). */
    fun sideBySidePartnerId(): String? {
        val pair = sideBySide ?: return null
        val active = activeTab?.id ?: return null
        val partner = when (active) {
            pair.first -> pair.second
            pair.second -> pair.first
            else -> return null
        }
        val ok = tabs.any { it.id == partner } && tabs.none { VirtualApps.isAppUrl(it.url) && it.id in pair.toList() }
        return partner.takeIf { ok }
    }

    /** «Affianca» o «Togli dal fianco» per la scheda [index], dal gestore delle schede: la coppia è la scheda attiva e questa. */
    fun toggleSideBySide(index: Int) {
        val target = tabs.getOrNull(index) ?: return
        val active = activeTab ?: return
        if (VirtualApps.isAppUrl(target.url) || VirtualApps.isAppUrl(active.url)) return
        val pair = sideBySide
        if (pair != null && target.id in pair.toList()) {
            sideBySide = null
        } else if (target.id != active.id) {
            sideBySide = active.id to target.id
        }
    }

    fun clearSideBySide() {
        sideBySide = null
    }

    fun isSideBySide(id: String): Boolean = sideBySide?.let { id == it.first || id == it.second } == true

    // La coppia finisce quando la scheda attiva non ne fa più parte
    private fun dropSideBySideIfLeft() {
        val pair = sideBySide ?: return
        if (activeTab?.id !in pair.toList()) sideBySide = null
    }

    fun addTab(
        url: String,
        title: String = "New Tab",
        faviconUrl: String? = null,
        setActive: Boolean = true,
        desktopModeOverride: Boolean? = null,
        mobileZoomOverride: Float? = null,
        desktopZoomOverride: Float? = null
    ): TabState {
        val newTab = TabState(
            url = url,
            title = title,
            faviconUrl = faviconUrl,
            desktopModeOverride = desktopModeOverride,
            mobileZoomOverride = mobileZoomOverride,
            desktopZoomOverride = desktopZoomOverride
        )
        tabs.add(newTab)
        if (setActive) {
            activeTabIndex = tabs.size - 1
            dropSideBySideIfLeft()
        }
        return newTab
    }

    /**
     * Cerca se esiste già una scheda con lo stesso dominio/host o URL.
     * Se esiste fa lo switch a quell'indice, altrimenti crea una nuova scheda.
     */
    fun openOrSwitchTo(
        url: String,
        title: String = "New Tab",
        faviconUrl: String? = null,
        desktopModeOverride: Boolean? = null,
        mobileZoomOverride: Float? = null,
        desktopZoomOverride: Float? = null
    ) {
        val existingIndex = findTabIndexByUrlOrHost(url)
        if (existingIndex != -1) {
            switchTab(existingIndex)
        } else {
            val current = activeTab
            if (current != null && current.url.isEmpty()) {
                updateTabUrl(current.id, url)
                updateTabTitle(current.id, title)
                if (faviconUrl != null) updateTabFavicon(current.id, faviconUrl)
            } else {
                addTab(
                    url = url,
                    title = title,
                    faviconUrl = faviconUrl,
                    setActive = true,
                    desktopModeOverride = desktopModeOverride,
                    mobileZoomOverride = mobileZoomOverride,
                    desktopZoomOverride = desktopZoomOverride
                )
            }
        }
    }

    /**
     * Precarica una lista di preferiti impostando subito i metadati noti (titolo, icona, zoom).
     */
    fun preloadFavorites(favorites: List<FavoriteSite>, limit: Int) {
        val sitesToPreload = favorites.take(limit)
        sitesToPreload.forEach { fav ->
            // Evita di creare duplicati se una scheda esiste già
            if (findTabIndexByUrlOrHost(fav.url) == -1) {
                addTab(
                    url = fav.url,
                    title = fav.name,
                    faviconUrl = fav.faviconUrl,
                    setActive = false,
                    desktopModeOverride = fav.isDesktopMode,
                    mobileZoomOverride = fav.mobileZoom,
                    desktopZoomOverride = fav.desktopZoom
                )
            }
        }
    }

    fun findTabIndexByUrlOrHost(targetUrl: String): Int {
        if (targetUrl.isBlank()) return -1
        // Un'app del telefono (app://pacchetto): la scheda dello stesso pacchetto, mai un sito
        if (VirtualApps.isAppUrl(targetUrl)) return tabs.indexOfFirst { it.url == targetUrl }
        // "Altre App" sta su player.local come Media, TV, Radio e Podcast: non è la scheda di nessuna di loro
        if (LocalPlayer.isAppsUrl(targetUrl)) return tabs.indexOfFirst { LocalPlayer.isAppsUrl(it.url) }
        LocalPlayer.phonePage(targetUrl)?.let { page -> return tabs.indexOfFirst { LocalPlayer.phonePage(it.url) == page } }
        // Media, TV, Radio e Podcast hanno lo stesso host ma sono pagine diverse: il preferito della Radio non deve finire
        // sulla scheda di Media
        VoiceCommands.mediaSectionOf(targetUrl)?.let { section ->
            return tabs.indexOfFirst { VoiceCommands.mediaSectionOf(it.url) == section }
        }
        val targetHost = extractHost(targetUrl)
        if (targetHost.isEmpty()) return -1
        
        return tabs.indexOfFirst { tab ->
            tab.url == targetUrl || extractHost(tab.url) == targetHost
        }
    }

    private fun extractHost(urlStr: String): String {
        return try {
            val uri = URI(urlStr)
            var host = uri.host ?: ""
            if (host.isEmpty() && urlStr.contains("://")) {
                // Fallback per URL malformati ma con schema
                host = urlStr.substringAfter("://").substringBefore("/")
            } else if (host.isEmpty()) {
                host = urlStr.substringBefore("/")
            }
            
            // Normalizzazione: rimuove www. e m. (mobile) per il matching intelligente
            host.lowercase()
                .removePrefix("www.")
                .removePrefix("m.")
                .removePrefix("mobile.")
        } catch (_: Exception) {
            urlStr.lowercase().removePrefix("www.").removePrefix("m.")
        }
    }

    fun closeTab(index: Int) {
        if (index in tabs.indices) {
            val pair = sideBySide
            if (pair != null && tabs[index].id in pair.toList()) sideBySide = null
            removeTabAt(index)
        }
    }

    // La scheda attiva resta la stessa anche se cambia posizione; se si chiude proprio lei si passa
    // a quella alla sua sinistra (alla nuova prima scheda se era la prima)
    private fun removeTabAt(index: Int) {
        val wasActive = index == activeTabIndex
        tabs.removeAt(index)
        when {
            tabs.isEmpty() -> activeTabIndex = -1
            wasActive -> switchTab((index - 1).coerceAtLeast(0))
            index < activeTabIndex -> activeTabIndex--
        }
    }

    fun switchTab(index: Int) {
        if (index in tabs.indices) {
            activeTabIndex = index
            dropSideBySideIfLeft()
        }
    }

    fun updateTabUrl(id: String, newUrl: String) {
        val index = tabs.indexOfFirst { it.id == id }
        if (index != -1) {
            tabs[index] = tabs[index].copy(url = newUrl)
        }
    }

    fun updateTabTitle(id: String, newTitle: String) {
        val index = tabs.indexOfFirst { it.id == id }
        if (index != -1 && newTitle.isNotBlank()) {
            tabs[index] = tabs[index].copy(title = newTitle)
        }
    }

    fun updateTabFavicon(id: String, faviconUrl: String) {
        val index = tabs.indexOfFirst { it.id == id }
        if (index != -1 && faviconUrl.isNotBlank()) {
            tabs[index] = tabs[index].copy(faviconUrl = faviconUrl)
        }
    }

    fun closeAllTabs() {
        tabs.clear()
        activeTabIndex = -1
        sideBySide = null
    }
}