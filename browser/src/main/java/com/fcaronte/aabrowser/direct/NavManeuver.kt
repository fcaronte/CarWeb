// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import aap_protobuf.service.navigationstatus.message.NavigationManeuverOuterClass.NavigationManeuver.NavigationType as T

/**
 * Il tipo di manovra dal testo della notifica di Maps o Waze («Alla rotonda prendi la 2ª uscita», «Svolta a sinistra»…): la notifica
 * non lo dà in altro modo, e il display di navigazione dell'auto (tipo ENUM) vuole un tipo, non un'immagine. Parole per italiano,
 * inglese, francese, tedesco, spagnolo, portoghese e russo; cosa non si riconosce resta [T.UNKNOWN] (si manda comunque via e distanza).
 * Si ragiona per parole intere o inizi di parola; con due lati nel testo conta il primo. Il testo è solo l'istruzione, mai l'orario di
 * arrivo (che dice «Arrivo»).
 */
object NavManeuver {
    class Result(val type: T, val exitNumber: Int?)

    private val LEFT = setOf("sinistra", "left", "gauche", "links", "izquierda", "esquerda", "налево", "влево", "левее", "слева", "левой")
    private val RIGHT = setOf("destra", "right", "droite", "rechts", "derecha", "direita", "направо", "вправо", "правее", "справа", "правой")
    private val ARRIVE = listOf("arriv", "destinazione", "destination", "ziel", "llegada", "llegado", "chegada", "chegou", "прибы", "прибыт")
    private val ROUNDABOUT = listOf("rotonda", "rotatoria", "roundabout", "rond", "kreisverkehr", "kreisel", "glorieta", "rotat", "rotunda", "кругов", "кольц")
    private val EXIT = listOf("uscita", "exit", "sortie", "ausfahrt", "salida", "sa\u00edda", "saida", "съезд", "выезд")
    private val UTURN = listOf("inversione", "u-turn", "uturn", "demi-tour", "wenden", "cambio de sentido", "retorno", "разверн")
    private val KEEP = listOf("mantieni", "tieni", "keep", "restez", "serrez", "halten", "mant", "mantenha", "держит")
    private val FORK = listOf("bivio", "fork", "bifurc", "gabel", "\u0440\u0430\u0437\u0432\u0438\u043b")
    private val SLIGHT = listOf("leggerm", "slight", "l\u00e9g\u00e8rement", "legerement", "leicht", "ligeram", "levemente", "слегка", "плавно")
    private val SHARP = listOf("deciso", "decisam", "brusc", "sharp", "fort", "scharf", "cerrad", "acentuad", "резко")
    private val STRAIGHT = listOf("dritto", "diritto", "straight", "tout droit", "geradeaus", "recto", "em frente", "прямо")
    private val ORDINAL = mapOf(
        "primo" to 1, "prima" to 1, "first" to 1, "secondo" to 2, "seconda" to 2, "second" to 2, "terzo" to 3, "terza" to 3, "third" to 3,
        "quarto" to 4, "quarta" to 4, "fourth" to 4, "quinto" to 5, "quinta" to 5, "fifth" to 5, "sesto" to 6, "sixth" to 6,
    )

    private fun words(text: String) = Regex("[\\p{L}\\p{N}\\-]+").findAll(text.lowercase()).map { it.value }.toList()

    private fun List<String>.has(prefixes: List<String>) = any { w -> prefixes.any { w.startsWith(it) } }

    fun of(text: String): Result {
        val tokens = words(text)
        if (tokens.isEmpty()) return Result(T.UNKNOWN, null)
        val first = tokens.indexOfFirst { it in LEFT }.let { if (it < 0) Int.MAX_VALUE else it }
        val second = tokens.indexOfFirst { it in RIGHT }.let { if (it < 0) Int.MAX_VALUE else it }
        val left = first < second
        val sided = first != second || first != Int.MAX_VALUE
        if (tokens.has(ROUNDABOUT)) {
            val exit = exitNumber(tokens)
            return Result(T.ROUNDABOUT_ENTER_AND_EXIT_CW, exit)
        }
        if (tokens.has(ARRIVE)) {
            val type = if (!sided) T.DESTINATION else if (left) T.DESTINATION_LEFT else T.DESTINATION_RIGHT
            return Result(type, null)
        }
        if (tokens.has(UTURN)) return Result(if (right(left, sided)) T.U_TURN_RIGHT else T.U_TURN_LEFT, null)
        if (!sided) return Result(if (tokens.has(STRAIGHT)) T.STRAIGHT else T.UNKNOWN, null)
        val goesRight = !left
        if (tokens.has(FORK)) return Result(if (goesRight) T.FORK_RIGHT else T.FORK_LEFT, null)
        if (tokens.has(KEEP)) return Result(if (goesRight) T.KEEP_RIGHT else T.KEEP_LEFT, null)
        return Result(
            when {
                tokens.has(SLIGHT) -> if (goesRight) T.TURN_SLIGHT_RIGHT else T.TURN_SLIGHT_LEFT
                tokens.has(SHARP) -> if (goesRight) T.TURN_SHARP_RIGHT else T.TURN_SHARP_LEFT
                else -> if (goesRight) T.TURN_NORMAL_RIGHT else T.TURN_NORMAL_LEFT
            },
            null
        )
    }

    private fun right(left: Boolean, sided: Boolean) = sided && !left

    /** «2ª uscita», «2nd exit», «exit 2», «seconda uscita»: il numero accanto a una parola di uscita. */
    private fun exitNumber(tokens: List<String>): Int? {
        for ((i, w) in tokens.withIndex()) {
            if (EXIT.none { w.startsWith(it) }) continue
            for (j in listOf(i - 1, i + 1)) {
                val near = tokens.getOrNull(j) ?: continue
                ORDINAL[near]?.let { return it }
                val digits = near.filter { it.isDigit() }
                if (digits.isNotEmpty() && digits.length <= 2) return digits.toInt()
            }
        }
        return null
    }
}
