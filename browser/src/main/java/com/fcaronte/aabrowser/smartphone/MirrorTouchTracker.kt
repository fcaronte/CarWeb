// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.smartphone

/**
 * Decide, da fino a 2 dita vere (il pizzico), quando è un tap e quando uno o due dita stanno scorrendo — e in quel
 * caso produce i segmenti da mandare IN DIRETTA (`ScreenMirrorAccessibilityService.moveFingers`, che continua lo
 * stesso stroke con `GestureDescription.StrokeDescription.continueStroke`) invece di aspettare il rilascio del dito
 * e rifare una riga dritta con una durata indovinata: un trascinamento lento (il tocco-e-trascina di Maps per lo
 * zoom) non funzionava per questo (segnalato dall'utente, 29/11/2026). Pura, senza l'Accessibilità: i punti sono già
 * nello spazio del telefono (convertiti dal chiamante). Test: `MirrorTouchTrackerTest`.
 */
class MirrorTouchTracker(private val touchSlop: Float) {

    private class Finger(val slot: Int, val pointerId: Int, val downX: Float, val downY: Float) {
        var lastX = downX
        var lastY = downY
        var streaming = false
    }

    private val fingers = mutableListOf<Finger>()

    data class Segment(val slot: Int, val fromX: Float, val fromY: Float, val toX: Float, val toY: Float, val willContinue: Boolean)

    sealed class UpResult {
        data class Tap(val x: Float, val y: Float) : UpResult()
        data class EndDrag(val segment: Segment) : UpResult()
    }

    /** Un dito nuovo tocca lo schermo: il mirroring segue solo 1 o 2 dita, gli altri sono ignorati. */
    fun down(pointerId: Int, x: Float, y: Float) {
        if (fingers.size >= 2 || fingers.any { it.pointerId == pointerId }) return
        val slot = if (fingers.any { it.slot == 0 }) 1 else 0
        fingers.add(Finger(slot, pointerId, x, y))
    }

    /** La posizione attuale di ogni dito ancora giù ([points]: id del puntatore -> x,y). I segmenti da mandare, se ce n'è. */
    fun move(points: Map<Int, Pair<Float, Float>>): List<Segment> {
        val segments = mutableListOf<Segment>()
        for (finger in fingers) {
            val point = points[finger.pointerId] ?: continue
            val (x, y) = point
            if (!finger.streaming) {
                if (kotlin.math.hypot(x - finger.downX, y - finger.downY) <= touchSlop) continue
                finger.streaming = true
                segments += Segment(finger.slot, finger.downX, finger.downY, x, y, willContinue = true)
            } else if (x != finger.lastX || y != finger.lastY) {
                segments += Segment(finger.slot, finger.lastX, finger.lastY, x, y, willContinue = true)
            }
            finger.lastX = x
            finger.lastY = y
        }
        return segments
    }

    /** Il dito [pointerId] si alza: un tap (se non ha mai scorso) o la fine del suo scorrimento. Null = dito non tracciato. */
    fun up(pointerId: Int): UpResult? {
        val index = fingers.indexOfFirst { it.pointerId == pointerId }
        if (index == -1) return null
        val finger = fingers.removeAt(index)
        return if (finger.streaming) {
            UpResult.EndDrag(Segment(finger.slot, finger.lastX, finger.lastY, finger.lastX, finger.lastY, willContinue = false))
        } else {
            UpResult.Tap(finger.downX, finger.downY)
        }
    }

    /** Il gesto si abbandona a metà (es. la scheda si chiude con un dito ancora giù): niente da riprendere dopo. */
    fun cancelAll() {
        fingers.clear()
    }
}
