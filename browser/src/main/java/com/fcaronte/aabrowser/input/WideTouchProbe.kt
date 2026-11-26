package com.fcaronte.aabrowser.input

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.fcaronte.aabrowser.BuildConfig
import com.fcaronte.aabrowser.smartphone.GestureKind
import com.fcaronte.aabrowser.smartphone.IWideTouchCallback
import com.fcaronte.aabrowser.smartphone.ProbeEvent
import com.fcaronte.aabrowser.smartphone.ShizukuAppBridge
import com.fcaronte.aabrowser.smartphone.ShizukuManager
import com.fcaronte.aabrowser.smartphone.TouchCoordinates
import com.fcaronte.aabrowser.smartphone.TouchGesture
import com.fcaronte.aabrowser.smartphone.TouchGestureRecognizer
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.fcaronte.aabrowser.pages.AppsApi

/**
 * Lato app della sonda dei tocchi della Wide (solo per la build debug: la apre la pagina `https://player.local/touchtest`).
 * Riceve dal servizio di Shizuku i tocchi veri del display di Android Auto, riceve dalla Wide i gesti dell'host (onClick,
 * onScroll, onFling, onScale) e tiene le due liste una accanto all'altra per la pagina e per il rapporto. NON cambia come la
 * Wide tratta i gesti: la Wide chiama solo i metodi `host…`, che guardano e basta.
 *
 * NON provato in auto. Registro con il tag `WideTouch` (eventi, al massimo [MAX_LOGGED] per apertura) e `WideTouchReport`
 * (il rapporto): solo numeri e nomi di gesti, nessun indirizzo, nessun testo della pagina.
 */
object WideTouchProbe {
    private const val TAG = "WideTouch"
    private const val REPORT_TAG = "WideTouchReport"
    private const val MAX_LOGGED = 300
    private const val MAX_ENTRIES = 600
    private const val REPORT_LINES = 100
    private const val STALE_POLL_MS = 30_000L
    private const val LATENCY_WINDOW_MS = 3_000L

    /** Misure della Wide al momento: la superficie e dove sta la WebView su di essa (px della superficie). */
    class Layout(val surfaceWidth: Int, val surfaceHeight: Int, val webLeft: Int, val webTop: Int, val webWidth: Int, val webHeight: Int)

    private class Entry(val seq: Long, val json: JSONObject, val line: String)

    private val lock = Any()

    @Volatile
    var layoutProvider: (() -> Layout?)? = null

    @Volatile
    var isActive = false
        private set

    /** La pagina di prova è aperta: i gesti dell'host si contano anche se il monitor di Shizuku non è partito. */
    @Volatile
    private var pageOpen = false

    private val entries = ArrayDeque<Entry>()
    private var seq = 0L
    private var probeCount = 0L
    private var hostCount = 0L
    private var probeLogged = 0
    private var hostLogged = 0
    private var lastProbeTime = -1L
    private var lastGesture: TouchGesture? = null
    private var recognizer = TouchGestureRecognizer()
    private var monitorState = "off"
    private var monitorMessage = ""
    private var displayId = -1
    private var displayName = ""
    private var displayWidth = 0
    private var displayHeight = 0
    private var displayWeak = false
    private var displayLines: List<String> = emptyList()
    private var targetsNote = ""
    private var lastPollAt = 0L
    private var appContext: Context? = null

    // ------------------------------------------------------------------ vita della sonda

    /** Apre il monitor (la pagina lo chiede quando si apre). Solo debug; in movimento senza Modalità passeggero no. */
    fun start(context: Context) {
        if (!BuildConfig.DEBUG) return
        appContext = context.applicationContext
        reset()
        lastPollAt = SystemClock.uptimeMillis()
        pageOpen = true
        if (DrivingState.isLocked) {
            setState("locked", "bloccato: l'auto è in movimento")
            return
        }
        val status = ShizukuManager.status(context)
        if (status != ShizukuManager.Status.READY) {
            setState("error", "Shizuku non pronto (${AppsApi.statusName(status)})")
            return
        }
        isActive = true
        setState("starting", "apro il monitor…")
        ShizukuAppBridge.startTouchMonitor(context, -1, callback) { reply -> onStartReply(reply) }
    }

    fun stop(context: Context? = null) {
        val ctx = context ?: appContext
        isActive = false
        pageOpen = false
        if (ctx != null) ShizukuAppBridge.stopTouchMonitor(ctx)
        setState("off", "fermo")
    }

    private fun onStartReply(reply: String) {
        val lines = reply.lines()
        val head = lines.firstOrNull().orEmpty()
        synchronized(lock) { displayLines = lines.drop(1).filter { it.isNotBlank() } }
        if (head.startsWith("OK:")) {
            val fields = head.removePrefix("OK:").split(';').mapNotNull { part ->
                part.indexOf('=').takeIf { it > 0 }?.let { part.substring(0, it) to part.substring(it + 1) }
            }.toMap()
            val size = fields["size"].orEmpty().split('x')
            synchronized(lock) {
                displayId = fields["display"]?.toIntOrNull() ?: -1
                displayName = fields["name"].orEmpty()
                displayWidth = size.getOrNull(0)?.toIntOrNull() ?: 0
                displayHeight = size.getOrNull(1)?.toIntOrNull() ?: 0
                displayWeak = fields["weak"] == "true"
            }
            setState("active", "monitor attivo sul display $displayId" + if (displayWeak) " (scelto a caso: nessun display di Android Auto riconosciuto)" else "")
        } else {
            isActive = false
            setState("error", head.removePrefix("ERROR:").take(300))
        }
    }

    private fun setState(state: String, message: String) {
        synchronized(lock) {
            monitorState = state
            monitorMessage = message
        }
        Log.i(TAG, "probe state=$state $message")
    }

    /** Azzera tracce, contatori e righe (la sonda resta com'è). */
    fun reset() {
        synchronized(lock) {
            entries.clear()
            probeCount = 0
            hostCount = 0
            probeLogged = 0
            hostLogged = 0
            lastProbeTime = -1
            lastGesture = null
            targetsNote = ""
            recognizer = TouchGestureRecognizer()
        }
    }

    // ------------------------------------------------------------------ tocchi veri (dal servizio, thread del binder)

    private val callback = object : IWideTouchCallback.Stub() {
        override fun onEvent(
            action: Int, actionIndex: Int, pointerCount: Int, x: FloatArray?, y: FloatArray?, pressure: FloatArray?,
            source: Int, displayId: Int, eventTimeMs: Long
        ) {
            if (x == null || y == null || pressure == null) return
            if (!isActive) return
            // Come per i tocchi: in movimento senza la Modalità passeggero la sonda non registra niente
            if (DrivingState.isLocked) return
            if (SystemClock.uptimeMillis() - lastPollAt > STALE_POLL_MS) {
                // La pagina non c'è più (chiusa senza dirlo): la sonda si spegne da sola
                stop()
                return
            }
            record(ProbeEvent(action, actionIndex, x, y, pressure, source, displayId, eventTimeMs))
        }

        override fun onStatus(message: String?) {
            setState("error", message.orEmpty())
        }
    }

    private fun coordinates(): TouchCoordinates {
        val layout = layoutProvider?.invoke()
        return TouchCoordinates.fromSizes(displayWidth, displayHeight, layout?.surfaceWidth ?: 0, layout?.surfaceHeight ?: 0)
    }

    private fun record(event: ProbeEvent) {
        val conversion = coordinates()
        synchronized(lock) {
            probeCount++
            lastProbeTime = event.timeMs
            val sx = JSONArray()
            val sy = JSONArray()
            val xs = JSONArray()
            val ys = JSONArray()
            for (i in 0 until event.pointerCount) {
                sx.put(round(conversion.toSurfaceX(event.x[i])))
                sy.put(round(conversion.toSurfaceY(event.y[i])))
                xs.put(round(event.x[i]))
                ys.put(round(event.y[i]))
            }
            val name = ProbeEvent.actionName(event.action)
            val json = JSONObject().put("t", "p").put("a", name).put("n", event.pointerCount).put("x", xs).put("y", ys)
                .put("sx", sx).put("sy", sy).put("p", round(event.pressure[0], 2)).put("src", "0x" + event.source.toString(16))
                .put("d", event.displayId).put("tm", event.timeMs)
            val points = (0 until event.pointerCount).joinToString(";") { "${event.x[it].toInt()},${event.y[it].toInt()}" }
            val line = "sonda $name n=${event.pointerCount} pts=$points p=${"%.2f".format(Locale.US, event.pressure[0])} " +
                "src=0x${event.source.toString(16)} display=${event.displayId} t=${event.timeMs}"
            add(json, line)
            if (probeLogged < MAX_LOGGED) {
                probeLogged++
                Log.i(TAG, "#$probeCount $line")
            }
            recognizer.feed(event)?.let { gesture ->
                lastGesture = gesture
                val g = JSONObject().put("t", "g").put("kind", gesture.kind.name).put("fingers", gesture.fingers)
                    .put("sx0", round(conversion.toSurfaceX(gesture.startX))).put("sy0", round(conversion.toSurfaceY(gesture.startY)))
                    .put("sx1", round(conversion.toSurfaceX(gesture.endX))).put("sy1", round(conversion.toSurfaceY(gesture.endY)))
                    .put("dist", round(gesture.distance)).put("ms", gesture.durationMs).put("v", round(gesture.velocity))
                    .put("dir", gesture.direction.name).put("scale", round(gesture.scale, 2)).put("tm", gesture.endTimeMs)
                add(g, "gesto ${describe(gesture)}")
                Log.i(TAG, "gesture ${describe(gesture)}")
            }
        }
    }

    // ------------------------------------------------------------------ gesti dell'host (dalla Wide, thread principale)

    fun hostClick(x: Float, y: Float) = host("click", x, y, 0f, 0f, 1f)
    fun hostScroll(dx: Float, dy: Float) = host("scroll", 0f, 0f, dx, dy, 1f)
    fun hostFling(vx: Float, vy: Float) = host("fling", 0f, 0f, vx, vy, 1f)
    fun hostScale(fx: Float, fy: Float, factor: Float) = host("scale", fx, fy, 0f, 0f, factor)

    private fun host(kind: String, x: Float, y: Float, dx: Float, dy: Float, factor: Float) {
        if (!pageOpen || DrivingState.isLocked) return
        val now = SystemClock.uptimeMillis()
        if (now - lastPollAt > STALE_POLL_MS) {
            pageOpen = false
            return
        }
        synchronized(lock) {
            hostCount++
            // Tempo dall'ultimo evento della sonda a questo gesto (nessuno entro 3 s = non si sa)
            val latency = if (lastProbeTime in 0..now && now - lastProbeTime <= LATENCY_WINDOW_MS) now - lastProbeTime else null
            val json = JSONObject().put("t", "h").put("k", kind).put("x", round(x)).put("y", round(y))
                .put("dx", round(dx)).put("dy", round(dy)).put("sc", round(factor, 3)).put("tm", now)
            if (latency != null) json.put("lat", latency)
            val line = "host $kind x=${x.toInt()} y=${y.toInt()} dx=${dx.toInt()} dy=${dy.toInt()} scale=${"%.3f".format(Locale.US, factor)}" +
                (latency?.let { " dopo ${it}ms dall'ultimo evento della sonda" } ?: "")
            add(json, line)
            if (hostLogged < MAX_LOGGED) {
                hostLogged++
                Log.i(TAG, "host#$hostCount $line")
            }
        }
    }

    // ------------------------------------------------------------------ pagina

    private fun add(json: JSONObject, line: String) {
        seq++
        json.put("s", seq)
        entries.addLast(Entry(seq, json, line))
        while (entries.size > MAX_ENTRIES) entries.removeFirst()
    }

    /** Stato e righe nuove dopo [since], per la pagina (che chiede ogni 100 ms). */
    fun poll(context: Context, since: Long): JSONObject {
        lastPollAt = SystemClock.uptimeMillis()
        val list = JSONArray()
        var last = since
        synchronized(lock) {
            for (entry in entries) if (entry.seq > since) {
                list.put(entry.json)
                last = entry.seq
            }
        }
        return JSONObject().put("seq", last).put("entries", list).put("state", state(context))
    }

    fun state(context: Context): JSONObject {
        val layout = layoutProvider?.invoke()
        val status = ShizukuManager.status(context)
        synchronized(lock) {
            val conversion = coordinates()
            return JSONObject()
                .put("shizuku", AppsApi.statusName(status))
                .put("monitor", JSONObject().put("state", monitorState).put("message", monitorMessage))
                .put("locked", DrivingState.isLocked)
                .put("display", if (displayId >= 0) JSONObject().put("id", displayId).put("name", displayName)
                    .put("w", displayWidth).put("h", displayHeight).put("weak", displayWeak) else JSONObject.NULL)
                .put("surface", if (layout != null) JSONObject().put("w", layout.surfaceWidth).put("h", layout.surfaceHeight)
                    .put("ox", layout.webLeft).put("oy", layout.webTop).put("ww", layout.webWidth).put("wh", layout.webHeight)
                else JSONObject.NULL)
                .put("mapping", JSONObject().put("sx", conversion.scaleX).put("sy", conversion.scaleY))
                .put("counters", JSONObject().put("probe", probeCount).put("host", hostCount))
                .put("gesture", lastGesture?.let { describe(it) } ?: JSONObject.NULL)
        }
    }

    /** Il risultato dei 5 bersagli come lo vede la pagina (una riga di testo), per il rapporto. */
    fun setTargetsNote(note: String) {
        synchronized(lock) { targetsNote = note.take(2000) }
    }

    // ------------------------------------------------------------------ rapporto

    /** Il rapporto (testo): display, stato del monitor, bersagli e le ultime 100 righe. Va anche nel registro `WideTouchReport`. */
    fun report(context: Context, serviceInfo: String?): String {
        val layout = layoutProvider?.invoke()
        val text = synchronized(lock) {
            val conversion = coordinates()
            buildString {
                appendLine("== Rapporto sonda tocchi Wide (${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}) ==")
                appendLine("NON provato in auto fino a questo rapporto: i numeri sotto sono i primi dati veri.")
                appendLine("Shizuku: ${AppsApi.statusName(ShizukuManager.status(context))}")
                appendLine("Monitor: $monitorState - $monitorMessage")
                appendLine("Display scelto: " + if (displayId >= 0) "id=$displayId nome=\"$displayName\" ${displayWidth}x$displayHeight${if (displayWeak) " (debole)" else ""}" else "nessuno")
                appendLine("Superficie Wide: " + (layout?.let { "${it.surfaceWidth}x${it.surfaceHeight}, WebView ${it.webWidth}x${it.webHeight} in (${it.webLeft},${it.webTop})" } ?: "?"))
                appendLine("Conversione display -> superficie: x*${"%.4f".format(Locale.US, conversion.scaleX)} y*${"%.4f".format(Locale.US, conversion.scaleY)}")
                appendLine("Contatori: eventi sonda=$probeCount, gesti host=$hostCount")
                appendLine("Ultimo gesto della sonda: " + (lastGesture?.let { describe(it) } ?: "-"))
                if (targetsNote.isNotBlank()) appendLine("Bersagli: $targetsNote")
                appendLine("-- Display (sonda):")
                displayLines.forEach { appendLine(it) }
                if (!serviceInfo.isNullOrBlank()) {
                    appendLine("-- Servizio:")
                    appendLine(serviceInfo)
                }
                appendLine("-- Ultime ${REPORT_LINES} righe:")
                entries.toList().takeLast(REPORT_LINES).forEach { appendLine("[${it.seq}] ${it.line}") }
            }
        }
        // Il registro ha un limite per riga: una riga per volta
        text.lineSequence().forEach { if (it.isNotBlank()) Log.i(REPORT_TAG, it.take(3500)) }
        return text
    }

    // ------------------------------------------------------------------ aiuti

    private fun round(value: Float, digits: Int = 1): Double {
        val factor = Math.pow(10.0, digits.toDouble())
        return Math.round(value * factor) / factor
    }

    private fun describe(gesture: TouchGesture): String = when (gesture.kind) {
        GestureKind.TAP -> "tap a ${gesture.startX.toInt()},${gesture.startY.toInt()} (${gesture.durationMs} ms)"
        GestureKind.LONG_PRESS -> "pressione prolungata a ${gesture.startX.toInt()},${gesture.startY.toInt()} (${gesture.durationMs} ms)"
        GestureKind.DRAG -> "trascinamento ${gesture.direction.name.lowercase()} ${gesture.distance.toInt()} px (${gesture.durationMs} ms)"
        GestureKind.SWIPE -> "swipe ${gesture.direction.name.lowercase()} ${gesture.distance.toInt()} px a ${gesture.velocity.toInt()} px/s"
        GestureKind.PINCH -> "pizzico x${"%.2f".format(Locale.US, gesture.scale)} con ${gesture.fingers} dita"
        GestureKind.MULTI_TAP -> "tap a ${gesture.fingers} dita"
        GestureKind.MULTI_DRAG -> "trascinamento a ${gesture.fingers} dita ${gesture.distance.toInt()} px"
    }
}
