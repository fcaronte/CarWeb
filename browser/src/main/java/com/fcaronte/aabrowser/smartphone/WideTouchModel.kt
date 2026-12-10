package com.fcaronte.aabrowser.smartphone

import kotlin.math.abs
import kotlin.math.hypot

/*
 * Parti pure (senza Android, con i loro test) della sonda dei tocchi della Wide: elenco e scelta del display di Android Auto,
 * conversione delle coordinate display → superficie e riconoscimento dei gesti dai tocchi veri. Il servizio di Shizuku
 * (WideTouchMonitor) e l'app (WideTouchProbe) le usano; sono una sonda: nessuna di queste cose cambia come la Wide
 * tratta i gesti di Android Auto.
 */

/** Un display come lo descrive il sistema. [owner] è il pacchetto che lo ha creato (null = non si sa). */
data class DisplayDesc(
    val id: Int,
    val name: String,
    val owner: String?,
    val width: Int,
    val height: Int,
    val flags: String,
    val type: String?,
    val source: String
) {
    /** Il proprietario si scrive nel registro solo se è di sistema o nostro: i pacchetti delle app dell'utente sono dati personali. */
    fun ownerForLog(): String = when {
        owner == null -> "?"
        owner == "null" -> "none"
        owner.startsWith("com.google.android.") || owner.startsWith("android") || owner.startsWith("com.android.") ||
            owner == OWN_PACKAGE -> owner
        else -> "other-app"
    }

    fun describeForLog(): String =
        "display id=$id name=\"$name\" owner=${ownerForLog()} size=${width}x$height type=${type ?: "?"} flags=[$flags] ($source)"

    companion object {
        const val OWN_PACKAGE = "com.fcaronte.aabrowser"
    }
}

/** Legge i display dall'uscita di `dumpsys display` (l'unico posto dove la shell vede anche i display privati di altre app). */
object DumpsysDisplays {
    // Le versioni di Android scrivono `{"Nome, displayId 3"` oppure `{"Nome", displayId 3`
    private val header = Regex("DisplayInfo\\{\"(.*?)\"?, displayId (\\d+)")
    private val real = Regex("real (\\d+) x (\\d+)")
    private val type = Regex("\\btype ([A-Z_]+)")
    private val owner = Regex("(?:ownerPackageName|\\bowner) ([^,}\\s(]+)")
    private val flags = Regex("flags (.*?)(?:, [a-z]|\\})")

    /** Un elemento per id (il primo: `mBaseDisplayInfo` viene prima di quello con le modifiche). Righe che non si leggono si saltano. */
    fun parse(text: String): List<DisplayDesc> {
        val seen = LinkedHashMap<Int, DisplayDesc>()
        for (line in text.lineSequence()) {
            val head = header.find(line) ?: continue
            val id = head.groupValues[2].toIntOrNull() ?: continue
            if (id in seen) continue
            val size = real.find(line)
            seen[id] = DisplayDesc(
                id = id,
                name = head.groupValues[1],
                owner = owner.find(line)?.groupValues?.get(1),
                width = size?.groupValues?.get(1)?.toIntOrNull() ?: 0,
                height = size?.groupValues?.get(2)?.toIntOrNull() ?: 0,
                flags = flags.find(line)?.groupValues?.get(1)?.trim().orEmpty(),
                type = type.find(line)?.groupValues?.get(1),
                source = "dumpsys"
            )
        }
        return seen.values.toList()
    }

    private val packageName = Regex("\\b[a-z][a-z0-9_]*(?:\\.[A-Za-z0-9_]+){2,}")

    /**
     * Le righe grezze dei display, per il registro quando la lettura non trova quello che serve. I pacchetti che non sono di
     * Google, di Android o nostri sono nascosti (dati personali).
     */
    fun rawLines(text: String): List<String> = text.lineSequence()
        .filter { "displayId" in it }
        .map { line ->
            packageName.replace(line.trim()) { match ->
                val name = match.value
                if (name.startsWith("com.google.android.") || name.startsWith("com.android.") || name.startsWith("android.") ||
                    name == DisplayDesc.OWN_PACKAGE) name else "other-app"
            }.take(RAW_LINE_CHARS)
        }
        .distinct()
        .take(RAW_LINES)
        .toList()

    private const val RAW_LINES = 20
    private const val RAW_LINE_CHARS = 400
}

/** Sceglie il display di proiezione di Android Auto fra quelli trovati. */
object AaDisplayPicker {
    data class Choice(val display: DisplayDesc, val score: Int, val weak: Boolean)

    private const val STRONG = 50

    fun score(display: DisplayDesc): Int {
        // Quelli dell'app (display delle app del telefono, presentazione della Wide) e il display del telefono non sono l'auto
        if (display.id <= 0 || display.name == "CarWebApps" || display.owner == DisplayDesc.OWN_PACKAGE) return -1
        val name = display.name.lowercase()
        val owner = display.owner?.lowercase().orEmpty()
        var score = 0
        if ("gearhead" in owner || "projection" in owner) score += 100
        if ("android auto" in name || "gearhead" in name || "projection" in name) score += 60
        if ("auto" in name || "car" in name) score += 10
        if (display.type == "VIRTUAL") score += 10
        return score
    }

    /** Il migliore; [Choice.weak] se nessuno ha il nome o il proprietario di Android Auto (si prende il virtuale più grande). */
    fun pick(displays: List<DisplayDesc>): Choice? {
        val scored = displays.map { it to score(it) }.filter { it.second >= 0 }
        scored.filter { it.second >= STRONG }.maxByOrNull { it.second }?.let { return Choice(it.first, it.second, false) }
        val virtual = scored.filter { it.first.type == "VIRTUAL" }.maxByOrNull { it.first.width.toLong() * it.first.height }
        return virtual?.let { Choice(it.first, it.second, true) }
    }
}

/**
 * Dal display di Android Auto (quello dei tocchi veri) alla superficie della Wide (quella dei gesti dell'host): di serie una
 * scala per asse, senza spostamento; [fitAxis] ricava scala e spostamento dai bersagli toccati se i due non coincidono.
 */
data class TouchCoordinates(
    val scaleX: Float,
    val offsetX: Float,
    val scaleY: Float,
    val offsetY: Float
) {
    fun toSurfaceX(x: Float): Float = x * scaleX + offsetX
    fun toSurfaceY(y: Float): Float = y * scaleY + offsetY

    companion object {
        val IDENTITY = TouchCoordinates(1f, 0f, 1f, 0f)

        /** Le due misure in px; se una manca (0) la conversione è l'identità: le coordinate restano quelle del display. */
        fun fromSizes(displayWidth: Int, displayHeight: Int, surfaceWidth: Int, surfaceHeight: Int): TouchCoordinates =
            if (displayWidth <= 0 || displayHeight <= 0 || surfaceWidth <= 0 || surfaceHeight <= 0) IDENTITY
            else TouchCoordinates(surfaceWidth.toFloat() / displayWidth, 0f, surfaceHeight.toFloat() / displayHeight, 0f)

        /**
         * Minimi quadrati di `surface = scala * display + spostamento` da coppie (display, superficie). null con meno di due
         * punti o con tutti i punti display uguali (la scala non si può ricavare).
         */
        fun fitAxis(pairs: List<Pair<Float, Float>>): Pair<Float, Float>? {
            if (pairs.size < 2) return null
            val n = pairs.size.toDouble()
            val sx = pairs.sumOf { it.first.toDouble() }
            val sy = pairs.sumOf { it.second.toDouble() }
            val sxx = pairs.sumOf { it.first.toDouble() * it.first }
            val sxy = pairs.sumOf { it.first.toDouble() * it.second }
            val denominator = n * sxx - sx * sx
            if (abs(denominator) < 1e-6) return null
            val scale = (n * sxy - sx * sy) / denominator
            return scale.toFloat() to ((sy - scale * sx) / n).toFloat()
        }
    }
}

/** Un evento della sonda (copia dei valori di un MotionEvent: gli stessi numeri che passano dal binder). */
class ProbeEvent(
    val action: Int,
    val actionIndex: Int,
    val x: FloatArray,
    val y: FloatArray,
    val pressure: FloatArray,
    val source: Int,
    val displayId: Int,
    val timeMs: Long
) {
    val pointerCount: Int get() = x.size

    companion object {
        const val DOWN = 0
        const val UP = 1
        const val MOVE = 2
        const val CANCEL = 3
        const val POINTER_DOWN = 5
        const val POINTER_UP = 6

        fun actionName(action: Int): String = when (action) {
            DOWN -> "DOWN"
            UP -> "UP"
            MOVE -> "MOVE"
            CANCEL -> "CANCEL"
            POINTER_DOWN -> "PDOWN"
            POINTER_UP -> "PUP"
            else -> "A$action"
        }
    }
}

enum class GestureKind { TAP, LONG_PRESS, DRAG, SWIPE, PINCH, MULTI_TAP, MULTI_DRAG }

enum class Direction { LEFT, RIGHT, UP, DOWN, NONE }

/** Un gesto riconosciuto dai tocchi veri. Le distanze sono nei px del display di Android Auto. */
data class TouchGesture(
    val kind: GestureKind,
    val fingers: Int,
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
    val distance: Float,
    val durationMs: Long,
    val velocity: Float,
    val direction: Direction,
    val scale: Float,
    val endTimeMs: Long
)

/**
 * Riconosce tap, pressione prolungata, trascinamento, swipe e pizzico da una sequenza di eventi (dal primo dito giù
 * all'ultimo su). Soglie in px del display: [slopPx] = quanto ci si può muovere restando fermi, [longPressMs], [swipeVelocity]
 * = velocità dell'ultimo tratto (px/s) da cui un trascinamento è uno swipe, [pinchRatio] = variazione della distanza fra due
 * dita da cui è un pizzico.
 */
class TouchGestureRecognizer(
    private val slopPx: Float = 24f,
    private val longPressMs: Long = 500,
    private val swipeVelocity: Float = 800f,
    private val pinchRatio: Float = 0.12f,
    private val velocityWindowMs: Long = 100
) {
    private class Sample(val t: Long, val x: Float, val y: Float)

    private var active = false
    private var startTime = 0L
    private var startX = 0f
    private var startY = 0f
    private var maxFingers = 0
    private var maxTravel = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var pinchStart = 0f
    private var pinchEnd = 0f
    private val samples = ArrayList<Sample>()

    /** Un evento: restituisce il gesto quando l'ultimo dito si alza (o l'evento è annullato), altrimenti null. */
    fun feed(event: ProbeEvent): TouchGesture? {
        if (event.pointerCount == 0) return null
        val action = event.action
        if (!active) {
            if (action != ProbeEvent.DOWN) return null
            begin(event)
            return null
        }
        if (action == ProbeEvent.DOWN) begin(event)
        track(event)
        if (event.pointerCount >= 2) {
            val distance = hypot(event.x[0] - event.x[1], event.y[0] - event.y[1])
            if (pinchStart <= 0f) pinchStart = distance
            pinchEnd = distance
        }
        return when {
            action == ProbeEvent.CANCEL -> finish(event, cancelled = true)
            action == ProbeEvent.UP -> finish(event, cancelled = false)
            else -> null
        }
    }

    private fun begin(event: ProbeEvent) {
        active = true
        startTime = event.timeMs
        startX = event.x[0]
        startY = event.y[0]
        lastX = startX
        lastY = startY
        maxFingers = event.pointerCount
        maxTravel = 0f
        pinchStart = 0f
        pinchEnd = 0f
        samples.clear()
        samples.add(Sample(event.timeMs, startX, startY))
    }

    private fun track(event: ProbeEvent) {
        maxFingers = maxOf(maxFingers, event.pointerCount)
        // Il primo dito traccia il percorso; l'ultimo evento (UP) ha le sue coordinate
        lastX = event.x[0]
        lastY = event.y[0]
        maxTravel = maxOf(maxTravel, hypot(lastX - startX, lastY - startY))
        samples.add(Sample(event.timeMs, lastX, lastY))
    }

    private fun finish(event: ProbeEvent, cancelled: Boolean): TouchGesture? {
        active = false
        if (cancelled) return null
        val duration = event.timeMs - startTime
        val dx = lastX - startX
        val dy = lastY - startY
        val distance = hypot(dx, dy)
        val direction = directionOf(dx, dy)
        if (maxFingers >= 2) {
            val scale = if (pinchStart > 0f) pinchEnd / pinchStart else 1f
            val pinched = pinchStart > 0f && abs(scale - 1f) >= pinchRatio && abs(pinchEnd - pinchStart) >= slopPx
            val kind = when {
                pinched -> GestureKind.PINCH
                maxTravel < slopPx -> GestureKind.MULTI_TAP
                else -> GestureKind.MULTI_DRAG
            }
            return TouchGesture(kind, maxFingers, startX, startY, lastX, lastY, distance, duration, 0f, direction, scale, event.timeMs)
        }
        if (maxTravel < slopPx) {
            val kind = if (duration >= longPressMs) GestureKind.LONG_PRESS else GestureKind.TAP
            return TouchGesture(kind, 1, startX, startY, lastX, lastY, distance, duration, 0f, Direction.NONE, 1f, event.timeMs)
        }
        val velocity = endVelocity()
        val kind = if (velocity >= swipeVelocity) GestureKind.SWIPE else GestureKind.DRAG
        return TouchGesture(kind, 1, startX, startY, lastX, lastY, distance, duration, velocity, direction, 1f, event.timeMs)
    }

    /** Velocità dell'ultimo tratto: dal primo campione dentro la finestra all'ultimo, in px/s. */
    private fun endVelocity(): Float {
        val last = samples.last()
        val first = samples.firstOrNull { last.t - it.t <= velocityWindowMs } ?: return 0f
        val dt = last.t - first.t
        if (dt <= 0) return 0f
        return hypot(last.x - first.x, last.y - first.y) * 1000f / dt
    }

    private companion object {
        fun directionOf(dx: Float, dy: Float): Direction = when {
            abs(dx) < 1f && abs(dy) < 1f -> Direction.NONE
            abs(dx) >= abs(dy) -> if (dx > 0) Direction.RIGHT else Direction.LEFT
            else -> if (dy > 0) Direction.DOWN else Direction.UP
        }
    }
}
