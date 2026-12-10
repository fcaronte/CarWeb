package com.fcaronte.aabrowser.input

import kotlin.math.abs

/**
 * Il tasto scelto con le frecce su una tastiera disegnata dall'app. Le righe sono date con il centro di ogni tasto, da 0
 * (sinistra) a 1 (destra): in su e in giù si va al tasto più vicino della riga accanto. Ai bordi si ricomincia dall'altro lato.
 */
object KeyboardCursor {
    data class Position(val row: Int, val column: Int)

    enum class Direction { UP, DOWN, LEFT, RIGHT }

    fun move(rows: List<List<Float>>, from: Position, direction: Direction): Position {
        // Cambiando pagina della tastiera le righe cambiano: si riparte dal tasto che esiste più vicino
        val row = from.row.coerceIn(0, rows.lastIndex)
        val column = from.column.coerceIn(0, rows[row].lastIndex)
        return when (direction) {
            Direction.LEFT -> Position(row, (column + rows[row].size - 1) % rows[row].size)
            Direction.RIGHT -> Position(row, (column + 1) % rows[row].size)
            Direction.UP, Direction.DOWN -> {
                val next = (row + if (direction == Direction.UP) rows.size - 1 else 1) % rows.size
                val centre = rows[row][column]
                Position(next, rows[next].indices.minBy { abs(rows[next][it] - centre) })
            }
        }
    }

    /** I centri dei tasti di una riga larghi [weights], centrata in una larghezza di [total]. */
    fun centres(weights: List<Float>, total: Float): List<Float> {
        var left = (total - weights.sum()) / 2
        return weights.map { weight -> ((left + weight / 2) / total).also { left += weight } }
    }
}
