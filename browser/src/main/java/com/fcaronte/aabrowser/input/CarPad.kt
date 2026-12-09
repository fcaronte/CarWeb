package com.fcaronte.aabrowser.input

import kotlin.math.hypot

/**
 * Il touchpad dell'auto (modalità diretta): dà le posizioni delle dita sul pad, qui diventano spostamenti del puntatore, un
 * tocco (clic) o lo scorrimento con due dita. Le distanze sono frazioni della larghezza del pad, uguali nei due assi.
 *
 * [tapSelects] = l'autoradio manda già da sola il tasto di conferma quando si batte sul pad: il clic non va rifatto qui.
 */
class CarPad(padWidth: Int, private val tapSelects: Boolean) {

    enum class Action { DOWN, MOVE, UP, FINGERS }

    sealed interface Gesture {
        data class Move(val dx: Float, val dy: Float) : Gesture
        data class Scroll(val horizontal: Float, val vertical: Float) : Gesture
        data object Tap : Gesture
    }

    private val width = if (padWidth > 0) padWidth.toFloat() else 1000f
    private var lastX = 0f
    private var lastY = 0f
    private var fingers = 0
    private var mostFingers = 0
    private var travel = 0f
    private var since = 0L

    /** [points]: le dita sul pad (x, y) in quel momento. */
    fun handle(action: Action, points: List<Pair<Int, Int>>, timeMs: Long): Gesture? {
        if (points.isEmpty()) return null
        val x = points.map { it.first }.average().toFloat() / width
        val y = points.map { it.second }.average().toFloat() / width
        var gesture: Gesture? = null
        when (action) {
            Action.DOWN -> {
                mostFingers = points.size
                travel = 0f
                since = timeMs
            }

            // Un dito che si aggiunge o si toglie sposta la media: si riparte da lì, senza salti
            Action.FINGERS -> mostFingers = maxOf(mostFingers, points.size)

            Action.MOVE -> if (points.size == fingers) {
                val dx = x - lastX
                val dy = y - lastY
                travel += hypot(dx, dy)
                if (dx != 0f || dy != 0f) {
                    gesture = if (points.size == 1) {
                        Gesture.Move(dx, dy)
                    } else {
                        // Il contenuto segue le dita, come sul telefono (rotellina: positivo = verso l'alto e verso destra)
                        Gesture.Scroll(-dx * SCROLL_PER_WIDTH, dy * SCROLL_PER_WIDTH)
                    }
                }
            }

            Action.UP -> if (!tapSelects && mostFingers == 1 && travel < TAP_TRAVEL && timeMs - since < TAP_MS) {
                gesture = Gesture.Tap
            }
        }
        lastX = x
        lastY = y
        fingers = points.size
        return gesture
    }

    private companion object {
        const val TAP_TRAVEL = 0.05f
        const val TAP_MS = 350L
        const val SCROLL_PER_WIDTH = 10f
    }
}
