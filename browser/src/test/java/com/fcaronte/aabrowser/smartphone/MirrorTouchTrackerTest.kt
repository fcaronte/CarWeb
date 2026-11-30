package com.fcaronte.aabrowser.smartphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tap, trascinamento in diretta e pizzico a due dita: mai un gesto rifatto a riga dritta dopo il rilascio. */
class MirrorTouchTrackerTest {

    @Test
    fun aStillFingerIsATap() {
        val tracker = MirrorTouchTracker(touchSlop = 10f)
        tracker.down(0, 100f, 200f)
        assertTrue(tracker.move(mapOf(0 to (100f to 200f))).isEmpty())
        val result = tracker.up(0)
        assertEquals(MirrorTouchTracker.UpResult.Tap(100f, 200f), result)
    }

    @Test
    fun aDragStreamsSegmentsLiveAndEndsOnUp() {
        val tracker = MirrorTouchTracker(touchSlop = 10f)
        tracker.down(0, 100f, 100f)
        // Sotto la soglia: niente ancora
        assertTrue(tracker.move(mapOf(0 to (105f to 100f))).isEmpty())
        // Sopra la soglia: comincia a scorrere, dal punto di partenza
        val first = tracker.move(mapOf(0 to (130f to 100f)))
        assertEquals(1, first.size)
        assertEquals(MirrorTouchTracker.Segment(0, 100f, 100f, 130f, 100f, willContinue = true), first[0])
        // Un altro movimento: continua dall'ultimo punto, non da quello di partenza
        val second = tracker.move(mapOf(0 to (160f to 100f)))
        assertEquals(MirrorTouchTracker.Segment(0, 130f, 100f, 160f, 100f, willContinue = true), second[0])
        // Rilascio: finisce lo stroke nell'ultimo punto, willContinue falso
        val result = tracker.up(0)
        assertEquals(
            MirrorTouchTracker.UpResult.EndDrag(MirrorTouchTracker.Segment(0, 160f, 100f, 160f, 100f, willContinue = false)),
            result,
        )
    }

    @Test
    fun aPinchTracksBothFingersOnTheirOwnSlot() {
        val tracker = MirrorTouchTracker(touchSlop = 10f)
        tracker.down(0, 100f, 500f)
        tracker.down(1, 100f, 700f)
        // Le due dita si allontanano: entrambe superano la soglia nello stesso giro
        val segments = tracker.move(mapOf(0 to (100f to 400f), 1 to (100f to 800f)))
        assertEquals(2, segments.size)
        assertEquals(0, segments.first { it.fromY == 500f }.slot)
        assertEquals(1, segments.first { it.fromY == 700f }.slot)
        // Un dito si alza: fine del suo scorrimento, l'altro resta tracciato
        val up0 = tracker.up(0)
        assertTrue(up0 is MirrorTouchTracker.UpResult.EndDrag)
        val up1 = tracker.up(1)
        assertTrue(up1 is MirrorTouchTracker.UpResult.EndDrag)
    }

    @Test
    fun aThirdFingerIsIgnored() {
        val tracker = MirrorTouchTracker(touchSlop = 10f)
        tracker.down(0, 0f, 0f)
        tracker.down(1, 10f, 10f)
        tracker.down(2, 20f, 20f)
        assertNull(tracker.up(2))
    }

    @Test
    fun cancelAllForgetsEveryFinger() {
        val tracker = MirrorTouchTracker(touchSlop = 10f)
        tracker.down(0, 0f, 0f)
        tracker.cancelAll()
        assertNull(tracker.up(0))
    }
}
