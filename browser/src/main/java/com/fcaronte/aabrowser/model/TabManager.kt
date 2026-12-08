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

    // Scheda affiancata (pagina web) nello schermo diviso della Main: una scheda fissata a fianco, indipendente da
    // quale sia la scheda attiva (utente, 06/12/2026: "quando attivo la split quella pagina rimanga fissata a
    // destra e il resto dell'app vada avanti nello spazio a disposizione" - come lo schermo diviso con l'app del
    // telefono). Niente "ultima scheda non affiancata" da ricordare: lo spazio libero mostra semplicemente la
    // scheda attiva, qualunque essa sia, mentre quella fissata resta ferma; se l'attiva è proprio quella fissata
    // (l'utente l'ha selezionata direttamente) sideBySidePartnerId() non restituisce compagna e si torna a
    // schermo intero finché non si passa a un'altra scheda
    private var sideBySidePartner by mutableStateOf<String?>(null)

    /** True se l'affiancamento è acceso (una scheda è fissata a fianco), a prescindere da quale sia la scheda attiva. */
    fun isSideBySideOn(): Boolean = sideBySidePartner != null

    /** La scheda da mostrare a fianco di quella attiva, se è fissata e non è proprio la scheda attiva. */
    fun sideBySidePartnerId(): String? {
        val partner = sideBySidePartner?.takeIf { id -> tabs.any { it.id == id } } ?: return null
        return partner.takeIf { it != activeTab?.id }
    }

    /** Fissa [id] come scheda affiancata, sostituendo quella di prima se c'era. */
    fun pinSideBySide(id: String) {
        if (tabs.any { it.id == id }) sideBySidePartner = id
    }

    /** «Affianca» o «Togli dal fianco» per la scheda [index], dal gestore delle schede. */
    fun toggleSideBySide(index: Int) {
        val target = tabs.getOrNull(index) ?: return
        if (sideBySidePartner == target.id) clearSideBySide() else sideBySidePartner = target.id
    }

    fun clearSideBySide() {
        sideBySidePartner = null
    }

    fun isSideBySide(id: String): Boolean = sideBySidePartner == id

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

    /**
     * La pagina iniziale ha trovato una scheda dello stesso sito appena precaricata da un altro preferito (per esempio
     * YouTube, e la pagina iniziale è una playlist): la scheda prende l'indirizzo e le scelte di [favorite], che altrimenti
     * non si apriva mai. Solo per schede appena precaricate, non ancora disegnate: mai per quelle che l'utente sta usando.
     */
    fun showStartFavorite(index: Int, favorite: FavoriteSite) {
        val tab = tabs.getOrNull(index) ?: return
        if (tab.url == favorite.url) return
        tabs[index] = tab.copy(
            url = favorite.url,
            title = favorite.name,
            faviconUrl = favorite.faviconUrl,
            desktopModeOverride = favorite.isDesktopMode,
            mobileZoomOverride = favorite.mobileZoom,
            desktopZoomOverride = favorite.desktopZoom
        )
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

    /**
     * Sostituisce indirizzo e titolo di una scheda che già esiste, senza chiuderla e riaprirne un'altra: lo stesso
     * `WebView` resta attaccato (la sua `LaunchedEffect(url)` in [com.fcaronte.aabrowser.ui.BrowserScreen] fa il
     * `loadUrl` da sola) e niente preferenze del sito di prima (desktop, zoom) resta sulla pagina nuova.
     * [closeTab] + [addTab] per lo stesso scopo distrugge e ricrea la scheda: nella finestra nascosta della ripresa
     * automatica ([com.fcaronte.aabrowser.mediaservice.ResumeHost]) questo capitava a pochi millisecondi dall'apertura
     * della scheda, prima che disegnasse il primo fotogramma, e la ripresa non partiva più (impostando come pagina
     * iniziale un sito dello stesso host della pagina da riprendere, per esempio un mix di YouTube: segnalato
     * dall'utente, 05/12/2026).
     */
    fun replaceTabContent(id: String, url: String, title: String) {
        val index = tabs.indexOfFirst { it.id == id }
        if (index != -1) {
            tabs[index] = tabs[index].copy(
                url = url, title = title, faviconUrl = null,
                desktopModeOverride = null, mobileZoomOverride = null, desktopZoomOverride = null
            )
        }
    }

    fun closeTab(index: Int) {
        if (index in tabs.indices) {
            if (tabs[index].id == sideBySidePartner) clearSideBySide()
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
        clearSideBySide()
    }
}