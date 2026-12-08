package com.fcaronte.aabrowser.model

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class TabManagerTest {
    @After
    fun tearDown() = TabManager.closeAllTabs()

    @Test
    fun `the start favorite takes the preloaded tab of the same site`() {
        TabManager.addTab("https://m.youtube.com", "YouTube", setActive = false)
        val playlist = FavoriteSite(id = "6", name = "Playlist", url = "https://www.youtube.com/playlist?list=abc")

        TabManager.showStartFavorite(0, playlist)

        assertEquals(1, TabManager.tabs.size)
        assertEquals(playlist.url, TabManager.tabs[0].url)
        assertEquals("Playlist", TabManager.tabs[0].title)
    }
}
