package com.fcaronte.aabrowser.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WideSyncTest {
    @Test
    fun `same youtube video whatever the point and the host`() {
        assertTrue(WideSync.sameVideo("https://m.youtube.com/watch?v=abc&list=x&t=10s", "https://www.youtube.com/watch?v=abc"))
        assertFalse(WideSync.sameVideo("https://m.youtube.com/watch?v=abc&list=x", "https://m.youtube.com/watch?v=def&list=x"))
        assertFalse(WideSync.sameVideo("https://m.youtube.com/", "https://m.youtube.com/watch?v=abc"))
        assertTrue(WideSync.sameVideo("https://www.example.com/film/", "https://example.com/film"))
    }

    @Test
    fun `the point replaces the one in the address`() {
        assertEquals("https://m.youtube.com/watch?v=abc&t=90s", WideSync.urlAt("https://m.youtube.com/watch?t=5s&v=abc", 90))
        assertEquals("https://m.youtube.com/watch?v=abc&list=x&t=90s", WideSync.urlAt("https://m.youtube.com/watch?v=abc&list=x&t=5s", 90))
        assertEquals("https://example.com/film", WideSync.urlAt("https://example.com/film", 90))
    }

    @Test
    fun `app pages and spotify are not mirrored`() {
        assertFalse(WideSync.canMirror("https://player.local/radio"))
        assertFalse(WideSync.canMirror("https://open.spotify.com/"))
        assertTrue(WideSync.canMirror("https://m.youtube.com/watch?v=abc"))
    }
}
