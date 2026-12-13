package com.fcaronte.aabrowser.saver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SaverTest {
    @Test
    fun startsOnlyAfterTheChosenWaitAndNeverWhenOff() {
        assertFalse(SaverIdle.due(SaverType.OFF, 60, 3_600_000))
        assertFalse(SaverIdle.due(SaverType.DARK, 30, 29_999))
        assertTrue(SaverIdle.due(SaverType.DARK, 30, 30_000))
    }

    @Test
    fun idleIsCountedPerScreenFromTheLastTouch() {
        SaverIdle.touched(SaverScreen.WIDE, 1_000)
        SaverIdle.touched(SaverScreen.MAIN, 5_000)
        assertEquals(9_000, SaverIdle.idle(SaverScreen.WIDE, 10_000))
        assertEquals(5_000, SaverIdle.idle(SaverScreen.MAIN, 10_000))
    }

    @Test
    fun unknownChoicesFallBack() {
        assertEquals(SaverType.OFF, SaverType.of(null))
        assertEquals(SaverInfo.DATE, SaverInfo.of("x"))
    }

    @Test
    fun addressesAreImagesVideosOrPages() {
        assertEquals("image", SaverAddress.resolve("https://a.it/b/Foto.JPG?x=1").first)
        assertEquals("video", SaverAddress.resolve("https://a.it/clip.mp4#t=3").first)
        assertEquals("page", SaverAddress.resolve("https://a.it/clock").first)
        assertEquals("page", SaverAddress.resolve("https://a.it").first)
    }

    @Test
    fun youTubeVideosBecomeTheMutedEmbeddedPlayer() {
        listOf(
            "https://www.youtube.com/watch?v=abcdefghijk&t=4", "https://youtu.be/abcdefghijk",
            "https://m.youtube.com/shorts/abcdefghijk", "https://youtube.com/live/abcdefghijk/"
        ).forEach {
            assertTrue(it, SaverAddress.youTubeEmbed(it)!!.startsWith("https://www.youtube.com/embed/abcdefghijk?autoplay=1&mute=1"))
        }
        assertNull(SaverAddress.youTubeEmbed("https://www.youtube.com/@channel"))
        assertNull(SaverAddress.youTubeEmbed("https://example.com/watch?v=abcdefghijk"))
        assertNull(SaverAddress.youTubeEmbed("https://youtu.be/%22onload"))
    }
}
