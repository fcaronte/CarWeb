// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import android.util.Log
import aap_protobuf.service.navigationstatus.message.NavigationManeuverOuterClass.NavigationManeuver.NavigationType
import com.fcaronte.aabrowser.phone.NavCard

/**
 * Waze non scrive la direzione della svolta: solo la freccia nell'icona della notifica. Prima di fidarsi di una lettura della
 * forma si raccolgono campioni (solo una firma in piccolo del disegno e una prima stima, mai testi né vie; utente, 23/12/2026).
 * Parte per ogni notifica di navigazione (anche con Android Auto classico), non solo in modalità diretta.
 */
object NavArrowSampler {
    private val sampled = HashSet<String>()


    private const val N = 12

    /** Disegno in piccolo (N x N) dell'icona: true dove c'è qualcosa di diverso dallo sfondo. */
    private fun bits(arrow: android.graphics.Bitmap): BooleanArray {
        val small = android.graphics.Bitmap.createScaledBitmap(arrow, N, N, true)
        val bg = small.getPixel(0, 0)
        fun content(c: Int): Boolean {
            val a = android.graphics.Color.alpha(c)
            if (android.graphics.Color.alpha(bg) < 64) return a > 96
            val d = Math.abs(android.graphics.Color.red(c) - android.graphics.Color.red(bg)) +
                Math.abs(android.graphics.Color.green(c) - android.graphics.Color.green(bg)) +
                Math.abs(android.graphics.Color.blue(c) - android.graphics.Color.blue(bg))
            return d > 120
        }
        return BooleanArray(N * N) { content(small.getPixel(it % N, it / N)) }
    }

    /**
     * Tipo di svolta dalla forma: anello = rotonda, due gambi in basso = inversione, gambo con la punta a destra o a sinistra =
     * svolta. Altrimenti null (si resta con i soli metri): meglio niente di una svolta sbagliata.
     */
    fun classify(b: BooleanArray): NavigationType? {
        val count = b.count { it }
        if (count < 8) return null
        var minX = N; var maxX = -1; var minY = N; var maxY = -1
        var topX = 0.0; var topN = 0; var botX = 0.0; var botN = 0
        for (y in 0 until N) for (x in 0 until N) if (b[y * N + x]) {
            minX = minOf(minX, x); maxX = maxOf(maxX, x); minY = minOf(minY, y); maxY = maxOf(maxY, y)
            if (y < N / 3) { topX += x; topN++ } else if (y >= N * 2 / 3) { botX += x; botN++ }
        }
        // Arrivo (bandiera a scacchi di Waze, registro del 26/12/2026): in miniatura è una macchia piena di 65 punti (firma
        // 0001f83fc3fc3fc3fc3fc3fc1f8070060000), con il centro tutto acceso. Una rotonda è un anello: al massimo 36 punti e il centro
        // vuoto. Prima passava per rotonda e la cifra letta nel pieno dava «Uscita 8» sul quadro.
        if (count >= 48) {
            var centre = 0
            for (y in 4..7) for (x in 4..7) if (b[y * N + x]) centre++
            if (centre == 16) return NavigationType.DESTINATION
        }
        if (count >= 24 && maxX - minX >= 6 && maxY - minY >= 6) {
            // Anello piccolo con la freccia di uscita a un lato («mezza rotonda» di Waze, senza cifra, registro del 24/12/2026):
            // la massa dei pezzi è spostata da una parte (12 contro 6), mentre l'anello normale, anche con la cifra, è in equilibrio (10 e 10)
            var left = 0; var right = 0
            for (y in 0 until N) {
                for (x in 0 until N / 2 - 1) if (b[y * N + x]) left++
                for (x in N / 2 + 1 until N) if (b[y * N + x]) right++
            }
            if (right - left >= SIDE_ARROW_MASS) return NavigationType.TURN_NORMAL_RIGHT
            if (left - right >= SIDE_ARROW_MASS) return NavigationType.TURN_NORMAL_LEFT
            return NavigationType.ROUNDABOUT_ENTER_AND_EXIT_CW
        }
        var twoStems = 0
        for (y in N / 2 until N) {
            val runs = ArrayList<IntArray>()
            var x = 0
            while (x < N) {
                if (b[y * N + x]) { val st = x; while (x < N && b[y * N + x]) x++; runs.add(intArrayOf(st, x - 1)) } else x++
            }
            if (runs.size >= 2 && runs[1][0] - runs[0][1] >= 3) twoStems++
        }
        if (twoStems >= 3) return NavigationType.U_TURN_LEFT
        // «Mezza rotonda» che va dritta (Waze, registro del 25/12/2026): anello piccolo in basso con la freccia in su, tutto in
        // asse (firma 0000600f00600f01981980f0060060000000: due pezzi dell'anello a 2 righe, niente cifra); prima non era
        // riconosciuta e la Ford mostrava il simbolo del «torna indietro»
        if (twoStems in 1..2 && count in 20..40 && topN > 0 && botN > 0 &&
            kotlin.math.abs(topX / topN - botX / botN) <= 1.5) return NavigationType.STRAIGHT
        if (topN == 0 || botN == 0) return null
        val diff = topX / topN - botX / botN
        return if (diff > 1.5) NavigationType.TURN_NORMAL_RIGHT else if (diff < -1.5) NavigationType.TURN_NORMAL_LEFT else null
    }

    private const val SIDE_ARROW_MASS = 4

    private const val DW = 10
    private const val DH = 14

    /** Ritaglio del centro dell'icona (dove Waze scrive la cifra dell'uscita), chiaro su scuro, portato a DW x DH sul suo riquadro. */
    private fun digitGrid(arrow: android.graphics.Bitmap): BooleanArray? {
        val w = arrow.width; val h = arrow.height
        val cw = (w * 0.36f).toInt().coerceAtLeast(4); val ch = (h * 0.46f).toInt().coerceAtLeast(6)
        val crop = android.graphics.Bitmap.createBitmap(arrow, (w - cw) / 2, (h - ch) / 2, cw, ch)
        val px = IntArray(cw * ch)
        crop.getPixels(px, 0, cw, 0, 0, cw, ch)
        fun lum(c: Int) = if (android.graphics.Color.alpha(c) < 96) 0
            else (android.graphics.Color.red(c) * 3 + android.graphics.Color.green(c) * 6 + android.graphics.Color.blue(c)) / 10
        var on = BooleanArray(px.size) { lum(px[it]) > 140 }
        if (on.count { it } > on.size / 2) on = BooleanArray(px.size) { !on[it] }
        dropEdgeParts(on, cw, ch)
        return fit(on, cw, ch)
    }

    /** Toglie i pezzi accesi che toccano il bordo del ritaglio (resti dell'anello): la cifra sta al centro e non lo tocca. */
    private fun dropEdgeParts(on: BooleanArray, w: Int, h: Int) {
        val seen = BooleanArray(on.size)
        for (start in on.indices) {
            if (!on[start] || seen[start]) continue
            val part = ArrayList<Int>(); val stack = ArrayDeque<Int>()
            stack.add(start); seen[start] = true
            var touches = false
            while (stack.isNotEmpty()) {
                val i = stack.removeLast(); part.add(i)
                val x = i % w; val y = i / w
                if (x == 0 || y == 0 || x == w - 1 || y == h - 1) touches = true
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx; val ny = y + dy
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                    val j = ny * w + nx
                    if (on[j] && !seen[j]) { seen[j] = true; stack.add(j) }
                }
            }
            if (touches) part.forEach { on[it] = false }
        }
    }

    /** Porta i punti accesi al loro riquadro e li riporta a DW x DH. */
    private fun fit(on: BooleanArray, w: Int, h: Int): BooleanArray? {
        var x0 = w; var x1 = -1; var y0 = h; var y1 = -1
        for (y in 0 until h) for (x in 0 until w) if (on[y * w + x]) { x0 = minOf(x0, x); x1 = maxOf(x1, x); y0 = minOf(y0, y); y1 = maxOf(y1, y) }
        if (x1 < 0 || (x1 - x0 + 1) * (y1 - y0 + 1) < 6) return null
        val bw = x1 - x0 + 1; val bh = y1 - y0 + 1
        return BooleanArray(DW * DH) { i ->
            val gx = i % DW; val gy = i / DW
            var hit = 0; var tot = 0
            for (y in (y0 + gy * bh / DH) until maxOf(y0 + gy * bh / DH + 1, y0 + (gy + 1) * bh / DH))
                for (x in (x0 + gx * bw / DW) until maxOf(x0 + gx * bw / DW + 1, x0 + (gx + 1) * bw / DW)) {
                    tot++; if (on[minOf(y, h - 1) * w + minOf(x, w - 1)]) hit++
                }
            hit * 2 >= tot
        }
    }

    private val templates: Map<Int, List<BooleanArray>> by lazy {
        (1..9).associateWith { d ->
            listOf("sans-serif-medium", "sans-serif", "sans-serif-black").mapNotNull { face ->
                runCatching {
                    val w = 60; val h = 80
                    val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = android.graphics.Color.WHITE; textSize = 70f; textAlign = android.graphics.Paint.Align.CENTER
                        typeface = android.graphics.Typeface.create(face, android.graphics.Typeface.NORMAL)
                    }
                    android.graphics.Canvas(bmp).drawText(d.toString(), w / 2f, h * 0.82f, paint)
                    val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h)
                    fit(BooleanArray(w * h) { android.graphics.Color.alpha(px[it]) > 128 }, w, h)
                }.getOrNull()
            }
        }
    }

    /** Numero dell'uscita di una rotonda di Waze, se una sola cifra somiglia chiaramente; altrimenti null. Registra il ritaglio. */
    fun exitDigit(now: NavCard.Info): Int? {
        val arrow = now.arrow ?: return null
        return runCatching {
            val g = digitGrid(arrow) ?: return null
            val dist = templates.mapValues { (_, list) -> list.minOfOrNull { t -> g.indices.count { g[it] != t[it] } } ?: 999 }.entries.sortedBy { it.value }
            val best = dist.firstOrNull() ?: return null
            val second = dist.getOrNull(1)?.value ?: 999
            val sig = (g.toList() + listOf(false, false, false, false)).chunked(4).joinToString("") { c -> Integer.toHexString(c.fold(0) { a, b -> a * 2 + if (b) 1 else 0 }) }
            val ok = best.value <= 30 && second - best.value >= 6
            val key = "d$sig"
            if (sampled.size < 90 && sampled.add(key)) Log.i("DirectNav", "exit digit ${DW}x$DH sig=$sig read=${best.key} dist=${best.value} next=$second accepted=$ok")
            if (ok) best.key else null
        }.getOrNull()
    }

    /** Lettura della forma dell'icona (solo Waze, solo se il testo non dice la direzione). */
    fun read(now: NavCard.Info): NavigationType? {
        val arrow = now.arrow ?: return null
        return runCatching { classify(bits(arrow)) }.getOrNull()
    }

    /** Registra la firma (12x12) dell'icona della svolta e la direzione stimata, una volta per disegno diverso (al massimo 60). */
    fun sample(now: NavCard.Info) {
        val arrow = now.arrow ?: return
        if (sampled.size >= 60) return
        // Solo quando la direzione non si legge dal testo
        if (NavManeuver.of(now.instruction).type != aap_protobuf.service.navigationstatus.message.NavigationManeuverOuterClass.NavigationManeuver.NavigationType.UNKNOWN) return
        runCatching {
            val n = 12
            val small = android.graphics.Bitmap.createScaledBitmap(arrow, n, n, true)
            val bg = small.getPixel(0, 0)
            fun content(c: Int): Boolean {
                val a = android.graphics.Color.alpha(c)
                if (android.graphics.Color.alpha(bg) < 64) return a > 96
                val d = Math.abs(android.graphics.Color.red(c) - android.graphics.Color.red(bg)) +
                    Math.abs(android.graphics.Color.green(c) - android.graphics.Color.green(bg)) +
                    Math.abs(android.graphics.Color.blue(c) - android.graphics.Color.blue(bg))
                return d > 120
            }
            val bits = StringBuilder()
            var count = 0
            var topX = 0.0; var topN = 0; var botX = 0.0; var botN = 0
            for (y in 0 until n) for (x in 0 until n) {
                val on = content(small.getPixel(x, y))
                bits.append(if (on) '1' else '0')
                if (on) {
                    count++
                    if (y < n / 3) { topX += x; topN++ } else if (y >= n * 2 / 3) { botX += x; botN++ }
                }
            }
            val sig = bits.toString().chunked(4).joinToString("") { Integer.toHexString(it.toInt(2)) }
            // Rotonda: anche la cifra al centro (con Android Auto normale la modalità diretta non gira)
            if (classify(BooleanArray(n * n) { bits[it] == '1' }) == NavigationType.ROUNDABOUT_ENTER_AND_EXIT_CW) exitDigit(now)
            if (!sampled.add(sig)) return
            val guess = classify(BooleanArray(n * n) { bits[it] == '1' })?.name ?: "?"
            Log.i("DirectNav", "icon sample ${n}x$n sig=$sig pixels=$count guess=$guess meters=${now.meters ?: -1}")
        }
    }
}
