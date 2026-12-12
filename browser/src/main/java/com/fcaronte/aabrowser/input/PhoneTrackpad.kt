package com.fcaronte.aabrowser.input

import kotlin.math.hypot

/**
 * Lo schermo del telefono usato come trackpad per lo schermo dell'auto (`BtInputActivity`), pensato per essere usato senza
 * guardarlo: un dito muove il puntatore, un tocco è un clic, un tocco e subito un trascinamento trascina, due dita scorrono,
 * un tocco con due dita torna indietro, con tre va alla home. Un dito tenuto fermo e poi alzato fa rivedere la scritta.
 *
 * Le posizioni arrivano in pixel del telefono, [density] le porta in dp: gli spostamenti escono in dp.
 */
class PhoneTrackpad(private val density: Float) {

    /** FINGER_DOWN e FINGER_UP: un dito in più o in meno mentre almeno un altro è appoggiato. */
    enum class Action { DOWN, FINGER_DOWN, MOVE, FINGER_UP, UP, CANCEL }

    sealed interface Gesture {
        data class Move(val dx: Float, val dy: Float) : Gesture
        /** In scatti di rotellina: positivi a destra e verso l'alto. */
        data class Scroll(val horizontal: Float, val vertical: Float) : Gesture
        data object Click : Gesture
        data object DragStart : Gesture
        data object DragEnd : Gesture
        data object Back : Gesture
        data object Home : Gesture
        data object Hold : Gesture
    }

    private var lastX = 0f
    private var lastY = 0f
    private var fingers = 0
    private var mostFingers = 0
    private var travel = 0f
    private var since = 0L
    private var lastClickAt: Long? = null
    private var dragArmed = false
    private var dragging = false

    /** [points]: le dita sullo schermo dopo l'azione (per [Action.UP] quella che si alza). */
    fun handle(action: Action, points: List<Pair<Float, Float>>, timeMs: Long): List<Gesture> {
        if (action == Action.CANCEL) return endDrag()
        if (points.isEmpty()) return emptyList()
        val x = points.map { it.first }.average().toFloat() / density
        val y = points.map { it.second }.average().toFloat() / density
        val gestures = ArrayList<Gesture>()
        when (action) {
            Action.DOWN -> {
                gestures += endDrag()
                mostFingers = points.size
                travel = 0f
                since = timeMs
                dragArmed = lastClickAt?.let { timeMs - it <= DRAG_WINDOW_MS } == true
            }

            Action.FINGER_DOWN -> mostFingers = maxOf(mostFingers, points.size)

            // Un dito che si aggiunge o si toglie sposta la media: si riparte da lì, senza salti
            Action.MOVE -> if (points.size == fingers) {
                val dx = x - lastX
                val dy = y - lastY
                travel += hypot(dx, dy)
                // Sotto la soglia è il tremolio di un tocco. Il puntatore da solo parte quasi subito (con la soglia del tocco restava
                // fermo e poi scattava); scorrimento e trascinamento aspettano quella intera, per non nascere da un tocco
                val start = if (mostFingers == 1 && !dragArmed) MOVE_START_DP else SLOP_DP
                if (travel > start && (dx != 0f || dy != 0f)) {
                    if (mostFingers == 1) {
                        if (dragArmed && !dragging) {
                            dragging = true
                            gestures += Gesture.DragStart
                        }
                        // Piano il puntatore è preciso, veloce attraversa lo schermo
                        val gain = (MIN_GAIN + hypot(dx, dy) / GAIN_PER_DP).coerceAtMost(MAX_GAIN)
                        gestures += Gesture.Move(dx * gain, dy * gain)
                    } else if (points.size >= 2) {
                        // Il contenuto segue le dita, come sul telefono
                        gestures += Gesture.Scroll(-dx / SCROLL_STEP_DP, dy / SCROLL_STEP_DP)
                    }
                }
            }

            Action.FINGER_UP -> Unit

            Action.UP -> {
                val still = travel <= SLOP_DP
                val held = timeMs - since
                if (dragging) {
                    gestures += endDrag()
                } else if (still && held < TAP_MS) {
                    gestures += when (mostFingers) {
                        1 -> Gesture.Click
                        2 -> Gesture.Back
                        else -> Gesture.Home
                    }
                } else if (still && held >= HOLD_MS && mostFingers == 1) {
                    gestures += Gesture.Hold
                }
                lastClickAt = if (Gesture.Click in gestures) timeMs else null
            }

            Action.CANCEL -> Unit
        }
        lastX = x
        lastY = y
        fingers = points.size
        return gestures
    }

    private fun endDrag(): List<Gesture> {
        if (!dragging) return emptyList()
        dragging = false
        return listOf(Gesture.DragEnd)
    }

    private companion object {
        const val SLOP_DP = 10f
        const val MOVE_START_DP = 3f
        const val TAP_MS = 300L
        const val HOLD_MS = 700L
        const val DRAG_WINDOW_MS = 300L
        const val SCROLL_STEP_DP = 32f
        const val MIN_GAIN = 0.6f
        const val MAX_GAIN = 1.8f
        const val GAIN_PER_DP = 10f
    }
}
