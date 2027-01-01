package com.fcaronte.aabrowser.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class FanMenuTest {

    private val total = 15

    private fun check(x: Float, y: Float, start: Float, sweep: Float = 90f) {
        val fan = FanMenu.fan(x, y, 900f, 480f)
        assertEquals(start, fan.startAngle, 0.5f)
        assertEquals(sweep, fan.sweepAngle, 0.01f)
    }

    private fun points(x: Float, y: Float, w: Float, h: Float): List<Pair<Float, Float>> {
        val fan = FanMenu.fan(x, y, w, h)
        return fan.rings(total).flatMapIndexed { ring, count ->
            (0 until count).map { i ->
                val a = Math.toRadians(fan.angle(i, count).toDouble())
                x + (cos(a) * fan.radii[ring]).toFloat() to y + (sin(a) * fan.radii[ring]).toFloat()
            }
        }
    }

    private fun assertFits(x: Float, y: Float, w: Float, h: Float) {
        val points = points(x, y, w, h)
        assertEquals(total, points.size)
        points.forEachIndexed { i, a ->
            assertTrue("$w x $h at $x,$y: ${a.first},${a.second}", a.first in 21f..w - 21f && a.second in 21f..h - 21f)
            points.drop(i + 1).forEach { b ->
                assertTrue("$w x $h at $x,$y overlap", hypot(a.first - b.first, a.second - b.second) >= 40f)
            }
        }
    }

    @Test
    fun cornersTopBottomSidesAndCentre() {
        check(45f, 45f, 0f)
        check(855f, 45f, 90f)
        check(855f, 435f, 180f)
        check(45f, 435f, 270f)
        check(450f, 45f, 45f)
        check(450f, 435f, 225f)
        check(855f, 240f, 135f)
        check(45f, 240f, -45f)
        check(450f, 240f, -90f, 360f)
    }

    @Test
    fun anywhereOnTheSidesStaysOnScreen() {
        for (h in listOf(340f, 400f, 480f, 800f)) {
            var y = 45f
            while (y <= h - 45f) {
                assertFits(45f, y, 900f, h)
                assertFits(855f, y, 900f, h)
                y += 5f
            }
        }
    }

    @Test
    fun theCircleStaysOnScreen() {
        for (h in listOf(340f, 400f, 480f)) assertFits(450f, h / 2f, 900f, h)
        assertFits(195f, 400f, 390f, 800f)
    }

    @Test
    fun wideFanFitsTheNarrowVisibleAreaBesideTheAndroidAutoPlayer() {
        val width = 783f
        val height = 435f
        val x = 738f
        val y = 358f

        assertEquals(180f, FanMenu.fan(x, y, width, height).startAngle, 0.5f)
        assertFits(x, y, width, height)
    }
}
