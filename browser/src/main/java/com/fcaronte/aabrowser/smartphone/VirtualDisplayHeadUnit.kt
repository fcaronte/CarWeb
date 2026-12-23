package com.fcaronte.aabrowser.smartphone

import android.content.ComponentName
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent

/**
 * Accende e spegne il server dell'head unit di Android Auto con i diritti della shell (Shizuku). Il servizio del server non è
 * esportato (la shell riceve «not exported»), parte solo dal tocco sulla sua voce di menu: quindi si apre la schermata delle
 * impostazioni di Android Auto su un display virtuale che nessuno vede e si tocca la voce lì (la stessa voce accende e spegne). La voce si trova per posizione
 * (terza del menu a tre puntini), mai per testo, così non dipende dalla lingua del telefono. Non provato su un telefono.
 */
private const val AA = "com.google.android.projection.gearhead"
private const val SERVER = "DeveloperHeadUnitNetworkService"
private const val FALLBACK_ACTIVITY = "$AA/.companion.settings.DefaultSettingsActivity"
private const val DUMP_FILE = "/data/local/tmp/carweb_aa_ui.xml"
private const val MENU_ITEM = 3
private const val PAGE_WAIT_MS = 8000L
private const val MENU_WAIT_MS = 15000L
private const val DUMP_PAUSE_MS = 600L
private const val TAG_HU = "CarWebDisplayService"

private val NODE = Regex("""<node [^>]*?clickable="true"[^>]*?bounds="\[(\d+),(\d+)]\[(\d+),(\d+)]"""")

internal fun VirtualDisplayService.headUnitServerImpl(on: Boolean): String {
    return try {
        val running = serverRunning()
        if (!on) {
            if (!running) return "OK:already off"
            // Lo stesso tocco dell'avvio: la voce del menu è la stessa e spegne il server senza chiudere Android Auto
            val toggled = toggleServer(false)
            if (!toggled.startsWith("ERROR")) return toggled
            // Il tocco non è riuscito: il server resta acceso (si riusa al prossimo avvio). Niente arresto forzato da sé: chiude Android Auto
            // e, sul Xiaomi del 20/12/2026 (Audi), si portava via anche CarWeb a sessione in corso. Solo «Esci» e il riavvio a mano lo fanno
            Log.i(TAG_HU, "head unit server: menu stop failed ($toggled), leaving the server on")
            return toggled
        }
        if (running) return "OK:already on"
        toggleServer(true)
    } catch (error: Throwable) {
        Log.w(TAG_HU, "headUnitServer failed", error)
        "ERROR:${describe(error)}"
    }
}

internal fun forceStopServerImpl(): String = try {
    if (!serverRunning()) {
        "OK:already off"
    } else {
        shell("am", "force-stop", AA)
        "OK:server ${if (waitServer(false, 4000)) "off" else "still listed"} (force-stop)"
    }
} catch (error: Throwable) {
    Log.w(TAG_HU, "forceStop failed", error)
    "ERROR:${error.javaClass.simpleName}: ${error.message}"
}

// Accendendo, un giro andato a vuoto si rifà una volta da capo: nel registro del 14/12/2026 il menu non era ancora comparso
// («menu has 0 items») e il server restava spento. Spegnendo c'è già l'arresto forzato
private fun VirtualDisplayService.toggleServer(want: Boolean): String {
    val first = toggleServerOnce(want)
    if (!want || !first.startsWith("ERROR") || serverRunning()) return first
    Log.i(TAG_HU, "head unit server: $first, trying again")
    return toggleServerOnce(true)
}

/** La pagina delle impostazioni è disegnata quando due letture di fila sono uguali: solo allora si sa dove toccare. */
private fun settledDump(displayId: Int): List<Hit>? {
    val end = SystemClock.uptimeMillis() + PAGE_WAIT_MS
    var last = dump(displayId)
    while (SystemClock.uptimeMillis() < end) {
        SystemClock.sleep(DUMP_PAUSE_MS)
        val next = dump(displayId)
        if (!next.isNullOrEmpty() && next == last) return next
        last = next
    }
    return last
}

private fun VirtualDisplayService.toggleServerOnce(want: Boolean): String {
    val width = 1080
    val height = 1920
    // Superficie vera da svuotare: senza, l'app potrebbe non disegnare e non avere finestra
    val thread = HandlerThread("carweb-hu-reader").apply { start() }
    val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
    reader.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, Handler(thread.looper))
    var displayId = -1
    try {
        val created = createDisplay(reader.surface, width, height, 420, false, false)
        if (!created.startsWith("OK:")) return "ERROR:display: ${created.removePrefix("ERROR:")}"
        displayId = created.removePrefix("OK:").substringBefore(';').toInt()
        val component = ComponentName.unflattenFromString(settingsActivity()) ?: return "ERROR:no settings activity"
        val launched = launch(displayId, component)
        if (!launched.startsWith("OK")) return "ERROR:launch: $launched"
        SystemClock.sleep(1500)

        val before = settledDump(displayId) ?: return "ERROR:uiautomator dump failed on the display (${lastDumpError})"
        // I tre puntini: il bersaglio cliccabile più in alto a destra, nella fascia alta dello schermo
        val overflow = before.filter { it.top < height * 0.15 }.maxWithOrNull(compareBy({ it.right }, { -it.top }))
            ?: return "ERROR:no menu button found (${before.size} clickable)"
        tap(displayId, overflow.centerX, overflow.centerY)
        // Le voci del menu: cliccabili nuove sotto il pulsante, dall'alto in basso. Si aspetta che ci siano tutte: con
        // Android Auto appena partito il menu può metterci qualche secondo
        val known = before.toSet()
        val end = SystemClock.uptimeMillis() + MENU_WAIT_MS
        var items = emptyList<Hit>()
        do {
            SystemClock.sleep(DUMP_PAUSE_MS)
            val after = dump(displayId) ?: return "ERROR:second dump failed"
            items = after.filter { it !in known && it.top >= overflow.top }.sortedBy { it.top }
        } while (items.size < MENU_ITEM && SystemClock.uptimeMillis() < end)
        if (items.size < MENU_ITEM) return "ERROR:menu has ${items.size} items, need $MENU_ITEM"
        val item = items[MENU_ITEM - 1]
        tap(displayId, item.centerX, item.centerY)
        val done = waitServer(want, if (want) 15000 else 6000)
        Log.i(TAG_HU, "head unit server: want=${if (want) "on" else "off"} items=${items.size} done=$done")
        return if (done) "OK:server ${if (want) "on" else "off"}" else "ERROR:the menu item was tapped but the server did not change (items=${items.size})"
    } finally {
        if (displayId > 0) {
            runCatching { closeApp(displayId) }
            runCatching { releaseDisplay(displayId) }
        }
        runCatching { reader.close() }
        thread.quitSafely()
    }
}

private data class Hit(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val centerX get() = (left + right) / 2f
    val centerY get() = (top + bottom) / 2f
}

private var lastDumpError = ""

private fun dump(displayId: Int): List<Hit>? {
    for (args in listOf(arrayOf("uiautomator", "dump", "--display", displayId.toString(), DUMP_FILE), arrayOf("uiautomator", "dump", DUMP_FILE))) {
        val out = shell(*args)
        val xml = shell("cat", DUMP_FILE)
        if (xml.contains("<hierarchy")) {
            return NODE.findAll(xml).map {
                val (l, t, r, b) = it.destructured
                Hit(l.toInt(), t.toInt(), r.toInt(), b.toInt())
            }.filter { it.right > it.left && it.bottom > it.top }.toList()
        }
        lastDumpError = out.take(120)
    }
    return null
}

private fun VirtualDisplayService.tap(displayId: Int, x: Float, y: Float) {
    val now = SystemClock.uptimeMillis()
    for ((action, at) in listOf(MotionEvent.ACTION_DOWN to now, MotionEvent.ACTION_UP to now + 60)) {
        val event = MotionEvent.obtain(now, at, action, x, y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        try {
            inject(event, displayId)
        } finally {
            event.recycle()
        }
        SystemClock.sleep(60)
    }
}

private fun serverRunning(): Boolean = shell("dumpsys", "activity", "services", AA).contains(SERVER)

private fun waitServer(want: Boolean, timeoutMs: Long): Boolean {
    val end = SystemClock.uptimeMillis() + timeoutMs
    while (SystemClock.uptimeMillis() < end) {
        if (serverRunning() == want) return true
        SystemClock.sleep(400)
    }
    return false
}

/** L'attività con cui Android Auto si apre sul telefono (la sua icona), dal sistema; quella nota se non risponde. */
private fun settingsActivity(): String {
    val line = shell("cmd", "package", "resolve-activity", "--brief", "-c", "android.intent.category.LAUNCHER", AA)
        .lines().map { it.trim() }.lastOrNull { it.startsWith("$AA/") }
    return line ?: FALLBACK_ACTIVITY
}

private fun shell(vararg command: String): String = try {
    val process = ProcessBuilder(*command).redirectErrorStream(true).start()
    val text = process.inputStream.bufferedReader().use { it.readText() }
    process.waitFor()
    text
} catch (error: Exception) {
    ""
}
