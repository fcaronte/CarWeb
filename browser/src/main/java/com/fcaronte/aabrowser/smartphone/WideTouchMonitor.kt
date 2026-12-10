package com.fcaronte.aabrowser.smartphone

import android.annotation.SuppressLint
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import android.util.Log
import android.view.InputChannel
import android.view.InputEvent
import android.view.InputEventReceiver
import android.view.MotionEvent
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.TimeUnit

/**
 * Sonda dei tocchi veri della Wide: gira nel processo di Shizuku (uid shell) e apre un monitor di input sul display di
 * proiezione di Android Auto. Il monitor è di sola lettura (non si chiama mai `pilferPointers`: i tocchi continuano ad andare
 * dove andavano) e non tiene sveglio il telefono: niente wake lock, niente schermata di attesa.
 *
 * Gli eventi vanno all'app con un binder ([IWideTouchCallback]). Registro con il tag `WideTouch`, anche in release, al massimo
 * [MAX_LOGGED_EVENTS] eventi per apertura e solo numeri (nessun indirizzo, nessun testo).
 *
 * NON provato in auto: se il sistema non dà il permesso MONITOR_INPUT alla shell, o la riflessione fallisce, l'errore esatto e
 * il motivo vanno nel registro e nella risposta di [start].
 */
internal class WideTouchMonitor(private val displayManager: () -> DisplayManager) {
    private var thread: HandlerThread? = null
    private var monitor: Any? = null
    private var receiver: InputEventReceiver? = null

    @Volatile
    private var callback: IWideTouchCallback? = null
    private var chosen: DisplayDesc? = null
    private var lastDisplays: List<DisplayDesc> = emptyList()
    private var rawDump: List<String> = emptyList()
    private var lastResult = "not started"
    private var total = 0L
    private var logged = 0

    val isActive: Boolean get() = receiver != null

    /** Risposta: prima riga "OK:display=<id>;..." o "ERROR:<motivo>", poi una riga per ogni display trovato. */
    @Synchronized
    fun start(target: IWideTouchCallback?, preferredDisplayId: Int): String {
        stop()
        if (target == null) return "ERROR:no callback"
        total = 0
        logged = 0
        val displays = listDisplays()
        lastDisplays = displays
        displays.forEach { Log.i(TAG, it.describeForLog()) }
        val choice: AaDisplayPicker.Choice? = if (preferredDisplayId >= 0) {
            displays.firstOrNull { it.id == preferredDisplayId }?.let { AaDisplayPicker.Choice(it, 0, true) }
                ?: AaDisplayPicker.Choice(DisplayDesc(preferredDisplayId, "?", null, 0, 0, "", null, "asked"), 0, true)
        } else {
            AaDisplayPicker.pick(displays)
        }
        val listing = (displays.map { it.describeForLog() } + rawDump.map { "raw: $it" }).joinToString("\n")
        if (choice == null) {
            return fail("no display of Android Auto found among ${displays.size} displays (none is virtual and not ours)", listing)
        }
        val display = choice.display
        chosen = display
        Log.i(TAG, "chosen display ${display.id} \"${display.name}\" weak=${choice.weak} score=${choice.score}")
        return try {
            val inputMonitor = openMonitor(display.id)
            monitor = inputMonitor
            val channel = inputMonitor.javaClass.getMethod("getInputChannel").invoke(inputMonitor) as? InputChannel
                ?: return fail("InputMonitor without input channel", listing)
            val looperThread = HandlerThread("carweb-wide-touch").also { it.start() }
            thread = looperThread
            callback = target
            // Il ricevitore si crea sul thread del suo Looper
            val created = java.util.concurrent.CompletableFuture<Result<InputEventReceiver>>()
            Handler(looperThread.looper).post {
                created.complete(runCatching { Receiver(channel, looperThread.looper) })
            }
            receiver = created.get(3, TimeUnit.SECONDS).getOrThrow()
            lastResult = "monitoring display ${display.id}"
            Log.i(TAG, "monitor started on display ${display.id} (${display.width}x${display.height}), weak=${choice.weak}")
            "OK:display=${display.id};name=${display.name.replace(';', ',')};size=${display.width}x${display.height};weak=${choice.weak}\n$listing"
        } catch (error: Throwable) {
            val actual = if (error is InvocationTargetException && error.cause != null) error.cause!! else error
            val reason = when (actual) {
                is SecurityException -> "the shell user does not hold MONITOR_INPUT (or the system refused the monitor)"
                is NoSuchMethodException, is ClassNotFoundException, is NoSuchFieldException ->
                    "reflection failed: the hidden API changed in this Android version"
                is IllegalAccessError, is NoClassDefFoundError -> "hidden API blocked: ${actual.javaClass.simpleName}"
                else -> "unexpected failure"
            }
            stop()
            fail("${actual.javaClass.name}: ${actual.message.orEmpty().take(200)} -> $reason", listing)
        }
    }

    @Synchronized
    fun stop(): String {
        val wasActive = receiver != null || monitor != null
        try {
            receiver?.dispose()
        } catch (_: Throwable) {
        }
        try {
            monitor?.let { it.javaClass.getMethod("dispose").invoke(it) }
        } catch (_: Throwable) {
        }
        receiver = null
        monitor = null
        callback = null
        thread?.quitSafely()
        thread = null
        if (wasActive) Log.i(TAG, "monitor stopped after $total events")
        return if (wasActive) "OK" else "OK: not open"
    }

    @Synchronized
    fun info(): String = buildString {
        append(if (isActive) "monitor active on display ${chosen?.id}, $total events" else "monitor not active: $lastResult")
        lastDisplays.forEach { append('\n').append(it.describeForLog()) }
    }

    private fun fail(reason: String, listing: String): String {
        lastResult = reason
        Log.e(TAG, "monitor NOT started: $reason")
        return "ERROR:$reason\n$listing"
    }

    // ------------------------------------------------------------------ display

    /** I display: prima `dumpsys display` (vede anche i privati, con il proprietario), poi quelli che dà l'API, se mancano. */
    private fun listDisplays(): List<DisplayDesc> {
        val found = LinkedHashMap<Int, DisplayDesc>()
        rawDump = emptyList()
        try {
            val dump = runDumpsys()
            rawDump = DumpsysDisplays.rawLines(dump).ifEmpty { listOf("no displayId line in ${dump.length} chars") }
            DumpsysDisplays.parse(dump).forEach { found[it.id] = it }
        } catch (error: Throwable) {
            Log.w(TAG, "dumpsys display failed: ${error.javaClass.simpleName}: ${error.message.orEmpty().take(120)}")
        }
        try {
            for (display in displayManager().displays) {
                if (display.displayId in found) continue
                val size = android.graphics.Point().also { @Suppress("DEPRECATION") display.getRealSize(it) }
                found[display.displayId] = DisplayDesc(
                    display.displayId, display.name.orEmpty(), null, size.x, size.y, display.flags.toString(16), null, "api"
                )
            }
        } catch (error: Throwable) {
            Log.w(TAG, "DisplayManager.getDisplays failed: ${error.javaClass.simpleName}")
        }
        if (found.isEmpty()) Log.w(TAG, "no display found: dumpsys and the API gave nothing")
        return found.values.toList()
    }

    private fun runDumpsys(): String {
        val process = ProcessBuilder("/system/bin/dumpsys", "display").redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().use { reader ->
            val out = StringBuilder()
            val buffer = CharArray(8192)
            while (out.length < MAX_DUMP_CHARS) {
                val read = reader.read(buffer)
                if (read < 0) break
                out.append(buffer, 0, read)
            }
            out.toString()
        }
        process.destroy()
        return text
    }

    // ------------------------------------------------------------------ monitor

    /** InputManagerGlobal (Android 14+) o InputManager: monitorGestureInput; altrimenti il servizio IInputManager. */
    @SuppressLint("PrivateApi")
    private fun openMonitor(displayId: Int): Any {
        var first: Throwable? = null
        try {
            val owner = try {
                Class.forName("android.hardware.input.InputManagerGlobal")
            } catch (_: ClassNotFoundException) {
                Class.forName("android.hardware.input.InputManager")
            }
            val manager = owner.getMethod("getInstance").invoke(null)
            val method = owner.getMethod("monitorGestureInput", String::class.java, Int::class.javaPrimitiveType)
            return method.invoke(manager, MONITOR_NAME, displayId) ?: throw IllegalStateException("monitorGestureInput gave null")
        } catch (error: Throwable) {
            first = if (error is InvocationTargetException && error.cause != null) error.cause else error
            Log.w(TAG, "monitorGestureInput failed: ${first?.javaClass?.simpleName}: ${first?.message.orEmpty().take(160)}")
            // Il permesso mancante non si aggira con un altro percorso: stesso controllo nel servizio di sistema
            if (first is SecurityException) throw first
        }
        try {
            val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "input")
            val service = Class.forName("android.hardware.input.IInputManager\$Stub")
                .getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
            val method = service.javaClass.getMethod("monitorGestureInput", IBinder::class.java, String::class.java, Int::class.javaPrimitiveType)
            return method.invoke(service, android.os.Binder(), MONITOR_NAME, displayId) ?: throw IllegalStateException("monitorGestureInput gave null")
        } catch (error: Throwable) {
            val actual = if (error is InvocationTargetException && error.cause != null) error.cause!! else error
            Log.w(TAG, "IInputManager.monitorGestureInput failed: ${actual.javaClass.simpleName}: ${actual.message.orEmpty().take(160)}")
            throw first ?: actual
        }
    }

    private inner class Receiver(channel: InputChannel, looper: Looper) : InputEventReceiver(channel, looper) {
        override fun onInputEvent(event: InputEvent) {
            try {
                if (event is MotionEvent && (event.source and android.view.InputDevice.SOURCE_CLASS_POINTER) != 0) forward(event)
            } catch (error: Throwable) {
                Log.w(TAG, "event not forwarded: ${error.javaClass.simpleName}")
            } finally {
                // Mai "gestito": la sonda guarda e basta
                finishInputEvent(event, false)
            }
        }
    }

    // InputEvent.getDisplayId è nascosto
    private val displayIdMethod by lazy {
        try {
            InputEvent::class.java.getMethod("getDisplayId")
        } catch (_: Throwable) {
            null
        }
    }

    private fun displayOf(event: InputEvent): Int = try {
        displayIdMethod?.invoke(event) as? Int ?: chosen?.id ?: -1
    } catch (_: Throwable) {
        chosen?.id ?: -1
    }

    private fun forward(event: MotionEvent) {
        val target = callback ?: return
        val count = event.pointerCount.coerceAtMost(MAX_POINTERS)
        val x = FloatArray(count) { event.getX(it) }
        val y = FloatArray(count) { event.getY(it) }
        val pressure = FloatArray(count) { event.getPressure(it) }
        total++
        if (logged < MAX_LOGGED_EVENTS) {
            logged++
            val points = (0 until count).joinToString(";") { "${x[it].toInt()},${y[it].toInt()}" }
            Log.i(
                TAG,
                "event #$total ${ProbeEvent.actionName(event.actionMasked)} n=$count pts=$points p=${"%.2f".format(pressure[0])} " +
                    "src=0x${event.source.toString(16)} display=${displayOf(event)} t=${event.eventTime}"
            )
        }
        try {
            target.onEvent(
                event.actionMasked, event.actionIndex, count, x, y, pressure, event.source, displayOf(event), event.eventTime
            )
        } catch (error: RemoteException) {
            Log.w(TAG, "the app is gone: the monitor closes")
            Handler(Looper.getMainLooper()).post { stop() }
        }
    }

    companion object {
        private const val TAG = "WideTouch"
        private const val MONITOR_NAME = "carweb-wide-touch"
        const val MAX_LOGGED_EVENTS = 300
        private const val MAX_POINTERS = 10
        private const val MAX_DUMP_CHARS = 2_000_000
    }
}
