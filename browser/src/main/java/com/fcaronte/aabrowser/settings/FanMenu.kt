package com.fcaronte.aabrowser.settings

import kotlin.math.asin
import kotlin.math.min

/**
 * Il menu a ventaglio della Main secondo dove sta il tasto rotondo: negli angoli e a metà dell'alto e del basso un arco di 90
 * gradi su tre anelli (in diagonale o dritto verso l'interno); sui lati destro e sinistro lo stesso arco verso l'interno,
 * inclinato quel tanto che serve a non uscire dallo schermo; al centro un cerchio completo su due anelli. Misure in dp; x parte
 * dal bordo di inizio (con le lingue da destra a sinistra lo schermo è specchiato, e anche gli angoli).
 */
object FanMenu {

    data class Fan(val startAngle: Float, val sweepAngle: Float, val radii: List<Float>) {
        val isCircle get() = sweepAngle >= 360f

        /** Quanti tasti per anello, dal più interno, su [total]. */
        fun rings(total: Int): List<Int> = if (isCircle) listOf(6, total - 6) else listOf(3, 5, total - 8)

        /** L'angolo (gradi, in senso orario da «verso la fine») del tasto [index] di un anello di [count]. */
        fun angle(index: Int, count: Int): Float {
            // Nel cerchio primo e ultimo tasto non devono finire uno sull'altro
            val steps = if (isCircle) count else count - 1
            return startAngle + sweepAngle / steps.coerceAtLeast(1) * index
        }
    }

    private val ARC_RADII = listOf(85f, 145f, 205f)
    private val CIRCLE_RADII = listOf(80f, 140f)
    private const val ARC = 90f
    private const val HALF_BUTTON = 23f
    private const val SIN_45 = 0.7071f

    fun fan(x: Float, y: Float, width: Float, height: Float): Fan {
        val end = x > width / 2f
        val bottom = y > height / 2f
        val middleX = x in width * 0.3f..width * 0.7f
        val middleY = y in height * 0.3f..height * 0.7f
        val outer = ARC_RADII.last()
        val up = y - HALF_BUTTON
        val down = height - y - HALF_BUTTON

        if (middleX && middleY) {
            val room = min(min(x, width - x), min(y, height - y)) - HALF_BUTTON
            val scale = (room / CIRCLE_RADII.last()).coerceIn(0.85f, 1f)
            return Fan(-90f, 360f, CIRCLE_RADII.map { it * scale })
        }
        if (middleX) return Fan(if (bottom) 225f else 45f, ARC, ARC_RADII)

        // Sui lati: nella fascia centrale, o dove il ventaglio dell'angolo uscirebbe dallo schermo
        val side = y in height * 0.38f..height * 0.62f || (if (bottom) up else down) < outer
        if (!side) {
            val start = if (end) (if (bottom) 180f else 90f) else (if (bottom) 270f else 0f)
            return Fan(start, ARC, ARC_RADII)
        }
        // Uno schermo più basso dell'arco dritto: anelli un po' più stretti
        val scale = ((height / 2f - HALF_BUTTON) / (outer * SIN_45)).coerceIn(0.75f, 1f)
        val radius = outer * scale
        // Quanto l'arco può inclinarsi verso l'alto (tilt) senza uscire sopra o sotto; 0 = dritto verso l'interno
        fun degrees(room: Float) = Math.toDegrees(asin((room / radius).coerceIn(0f, 1f).toDouble())).toFloat()
        val lowest = 45f - degrees(down)
        val highest = degrees(up) - 45f
        val tilt = if (lowest <= highest) 0f.coerceIn(lowest, highest) else (lowest + highest) / 2f
        val direction = if (end) 180f + tilt else -tilt
        return Fan(direction - ARC / 2f, ARC, ARC_RADII.map { it * scale })
    }
}
