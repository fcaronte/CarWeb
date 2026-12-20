package com.fcaronte.aabrowser.smartphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioDumpTest {
    private fun player(uid: Int, state: String, usage: String = "MEDIA") =
        "  AudioPlaybackConfiguration piid:7 deviceIds:[2] type:android.media.AudioTrack u/pid:$uid/123 state:$state attr:AudioAttributes: usage=USAGE_$usage content=CONTENT_TYPE_MOVIE\n"

    private fun focus(uid: Int) =
        "  source:android.os.BinderProxy@1 -- pack: some.app -- client: x -- gain: GAIN -- flags:  -- loss: none -- notified: true -- uid: $uid -- attr: AudioAttributes: usage=USAGE_MEDIA\n"

    @Test fun playingWithoutFocus() = assertTrue(AudioDump.playsWithoutFocus(focus(10001) + player(10002, "started"), setOf(10002)))

    @Test fun playingWithFocus() = assertFalse(AudioDump.playsWithoutFocus(focus(10002) + player(10002, "started"), setOf(10002)))

    @Test fun sessionOfTheApp() {
        val dump = "  Sessions Stack - have a media button session:\n    Tag some.app/Tag (userId=0)\n      ownerPid=1, ownerUid=10002, userId=0\n      package=some.app\n      active=true\n" +
            "    Old other.app/Tag (userId=0)\n      package=other.app\n      active=false\n"
        assertEquals(setOf("some.app"), AudioDump.sessionPackages(dump, setOf("some.app", "other.app")))
        assertTrue(AudioDump.cardNeeded(player(10002, "started"), setOf(10002), emptySet()))
        assertFalse(AudioDump.cardNeeded(player(10002, "started"), setOf(10002), setOf(10002)))
        assertFalse(AudioDump.cardNeeded(player(10002, "paused"), setOf(10002), emptySet()))
    }

    @Test fun pausedOrNotAskedAbout() {
        assertFalse(AudioDump.playsWithoutFocus(player(10002, "paused"), setOf(10002)))
        assertFalse(AudioDump.playsWithoutFocus(player(10003, "started"), setOf(10002)))
        assertFalse(AudioDump.playsWithoutFocus(player(10002, "started", "ASSISTANCE_NAVIGATION_GUIDANCE"), setOf(10002)))
    }
}
