package com.fcaronte.aabrowser.smartphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WideTouchModelTest {
    private fun ev(action: Int, t: Long, vararg pts: Pair<Float, Float>) = ProbeEvent(
        action, 0, FloatArray(pts.size) { pts[it].first }, FloatArray(pts.size) { pts[it].second },
        FloatArray(pts.size) { 0.5f }, 0x1002, 5, t
    )

    private fun run(vararg events: ProbeEvent): TouchGesture? {
        val recognizer = TouchGestureRecognizer()
        var gesture: TouchGesture? = null
        for (e in events) recognizer.feed(e)?.let { gesture = it }
        return gesture
    }

    // ----- gesti

    @Test
    fun tapIsShortAndStill() {
        val g = run(ev(0, 0, 100f to 100f), ev(2, 30, 104f to 102f), ev(1, 90, 104f to 102f))!!
        assertEquals(GestureKind.TAP, g.kind)
        assertEquals(1, g.fingers)
        assertEquals(90, g.durationMs)
    }

    @Test
    fun longPressIsStillForMoreThanHalfASecond() {
        val g = run(ev(0, 0, 100f to 100f), ev(2, 300, 101f to 100f), ev(1, 700, 101f to 100f))!!
        assertEquals(GestureKind.LONG_PRESS, g.kind)
        assertEquals(700, g.durationMs)
    }

    @Test
    fun slowMovementIsADragWithDirectionAndDistance() {
        val g = run(
            ev(0, 0, 100f to 100f), ev(2, 200, 160f to 100f), ev(2, 400, 220f to 100f), ev(2, 600, 280f to 100f),
            ev(1, 700, 300f to 100f)
        )!!
        assertEquals(GestureKind.DRAG, g.kind)
        assertEquals(Direction.RIGHT, g.direction)
        assertEquals(200f, g.distance, 0.01f)
    }

    @Test
    fun fastMovementIsASwipeWithVelocity() {
        val g = run(ev(0, 0, 500f to 300f), ev(2, 40, 400f to 300f), ev(2, 80, 250f to 300f), ev(1, 100, 200f to 300f))!!
        assertEquals(GestureKind.SWIPE, g.kind)
        assertEquals(Direction.LEFT, g.direction)
        // ultimi 100 ms: da 500 a 200 = 300 px in 100 ms
        assertEquals(3000f, g.velocity, 1f)
    }

    @Test
    fun verticalDragDirection() {
        val g = run(ev(0, 0, 100f to 400f), ev(2, 300, 100f to 300f), ev(2, 600, 100f to 200f), ev(1, 900, 100f to 100f))!!
        assertEquals(Direction.UP, g.direction)
    }

    @Test
    fun twoFingersMovingApartArePinchWithScale() {
        val g = run(
            ev(0, 0, 400f to 300f), ev(5, 20, 400f to 300f, 500f to 300f),
            ev(2, 100, 380f to 300f, 520f to 300f), ev(2, 200, 350f to 300f, 550f to 300f), ev(1, 260, 350f to 300f)
        )!!
        assertEquals(GestureKind.PINCH, g.kind)
        assertEquals(2, g.fingers)
        assertEquals(2f, g.scale, 0.01f)
    }

    @Test
    fun twoFingersTogetherAreAMultiTapAndThreeCountThree() {
        val two = run(ev(0, 0, 100f to 100f), ev(5, 10, 100f to 100f, 200f to 100f), ev(2, 50, 102f to 100f, 201f to 100f), ev(1, 80, 102f to 100f))!!
        assertEquals(GestureKind.MULTI_TAP, two.kind)
        val three = run(
            ev(0, 0, 100f to 100f), ev(5, 10, 100f to 100f, 200f to 100f), ev(5, 20, 100f to 100f, 200f to 100f, 300f to 100f),
            ev(1, 90, 100f to 100f)
        )!!
        assertEquals(3, three.fingers)
    }

    @Test
    fun cancelledOrUnstartedSequencesGiveNothing() {
        val r = TouchGestureRecognizer()
        assertNull(r.feed(ev(2, 0, 10f to 10f)))
        assertNull(r.feed(ev(0, 10, 10f to 10f)))
        assertNull(r.feed(ev(3, 20, 10f to 10f)))
        // dopo l'annullamento una sequenza nuova funziona
        assertNull(r.feed(ev(0, 100, 10f to 10f)))
        assertEquals(GestureKind.TAP, r.feed(ev(1, 150, 10f to 10f))!!.kind)
    }

    // ----- coordinate

    @Test
    fun sizesGiveAScalePerAxis() {
        val c = TouchCoordinates.fromSizes(2000, 1000, 1000, 500)
        assertEquals(500f, c.toSurfaceX(1000f), 0.001f)
        assertEquals(250f, c.toSurfaceY(500f), 0.001f)
        assertEquals(0f, c.toSurfaceX(0f), 0.001f)
    }

    @Test
    fun missingSizesKeepTheCoordinates() {
        assertEquals(TouchCoordinates.IDENTITY, TouchCoordinates.fromSizes(0, 1000, 1000, 500))
        assertEquals(123f, TouchCoordinates.IDENTITY.toSurfaceX(123f), 0f)
    }

    @Test
    fun fitRecoversScaleAndOffset() {
        // superficie = 0.5 * display + 40
        val pairs = listOf(0f, 400f, 1000f, 1800f).map { it to (0.5f * it + 40f) }
        val (scale, offset) = TouchCoordinates.fitAxis(pairs)!!
        assertEquals(0.5f, scale, 0.0001f)
        assertEquals(40f, offset, 0.001f)
    }

    @Test
    fun fitNeedsTwoDifferentPoints() {
        assertNull(TouchCoordinates.fitAxis(listOf(10f to 5f)))
        assertNull(TouchCoordinates.fitAxis(listOf(10f to 5f, 10f to 7f)))
    }

    // ----- display

    private val sample = """
        Logical Displays: size=3
          Display 0:
            mBaseDisplayInfo=DisplayInfo{"Built-in Screen, displayId 0", displayGroupId 0, layerStack 0, flags FLAG_SECURE, FLAG_SUPPORTS_PROTECTED_BUFFERS, FLAG_TRUSTED, type INTERNAL, uniqueId "local:4619827259835644672", app 1080 x 2400, real 1080 x 2400, largest app 1080 x 2400, rotation 0, ownerUid 1000, ownerPackageName null, removeMode 0}
          Display 7:
            mBaseDisplayInfo=DisplayInfo{"Android Auto, displayId 7", displayGroupId 0, layerStack 7, flags FLAG_PRIVATE, FLAG_PRESENTATION, type VIRTUAL, uniqueId "virtual:com.google.android.projection.gearhead:AA", app 1920 x 1080, real 1920 x 1080, rotation 0, ownerUid 10150, ownerPackageName com.google.android.projection.gearhead, removeMode 1}
            mOverrideDisplayInfo=DisplayInfo{"Android Auto, displayId 7", real 100 x 100, ownerPackageName com.example.other}
          Display 9:
            mBaseDisplayInfo=DisplayInfo{"CarWebApps, displayId 9", flags FLAG_PUBLIC, type VIRTUAL, real 800 x 450, ownerUid 10200, ownerPackageName com.fcaronte.aabrowser, removeMode 1}
    """.trimIndent()

    @Test
    fun dumpsysIsParsedOncePerDisplay() {
        val list = DumpsysDisplays.parse(sample)
        assertEquals(listOf(0, 7, 9), list.map { it.id })
        val aa = list[1]
        assertEquals("Android Auto", aa.name)
        assertEquals(1920, aa.width)
        assertEquals(1080, aa.height)
        assertEquals("VIRTUAL", aa.type)
        assertEquals("com.google.android.projection.gearhead", aa.owner)
        assertEquals("FLAG_PRIVATE, FLAG_PRESENTATION", aa.flags)
        assertEquals("none", list[0].ownerForLog())
    }

    @Test
    fun dumpsysIsParsedAlsoWithTheNameInItsOwnQuotes() {
        val line = """mBaseDisplayInfo=DisplayInfo{"Car screen", displayId 12, displayGroupId 0, type VIRTUAL, real 575 x 1207, owner com.google.android.projection.gearhead (uid 10150)}"""
        val display = DumpsysDisplays.parse(line).single()
        assertEquals(12, display.id)
        assertEquals("Car screen", display.name)
        assertEquals("com.google.android.projection.gearhead", display.owner)
        assertEquals(575, display.width)
    }

    @Test
    fun rawLinesHideTheOtherApps() {
        val raw = DumpsysDisplays.rawLines("x displayId 3 ownerPackageName com.example.bank\ny displayId 4 com.google.android.projection.gearhead")
        assertEquals(listOf("x displayId 3 ownerPackageName other-app", "y displayId 4 com.google.android.projection.gearhead"), raw)
    }

    @Test
    fun pickerChoosesAndroidAutoNotOurDisplays() {
        val choice = AaDisplayPicker.pick(DumpsysDisplays.parse(sample))!!
        assertEquals(7, choice.display.id)
        assertFalse(choice.weak)
    }

    @Test
    fun pickerFallsBackToTheBiggestVirtualDisplayAsWeak() {
        val list = listOf(
            DisplayDesc(0, "Built-in Screen", null, 1080, 2400, "", "INTERNAL", "t"),
            DisplayDesc(4, "Mirror", "com.some.recorder", 1280, 720, "", "VIRTUAL", "t"),
            DisplayDesc(5, "Cast", "com.other.cast", 1920, 1080, "", "VIRTUAL", "t"),
            DisplayDesc(6, "CarWebApps", "com.fcaronte.aabrowser", 3000, 2000, "", "VIRTUAL", "t")
        )
        val choice = AaDisplayPicker.pick(list)!!
        assertEquals(5, choice.display.id)
        assertTrue(choice.weak)
        assertNotNull(choice)
        assertNull(AaDisplayPicker.pick(list.take(1)))
    }

    @Test
    fun otherAppsPackagesStayOutOfTheLog() {
        val d = DisplayDesc(4, "Mirror", "com.some.recorder", 1280, 720, "", "VIRTUAL", "t")
        assertEquals("other-app", d.ownerForLog())
        assertFalse(d.describeForLog().contains("recorder"))
    }
}
