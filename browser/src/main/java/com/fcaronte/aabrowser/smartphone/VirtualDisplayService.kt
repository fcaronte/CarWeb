package com.fcaronte.aabrowser.smartphone

import com.fcaronte.aabrowser.BuildConfig
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.UiAutomation
import android.content.AttributionSource
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.ParcelFileDescriptor
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.Keep
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Servizio nel processo di Shizuku, con i diritti dell'utente shell (uid 2000): quelli di "adb shell" e la tecnica
 * di `scrcpy --new-display`. Qui non valgono i limiti delle API nascoste, che valgono solo per le app.
 *
 * Fa quattro cose per i display delle app del telefono (più display insieme: uno per ogni scheda o schermata):
 *  - crea display virtuali **fidati e pubblici** (ADD_TRUSTED_DISPLAY), su cui qualunque app può aprire le sue attività,
 *    con un gruppo di display proprio, "sempre sbloccato" e il suo focus dove Android lo permette;
 *  - ci avvia l'app e ne chiude i task;
 *  - ci inietta tocchi e tasti con il display giusto (INJECT_EVENTS), un evento alla volta, senza lanciare processi;
 *  - regola la tastiera del display (criterio IME) e tiene sveglio il telefono quando serve.
 *
 * La tecnica e le chiamate nascoste sono quelle di AnyAuto (GitMag, GPL-3.0), che le ha provate su Android 10-17;
 * il codice è riscritto per CarWeb. Il processo muore con quello dell'app (daemon spento) e con lui i display.
 */
class VirtualDisplayService @Keep constructor(base: Context?) : IVirtualDisplayService.Stub() {

    // Shizuku prova prima il costruttore con il Context, poi questo
    @Keep
    constructor() : this(null)

    internal val context: Context = ShellContext(base ?: systemContext())

    // Shizuku avviato con il root: il servizio nasce con uid 0, a cui com.android.shell non appartiene ("packageName must
    // match the calling uid"). Binder dà come chiamante l'utente del thread principale, e setuid su Android cambia solo il
    // thread che lo chiama: va fatto lì. In coda, così parte dopo che Shizuku ha ricevuto il servizio
    private val userReady = CountDownLatch(1)

    @Volatile
    private var userNote = "pending"

    init {
        Handler(Looper.getMainLooper()).post {
            userNote = dropRoot()
            userReady.countDown()
        }
    }

    @SuppressLint("DiscouragedPrivateApi")
    private fun dropRoot(): String {
        if (Process.myUid() != 0) return "uid ${Process.myUid()}"
        return try {
            val int = Int::class.javaPrimitiveType
            // Prima il gruppo: senza root non si potrebbe più cambiare
            Os::class.java.getMethod("setgid", int).invoke(null, SHELL_UID)
            Os::class.java.getMethod("setuid", int).invoke(null, SHELL_UID)
            "root->${Process.myUid()}"
        } catch (error: Throwable) {
            Log.w(TAG, "cannot leave root: ${describe(error)}")
            "root (${refusal(error)})"
        }
    }

    internal class Entry(
        val display: VirtualDisplay,
        var surface: Surface?,
        var width: Int,
        var height: Int,
        var dpi: Int,
        val flags: Int,
        val keyboardOnDisplay: Boolean
    )

    internal val entries = HashMap<Int, Entry>()
    private var displayManager: DisplayManager? = null

    // Evento di input: i metodi si cercano una volta sola
    private var inputManager: Any? = null
    private var injectMethod: Method? = null
    private var setDisplayIdMethod: Method? = null

    internal var a11yThread: HandlerThread? = null
    private val a11yLock = Any()
    private var phoneLock: PowerManager.WakeLock? = null
    private var phoneManager: PowerManager? = null

    override fun destroy() {
        try {
            touchMonitor.stop()
        } catch (_: Throwable) {
        }
        synchronized(this) { releaseAll() }
        System.exit(0)
    }

    // ------------------------------------------------------------------ display

    // Il prossimo display nasce con le decorazioni di sistema (la Home del telefono): lo chiede l'app prima di createDisplay
    private var nextDecorations = false

    @Synchronized
    override fun setNextDisplayHome(on: Boolean): String {
        nextDecorations = on
        return "OK"
    }

    @Synchronized
    @SuppressLint("WrongConstant") // i flag del display (anche quelli nascosti: TRUSTED, decorazioni) sono scelti qui
    override fun createDisplay(
        surface: Surface?, width: Int, height: Int, dpi: Int, keyboardOnDisplay: Boolean, secure: Boolean
    ): String {
        val decorations = nextDecorations
        nextDecorations = false
        if (width !in 1..MAX_SIDE || height !in 1..MAX_SIDE || dpi !in 60..1000) return "ERROR:invalid display size"
        userReady.await(2, TimeUnit.SECONDS)
        return try {
            val sdk = Build.VERSION.SDK_INT
            // Prima l'insieme completo, poi si tolgono un passo alla volta i flag nuovi o che chiedono permessi
            val sets = intArrayOf(
                if (sdk >= 34) BASE or TRUSTED or OWN_DISPLAY_GROUP or ALWAYS_UNLOCKED or TOUCH_FEEDBACK_DISABLED or OWN_FOCUS else -1,
                if (sdk >= 33) BASE or TRUSTED or OWN_DISPLAY_GROUP or ALWAYS_UNLOCKED or TOUCH_FEEDBACK_DISABLED else -1,
                BASE or TRUSTED,
                BASE
            )
            // Contenuti protetti (finestre FLAG_SECURE: banche, alcune app video): il display "sicuro" le disegna invece
            // di lasciarle nere, ma chiede CAPTURE_SECURE_VIDEO_OUTPUT. Prima con, poi senza se il sistema rifiuta
            val secureOptions = if (secure) intArrayOf(SECURE, 0) else intArrayOf(0)
            var failure: Exception? = null
            for (extra in secureOptions) {
                for (set in sets) {
                    if (set < 0) continue
                    // Con le decorazioni (Home) il flag è parte dell'insieme: se il sistema lo rifiuta non si ripiega, un display senza
                    // decorazioni manderebbe la Home sul telefono
                    val flags = set or extra or (if (decorations) SHOW_SYSTEM_DECORATIONS else 0)
                    try {
                        val virtualDisplay = displayManager().createVirtualDisplay(
                            "CarWebApps", width, height, dpi, surface?.takeIf { it.isValid }, flags
                        ) ?: continue
                        val id = virtualDisplay.display?.displayId ?: -1
                        if (id <= 0) {
                            virtualDisplay.release()
                            continue
                        }
                        entries[id] = Entry(virtualDisplay, surface, width, height, dpi, flags, keyboardOnDisplay)
                        val orientation = keepOrientation(id)
                        val keyboard = applyKeyboardPolicy(id, keyboardOnDisplay)
                        // Il display protetto si chiede sempre: concesso, o rifiutato dal sistema (si ripiega sul normale, in silenzio).
                        // Il motivo del rifiuto (classe e messaggio dell'eccezione: niente dati personali) va nel registro
                        val secureNote = when {
                            !secure -> "off"
                            extra != 0 -> "granted"
                            else -> "refused(${failure?.let { refusal(it) } ?: "unknown"})"
                        }
                        val details = "user=$userNote flags=0x${flags.toString(16)} decorations=${if (decorations) "on" else "off"} secure=$secureNote orientation=[$orientation] keyboard=$keyboard"
                        Log.i(TAG, "display $id ${width}x$height@$dpi $details")
                        // L'app mette i dettagli nel suo registro (questo processo non è nel registro che si condivide)
                        return "OK:$id;$details"
                    } catch (error: SecurityException) {
                        failure = error
                        Log.i(TAG, "flags 0x${flags.toString(16)} refused: $error")
                    } catch (error: IllegalArgumentException) {
                        failure = error
                        Log.i(TAG, "flags 0x${flags.toString(16)} refused: $error")
                    }
                }
            }
            "ERROR:${failure?.let(::describe) ?: "createVirtualDisplay returned null"} [$userNote]"
        } catch (error: Throwable) {
            Log.w(TAG, "createDisplay failed", error)
            "ERROR:${describe(error)}"
        }
    }

    @Synchronized
    override fun updateDisplay(displayId: Int, surface: Surface?, width: Int, height: Int, dpi: Int): String {
        val entry = entries[displayId] ?: return "ERROR:display $displayId is not open"
        if (width !in 1..MAX_SIDE || height !in 1..MAX_SIDE || dpi !in 60..1000) return "ERROR:invalid display size"
        return try {
            val old = entry.surface
            val next = surface?.takeIf { it.isValid }
            entry.display.setSurface(next)
            entry.surface = next
            // La copia di questo processo della superficie di prima: quella dell'app la rilascia l'app
            if (old != null && old !== next) old.release()
            if (width != entry.width || height != entry.height || dpi != entry.dpi) {
                entry.display.resize(width, height, dpi)
                entry.width = width
                entry.height = height
                entry.dpi = dpi
            }
            "OK"
        } catch (error: Throwable) {
            Log.w(TAG, "updateDisplay failed", error)
            "ERROR:${describe(error)}"
        }
    }

    @Synchronized
    override fun releaseDisplay(displayId: Int): String {
        val entry = entries.remove(displayId) ?: return "OK"
        return try {
            entry.display.release()
            entry.surface?.release()
            Log.i(TAG, "display $displayId released")
            "OK"
        } catch (error: Throwable) {
            Log.w(TAG, "releaseDisplay failed", error)
            "ERROR:${describe(error)}"
        }
    }

    private fun releaseAll() {
        keepPhoneAwake(false)
        for ((id, entry) in entries.toMap()) {
            runCatching { entry.display.release() }
            runCatching { entry.surface?.release() }
            Log.i(TAG, "display $id released (service closing)")
        }
        entries.clear()
        for (kind in captures.keys.toList()) stopCapture(kind)
    }

    // ------------------------------------------------------------------ avvio e chiusura delle app

    /**
     * Avvia l'attività sul display, o porta lì il suo task (verificato su Android 17). Con [displayId] 0 o meno
     * parte sullo schermo del telefono: serve anche per la schermata di attesa dell'app, che dalla shell non incontra
     * i limiti degli avvii dallo sfondo.
     */
    @Synchronized
    override fun launch(displayId: Int, component: ComponentName?): String {
        if (component == null) return "ERROR:no component"
        if (displayId > 0 && !entries.containsKey(displayId)) return "ERROR:display $displayId is not open"
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return startOn(displayId, intent, component.flattenToShortString())
    }

    override fun askApp(displayId: Int, packageName: String?, text: String?): String {
        if (packageName.isNullOrBlank() || text.isNullOrBlank()) return "ERROR:nothing to ask"
        if (!entries.containsKey(displayId)) return "ERROR:display $displayId is not open"
        val pm = context.packageManager
        // Solo le attività che l'app dichiara aperte a tutti: una non esportata si trova ma non parte (-91, «intent non risolto»)
        fun accepts(intent: Intent) = pm.queryIntentActivities(intent, 0).any { it.activityInfo?.exported == true }
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).setPackage(packageName)
        val search = Intent(Intent.ACTION_SEARCH).putExtra(android.app.SearchManager.QUERY, text).setPackage(packageName)
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        // Il controllo da solo diceva «no» anche per ChatGPT e Claude (registro del 21/12/2026: sempre «opened»): le attività
        // esportate si provano comunque, e se il sistema non le risolve (-91) si passa al modo dopo
        val sendOk = accepts(send)
        val searchOk = accepts(search)
        val attempts = buildList {
            add("sent" to send)
            add("search" to search)
            pm.getLaunchIntentForPackage(packageName)?.let { add("opened" to it) }
        }
        if (attempts.isEmpty()) return "ERROR:no launcher"
        val handlers = "handlers send=$sendOk search=$searchOk"
        // Se un modo parte con un errore si prova il successivo: alla fine l'app si apre almeno
        var last = ""
        var failures = ""
        for ((mode, intent) in attempts) {
            val reply = startOn(displayId, Intent(intent).addFlags(flags), "ask $mode")
            if (reply.startsWith("OK")) return "OK ($mode)" + if (failures.isEmpty()) "" else " after $failures [$handlers]"
            Log.w(TAG, "askApp: mode $mode failed: ${reply.take(80)}")
            // Il servizio ha il suo registro, che l'utente non manda: l'esito va nella risposta, che l'app scrive
            failures += (if (failures.isEmpty()) "" else "; ") + "$mode: ${reply.take(60)}"
            last = reply
        }
        return last
    }

    override fun openMapsLink(displayId: Int, link: String?): String {
        val target = link?.let { VirtualApps.navigationPackage(it) } ?: return "ERROR:not a navigation link"
        if (!entries.containsKey(displayId)) return "ERROR:display $displayId is not open"
        val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link))
            .setPackage(target)
            // CLEAR_TASK: con Maps già aperto il suo task veniva solo portato sul display e l'indirizzo si perdeva
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return startOn(displayId, intent, "maps link")
    }

    /**
     * Android Auto si disattiva o si riattiva con `pm` (la shell di Shizuku può): solo per il suo pacchetto e solo queste due
     * azioni, mai una riga di comando data dall'app. Non si disinstalla e non si toccano i suoi dati.
     */
    override fun headUnitServer(on: Boolean): String = headUnitServerImpl(on)

    override fun forceStopHeadUnitServer(): String = forceStopServerImpl()

    override fun allowAutoScreenShare(): String = try {
        var failure = ""
        for (op in arrayOf("PROJECT_MEDIA", "SYSTEM_ALERT_WINDOW")) {
            val process = ProcessBuilder("appops", "set", BuildConfig.APPLICATION_ID, op, "allow").redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }.trim().take(200)
            val code = process.waitFor()
            Log.i(TAG, "appops $op -> $code $output")
            if (code != 0) failure = "appops exit $code: $output"
        }
        if (failure.isEmpty()) "OK" else "ERROR:$failure"
    } catch (error: Throwable) {
        "ERROR:${error.javaClass.simpleName}: ${error.message}"
    }

    @Synchronized
    override fun setAndroidAutoSuspended(suspended: Boolean): String = try {
        val verb = if (suspended) "suspend" else "unsuspend"
        val process = ProcessBuilder("pm", verb, "--user", "0", ANDROID_AUTO).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim().take(200)
        val code = process.waitFor()
        Log.i(TAG, "pm $verb android auto -> $code $output")
        // pm può uscire con 0 senza aver cambiato niente: conta lo stato che dichiara
        if (code == 0 && output.contains("suspended state: $suspended")) "OK" else "ERROR:pm exit $code: $output"
    } catch (error: Throwable) {
        Log.w(TAG, "setAndroidAutoSuspended failed", error)
        "ERROR:${describe(error)}"
    }

    // Il processo di Shizuku per Android è «di sistema», e allora UsbAccessory accetta solo un lettore del seriale locale:
    // leggere l'accessorio dal servizio USB finiva in IllegalArgumentException (provato sul Samsung con il DHU,
    // 20/12/2026). Per il tempo della chiamata il processo si dichiara normale; riscrivendolo, il sistema ritrova il suo
    private fun <T> asOrdinaryProcess(block: () -> T): T {
        val type = Class.forName("android.app.ActivityThread")
        val thread = type.getMethod("currentActivityThread").invoke(null) ?: return block()
        val field = type.getDeclaredField("mSystemThread").apply { isAccessible = true }
        val was = field.getBoolean(thread)
        field.setBoolean(thread, false)
        return try {
            block()
        } finally {
            field.setBoolean(thread, was)
        }
    }

    // Come «Usa sempre questa app» della finestra USB (IUsbManager, permesso MANAGE_USB che la shell ha). Vale solo
    // l'accessorio collegato ora, ripreso dal sistema: uno costruito qui viene scartato con IllegalArgumentException (il
    // lettore del seriale deve essere il suo; provato sul Samsung, 19/12/2026). Per annullare non serve il cavo.
    // Chiesto da un utente Xiaomi dove Android Auto parte anche da sospeso
    @Synchronized
    override fun setUsbAccessoryDefault(set: Boolean): String {
        // Versione di prova: il passo a cui si è arrivati e lo stack intero finiscono nel registro (chiesto dall'utente Xiaomi)
        var stage = "usb service"
        var found = "not asked"
        return try {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "usb") as IBinder
        val usb = Class.forName("android.hardware.usb.IUsbManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
        val methods = usb.javaClass.methods
        var what = "defaults cleared"
        stage = "getCurrentAccessory"
        val accessory = if (set) asOrdinaryProcess {
            methods.first { it.name == "getCurrentAccessory" }.invoke(usb) as? android.hardware.usb.UsbAccessory
        } else null
        if (set) found = accessory?.let { "${it.manufacturer}/${it.model}/${it.version}" } ?: "none"
        stage = if (set) "setAccessoryPackage" else "clearDefaults"
        if (set && accessory == null) {
            "ERROR:$NO_CABLE"
        } else {
            if (accessory != null) {
                methods.first { it.name == "setAccessoryPackage" && it.parameterTypes.size == 3 }.invoke(usb, accessory, BuildConfig.APPLICATION_ID, 0)
                what = "${accessory.manufacturer}/${accessory.model}/${accessory.version}"
            } else {
                methods.first { it.name == "clearDefaults" && it.parameterTypes.size == 2 }.invoke(usb, BuildConfig.APPLICATION_ID, 0)
            }
            stage = "dumpsys"
            val process = ProcessBuilder("dumpsys", "usb").redirectErrorStream(true).start()
            val dump = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()
            val saved = dump.substringAfter("accessory_preferences=", "").substringBefore("USB Event").contains(BuildConfig.APPLICATION_ID)
            Log.i(TAG, "usb accessory default set=$set saved=$saved ($what)")
            if (saved != set) "ERROR:not saved ($what)" else "OK:saved=$saved $what"
        }
    } catch (error: Throwable) {
        Log.w(TAG, "setUsbAccessoryDefault failed", error)
        "ERROR:${describe(error)} at $stage (accessory: $found, sdk ${Build.VERSION.SDK_INT})\n${Log.getStackTraceString(error).take(3500)}"
    }
    }

    @Synchronized
    override fun replugUsb(): String = try {
        val process = ProcessBuilder("svc", "usb", "resetUsbGadget").redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim().take(200)
        val code = process.waitFor()
        Log.i(TAG, "svc usb resetUsbGadget -> $code $output")
        if (code == 0) "OK" else "ERROR:svc exit $code: $output"
    } catch (error: Throwable) {
        Log.w(TAG, "replugUsb failed", error)
        "ERROR:${describe(error)}"
    }

    @Synchronized
    override fun restartUsbFromAndroidAuto(): String = try {
        // Staccato (nohup, in background): è la sequenza provata a mano col DHU il 22/12/2026
        // Su Samsung (One UI) il reset da solo non fa niente: `sys.usb.state` resta «accessory,adb» (prova col DHU, 22/12/2026) e il cavo
        // non si riattacca; spegnere e riaccendere le funzioni USB invece funziona. Lo si fa solo se, 1 s dopo il reset, l'accessorio
        // c'è ancora (sul Xiaomi il reset basta e il passo in più rovinerebbe un collegamento già ripartito), senza guardare il produttore.
        val script = "nohup sh -c 'am force-stop $ANDROID_AUTO; sleep 1; svc usb resetUsbGadget; sleep 1; " +
            "case \"\$(getprop sys.usb.state)\" in *accessory*) sleep 2; svc usb setFunctions none; sleep 2; svc usb setFunctions;; esac' " +
            ">/dev/null 2>&1 &"
        ProcessBuilder("sh", "-c", script).redirectErrorStream(true).start()
        Log.i(TAG, "restartUsbFromAndroidAuto started")
        "OK"
    } catch (error: Throwable) {
        Log.w(TAG, "restartUsbFromAndroidAuto failed", error)
        "ERROR:${describe(error)}"
    }

    @Synchronized
    override fun setAndroidAutoEnabled(enabled: Boolean): String = try {
        val command = if (enabled) arrayOf("pm", "enable", "--user", "0", ANDROID_AUTO) else arrayOf("pm", "disable-user", "--user", "0", ANDROID_AUTO)
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim().take(200)
        val code = process.waitFor()
        Log.i(TAG, "pm ${command[1]} android auto -> $code $output")
        if (code == 0) "OK" else "ERROR:pm exit $code: $output"
    } catch (error: Throwable) {
        Log.w(TAG, "setAndroidAutoEnabled failed", error)
        "ERROR:${describe(error)}"
    }

    @Synchronized
    override fun connectBluetoothDevice(address: String): String = try {
        connectBluetoothDeviceImpl(address)
    } catch (error: Throwable) {
        Log.w(TAG, "connectBluetoothDevice failed", error)
        "ERROR:${describe(error)}"
    }

    // Solo il Wi-Fi: riavviando anche il Bluetooth quello dell'auto restava scollegato (provato dall'utente, 20/12/2026)
    @Synchronized
    override fun restartWifi(): String = try {
        fun wifi(state: String): String {
            val process = ProcessBuilder("cmd", "wifi", "set-wifi-enabled", state).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }.trim().take(200)
            val code = process.waitFor()
            Log.i(TAG, "wifi $state -> $code $output")
            return if (code == 0) "" else "cmd exit $code: $output"
        }
        val off = wifi("disabled")
        if (off.isNotEmpty()) "ERROR:$off" else {
            Thread.sleep(WIFI_OFF_MS)
            // Solo la prima riga (acceso o spento), senza nomi di reti: dice se il comando ha avuto effetto
            val state = ProcessBuilder("cmd", "wifi", "status").redirectErrorStream(true).start()
                .inputStream.bufferedReader().use { it.readLine() }.orEmpty().take(40)
            val on = wifi("enabled")
            if (on.isEmpty()) "OK:while off: $state" else "ERROR:$on"
        }
    } catch (error: Throwable) {
        Log.w(TAG, "restartWifi failed", error)
        "ERROR:${describe(error)}"
    }

    // Serve a presentare il telefono all'autoradio sul canale Bluetooth di AAP. L'indirizzo non va mai nel registro
    override fun bluetoothAddress(): String = try {
        fun read(vararg command: String): String {
            val process = ProcessBuilder(*command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()
            return output
        }
        val full = Regex("(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}")
        val secure = read("settings", "get", "secure", "bluetooth_address").trim()
        // Ripiego: dumpsys, che sulle versioni recenti maschera l'indirizzo (allora non corrisponde e si rinuncia)
        val address = secure.takeIf { full.matches(it) }
            ?: Regex("(?m)^\\s*address:\\s*(${full.pattern})\\s*$").find(read("dumpsys", "bluetooth_manager"))?.groupValues?.get(1)
        if (address != null && address != "00:00:00:00:00:00" && address != "02:00:00:00:00:00") "OK:$address"
        else "ERROR:not readable (settings gave ${secure.length} characters)"
    } catch (error: Throwable) {
        Log.w(TAG, "bluetoothAddress failed", error)
        "ERROR:${describe(error)}"
    }

    override fun playsWithoutFocus(packages: Array<out String>): String = try {
        fun read(vararg command: String): String {
            val process = ProcessBuilder(*command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            process.waitFor()
            return output
        }
        // «package:nome uid:10123»: l'uid si chiede al sistema, i nomi delle app non vanno nel registro
        val wanted = packages.toSet()
        val uidOf = HashMap<String, Int>()
        read("cmd", "package", "list", "packages", "-U").lineSequence().forEach { line ->
            val name = line.substringAfter("package:", "").substringBefore(' ')
            val uid = line.substringAfter("uid:", "").substringBefore(',').trim().toIntOrNull()
            if (name in wanted && uid != null) uidOf[name] = uid
        }
        val uids = uidOf.values.toSet()
        val dump = read("dumpsys", "audio")
        val withSession = AudioDump.sessionPackages(read("dumpsys", "media_session"), wanted)
        val sessionUids = withSession.mapNotNull { uidOf[it] }.toSet()
        // «OK:<senza focus>;card=<serve la scheda>;numeri»
        "OK:${AudioDump.playsWithoutFocus(dump, uids)};card=${AudioDump.cardNeeded(dump, uids, sessionUids)};" +
            "${AudioDump.describe(dump, uids)} sessions=${withSession.size}"
    } catch (error: Throwable) {
        Log.w(TAG, "playsWithoutFocus failed", error)
        "ERROR:${describe(error)}"
    }

    @Synchronized
    override fun allowNotificationListener(component: String): String = try {
        // Solo un servizio di Android Auto, mai una riga data dall'app. Niente shell: ProcessBuilder passa il nome com'è, e le classi
        // interne hanno un «$» nel nome (il primo controllo lo rifiutava: «component not allowed»)
        require(component.startsWith("$ANDROID_AUTO/") && component.none { it.isWhitespace() }) { "component not allowed" }
        val command = arrayOf("cmd", "notification", "allow_listener", component)
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim().take(200)
        val code = process.waitFor()
        Log.i(TAG, "allow_listener android auto -> $code $output")
        if (code == 0) "OK" else "ERROR:cmd exit $code: $output"
    } catch (error: Throwable) {
        Log.w(TAG, "allowNotificationListener failed", error)
        "ERROR:${describe(error)}"
    }

    // ------------------------------------------------------------------ audio

    internal class Capture(val policy: Any?, val audioManager: Any?, val record: android.media.AudioRecord, val thread: Thread, val running: java.util.concurrent.atomic.AtomicBoolean)

    internal val captures = HashMap<Int, Capture>()
    private val audioLooper by lazy { android.os.HandlerThread("carweb-audio-policy").apply { start() }.looper }

    /**
     * Politica audio come quella di Android Auto: regole sull'uso dell'audio (musica, giochi, video; la voce del navigatore a
     * parte) con instradamento «loopback» (non esce dall'altoparlante, torna come registrazione). Tutto per riflessione: sono
     * API di sistema, non dell'SDK pubblico. Con Shizuku la shell ha MODIFY_AUDIO_ROUTING.
     */
    @Synchronized
    override fun startAudioCapture(kind: Int, sampleRate: Int, channels: Int): ParcelFileDescriptor? {
        if (sampleRate !in 8000..192000 || channels !in 1..2) return null
        lastAudioError = ""
        stopCapture(kind)
        // Dentro una chiamata da un'altra app, checkCallingOrSelfPermission guarda i permessi di chi chiama (l'app, senza
        // MODIFY_AUDIO_ROUTING): createAudioRecordSink rispondeva null. Con l'identità della shell il controllo passa.
        val identity = android.os.Binder.clearCallingIdentity()
        fillShellAppInfo()
        var registeredPolicy: Any? = null
        var registeredManager: Any? = null
        return try {
            val context = systemContext()
            val format = android.media.AudioFormat.Builder()
                .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(if (channels == 2) android.media.AudioFormat.CHANNEL_OUT_STEREO else android.media.AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val usages = if (kind == 1) intArrayOf(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            else intArrayOf(android.media.AudioAttributes.USAGE_MEDIA, android.media.AudioAttributes.USAGE_GAME, android.media.AudioAttributes.USAGE_UNKNOWN)
            val ruleBuilderClass = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
            val ruleBuilder = ruleBuilderClass.getConstructor().newInstance()
            val addRule = ruleBuilderClass.getMethod("addRule", android.media.AudioAttributes::class.java, Int::class.javaPrimitiveType)
            for (usage in usages) {
                addRule.invoke(ruleBuilder, android.media.AudioAttributes.Builder().setUsage(usage).build(), RULE_MATCH_ATTRIBUTE_USAGE)
            }
            val rule = ruleBuilderClass.getMethod("build").invoke(ruleBuilder)
            val mixBuilderClass = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
            val mixBuilder = mixBuilderClass.getConstructor(Class.forName("android.media.audiopolicy.AudioMixingRule")).newInstance(rule)
            mixBuilderClass.getMethod("setFormat", android.media.AudioFormat::class.java).invoke(mixBuilder, format)
            mixBuilderClass.getMethod("setRouteFlags", Int::class.javaPrimitiveType).invoke(mixBuilder, ROUTE_FLAG_LOOP_BACK)
            val mix = mixBuilderClass.getMethod("build").invoke(mixBuilder)
            val policyBuilderClass = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
            val policyBuilder = policyBuilderClass.getConstructor(Context::class.java).newInstance(context)
            policyBuilderClass.getMethod("setLooper", android.os.Looper::class.java).invoke(policyBuilder, audioLooper)
            policyBuilderClass.getMethod("addMix", Class.forName("android.media.audiopolicy.AudioMix")).invoke(policyBuilder, mix)
            val policy = policyBuilderClass.getMethod("build").invoke(policyBuilder)!!
            val audioManager = context.getSystemService(android.media.AudioManager::class.java)
            val policyClass = Class.forName("android.media.audiopolicy.AudioPolicy")
            val registered = android.media.AudioManager::class.java.getMethod("registerAudioPolicy", policyClass).invoke(audioManager, policy) as Int
            registeredPolicy = policy
            registeredManager = audioManager
            if (registered != 0) {
                registeredPolicy = null
                Log.w(TAG, "registerAudioPolicy refused: $registered")
                lastAudioError = "registerAudioPolicy returned $registered"
                return null
            }
            val mixClass = Class.forName("android.media.audiopolicy.AudioMix")
            // Dove c'è (Android 12+) il registratore con la nostra attribuzione («la shell») e 160 ms di memoria invece dei ~60 della
            // politica (come AARE); altrimenti quello di sempre, che prende il pacchetto del processo (vedi fillShellAppInfo)
            val withBuilder = if (android.os.Build.VERSION.SDK_INT >= 31)
                runCatching { policyClass.getMethod("createAudioRecordSink", mixClass, android.media.AudioRecord.Builder::class.java) }.getOrNull()
            else null
            val record = (if (withBuilder != null) {
                withBuilder.invoke(
                    policy, mix,
                    android.media.AudioRecord.Builder().setContext(this@VirtualDisplayService.context)
                        .setBufferSizeInBytes((sampleRate * channels * 2 * 16 / 100).coerceAtLeast(4096))
                )
            } else policyClass.getMethod("createAudioRecordSink", mixClass).invoke(policy, mix)) as android.media.AudioRecord
            // Si parte qui: se il sistema rifiuta la registrazione si cade nel ripiego (e il motivo resta in lastAudioError)
            record.startRecording()
            val pipe = ParcelFileDescriptor.createPipe()
            val out = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
            val running = java.util.concurrent.atomic.AtomicBoolean(true)
            val chunk = ByteArray(sampleRate * channels * 2 / 50) // 20 ms
            val thread = Thread({
                try {
                    while (running.get()) {
                        val read = record.read(chunk, 0, chunk.size)
                        if (read <= 0) continue
                        out.write(chunk, 0, read)
                    }
                } catch (error: Throwable) {
                    Log.i(TAG, "audio capture ended: ${error.javaClass.simpleName}")
                } finally {
                    running.set(false)
                    runCatching { out.close() }
                    runCatching { record.stop() }
                }
            }, "carweb-audio-capture")
            captures[kind] = Capture(policy, audioManager, record, thread, running)
            thread.start()
            Log.i(TAG, "audio capture $kind started ${sampleRate}Hz x$channels")
            lastAudioError = "policy capture $kind started (appinfo=$appInfoFilled, ${if (withBuilder != null) "builder" else "plain"} record)"
            pipe[0]
        } catch (error: Throwable) {
            Log.w(TAG, "startAudioCapture failed", error)
            val chain = generateSequence<Throwable>(error) { it.cause ?: (it as? java.lang.reflect.InvocationTargetException)?.targetException }
                .take(4).joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message}" }
            lastAudioError = "$chain; appinfo=$appInfoFilled".take(500)
            // Una politica registrata e mai letta instrada l'audio delle app nel vuoto (e lo rallenta): si toglie sempre
            unregisterPolicy(registeredManager, registeredPolicy)
            // Seconda strada, come scrcpy: l'audio di tutto il sistema da REMOTE_SUBMIX, senza politica. Una sola lettura:
            // la voce del navigatore (kind 1) resta nel mix della musica
            if (kind == 0) startSubmixCapture(sampleRate, channels) else null
        } finally {
            android.os.Binder.restoreCallingIdentity(identity)
        }
    }

    @Volatile
    internal var lastAudioError = ""

    @Volatile
    internal var appInfoFilled = "no"

    override fun audioError(): String = lastAudioError

    override fun openVoiceNote(appPackage: String, sinceMs: Long): ParcelFileDescriptor? {
        // Prova (Impostazioni > Prova > Messaggio vocale finto): una registrazione di prova messa a mano in Download
        if (appPackage == "carweb.test") {
            val test = java.io.File("/sdcard/Download/voice_message_test.m4a")
            if (!test.isFile || test.length() == 0L) {
                lastAudioError = "test voice note missing: put voice_message_test.m4a in the Download folder of the phone"
                return null
            }
            return try {
                ParcelFileDescriptor.open(test, ParcelFileDescriptor.MODE_READ_ONLY)
            } catch (error: Exception) {
                lastAudioError = "test voice note not opened: ${error.javaClass.simpleName}"
                null
            }
        }
        if (appPackage != "com.whatsapp" && appPackage != "com.whatsapp.w4b") return null
        val business = appPackage.endsWith("w4b")
        val name = if (business) "WhatsApp Business" else "WhatsApp"
        val roots = listOf(
            "/sdcard/Android/media/$appPackage/$name/Media/$name Voice Notes",
            "/sdcard/$name/Media/$name Voice Notes",
        )
        var best: java.io.File? = null
        val diag = StringBuilder()
        for (root in roots) {
            val base = java.io.File(root)
            val weeks = base.listFiles()
            diag.append("[exists=${base.exists()} read=${base.canRead()} entries=${weeks?.size ?: -1}")
            var files = 0
            weeks?.forEach { week ->
                (if (week.isDirectory) week.listFiles() else arrayOf(week))?.forEach { file ->
                    files++
                    // [sinceMs] è l'ora del messaggio: vale il file più vicino a quell'ora (da 90 s prima a 10 minuti dopo, il vocale può
                    // scaricarsi più tardi della notifica), così ogni messaggio vocale della conversazione ha il suo
                    val delta = file.lastModified() - sinceMs
                    if (file.isFile && file.length() > 0 && delta >= -90_000L && delta <= 600_000L &&
                        (best == null || Math.abs(delta) < Math.abs(best!!.lastModified() - sinceMs))
                    ) best = file
                }
            }
            diag.append(" files=$files] ")
        }
        val file = best
        if (file == null) {
            lastAudioError = "voice note not found $diag"
            return null
        }
        return try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (error: Exception) {
            lastAudioError = "voice note not opened: ${error.javaClass.simpleName} $diag"
            null
        }
    }

    @Synchronized
    override fun stopAudioCapture(kind: Int): String {
        stopCapture(kind)
        return "OK"
    }

    /** La schermata Home (il launcher del telefono) sul display: solo se è nato con le decorazioni di sistema. */
    @Synchronized
    override fun launchHome(displayId: Int): String {
        val entry = entries[displayId] ?: return "ERROR:display $displayId is not open"
        if (entry.flags and SHOW_SYSTEM_DECORATIONS == 0) return "ERROR:display without system decorations"
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return startOn(displayId, intent, "home")
    }

    private fun startOn(displayId: Int, intent: Intent, what: String): String {
        val options: Bundle = ActivityOptions.makeBasic().apply {
            // Anche 0 (il telefono) va detto: senza, la schermata di attesa partiva sul display con il focus, cioè quello dell'auto
            // dove si stava toccando (nel registro la sua finestra era 764x440, come lo schermo virtuale), e l'auto diventava nera
            if (displayId >= 0) launchDisplayId = displayId
        }.toBundle()
        return try {
            val service = activityTaskService()
            for (method in service.javaClass.methods) {
                if (method.name != "startActivity") continue
                val p = method.parameterTypes
                val args: Array<Any?> = when {
                    // API 30+: (caller, callingPackage, callingFeatureId, intent, resolvedType, resultTo, resultWho,
                    //           requestCode, flags, profilerInfo, options)
                    p.size == 11 && p[3] == Intent::class.java ->
                        arrayOf(null, SHELL, null, intent, intent.type, null, null, 0, 0, null, options)
                    // API 29: lo stesso senza callingFeatureId
                    p.size == 10 && p[2] == Intent::class.java ->
                        arrayOf(null, SHELL, intent, intent.type, null, null, 0, 0, null, options)
                    else -> continue
                }
                // Il tipo va dato a parte: senza, un ACTION_SEND text/plain non trova nessuna attività (-91, registro del 21/12/2026)
                // 0 avviata; 1, 2 e 3 portata davanti o consegnata all'istanza in cima
                val result = method.invoke(service, *args) as Int
                // Il codice resta nella risposta, così si vede nel log dell'app (quello del servizio non si esporta)
                return if (result >= 0) "OK (start $result)" else "ERROR:start $what: $result"
            }
            "ERROR:no usable startActivity on ${service.javaClass.name}"
        } catch (error: Throwable) {
            Log.w(TAG, "launch failed", error)
            "ERROR:${describe(error)}"
        }
    }

    /**
     * Toglie tutti i task del display, come uno scorrimento nelle recenti (removeTask, l'utente shell ha REMOVE_TASKS).
     * I task si trovano con getTasks, i cui parametri sono cambiati: (max) su 10, (max, soloVisibili, extra) su 12,
     * più il display su 13+.
     */
    @Synchronized
    override fun closeApp(displayId: Int): String {
        if (!entries.containsKey(displayId)) return "none"
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "ERROR:needs Android 10"
        return try {
            val (service, tasks) = runningTasks(displayId)
            val remove = service.javaClass.getMethod("removeTask", Int::class.javaPrimitiveType)
            var removed = 0
            for ((info, display) in tasks) {
                if (display != displayId) continue
                if (remove.invoke(service, info.taskId) as Boolean) removed++
            }
            if (removed > 0) "ok" else "none"
        } catch (error: Throwable) {
            Log.w(TAG, "closeApp failed", error)
            "ERROR:${describe(error)}"
        }
    }

    @Synchronized
    override fun movedToPhone(displayId: Int, packageName: String?): Boolean {
        if (!entries.containsKey(displayId) || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        return try {
            val tasks = runningTasks(-1).second
            tasks.none { it.second == displayId } && tasks.any { (info, display) ->
                display == Display.DEFAULT_DISPLAY &&
                        (info.baseActivity ?: info.baseIntent.component)?.packageName == packageName
            }
        } catch (error: Throwable) {
            Log.w(TAG, "movedToPhone failed", error)
            false
        }
    }

    /** I task aperti con il loro display, e il servizio da cui toglierli. [filter]: solo quel display (Android 13+), -1 tutti. */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun runningTasks(filter: Int): Pair<Any, List<Pair<android.app.TaskInfo, Int>>> {
        val service = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
        val method = service.javaClass.methods.firstOrNull { it.name == "getTasks" } ?: error("no usable getTasks")
        val p = method.parameterTypes
        val args = arrayOfNulls<Any>(p.size)
        for (i in p.indices) {
            when (p[i]) {
                Int::class.javaPrimitiveType -> args[i] = if (i == 0) 100 else filter
                Boolean::class.javaPrimitiveType -> args[i] = false
            }
        }
        val tasks = method.invoke(service, *args) as? List<*> ?: error("no usable getTasks")
        val displayField = android.app.TaskInfo::class.java.getField("displayId")
        return service to tasks.filterIsInstance<android.app.TaskInfo>().map { it to displayField.getInt(it) }
    }

    // ------------------------------------------------------------------ input

    override fun touch(displayId: Int, event: MotionEvent?) {
        if (event == null) return
        try {
            if (displayId >= 0) inject(event, displayId)
        } finally {
            event.recycle()
        }
    }

    override fun key(displayId: Int, keyCode: Int) {
        if (displayId < 0) return
        val now = SystemClock.uptimeMillis()
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            inject(
                KeyEvent(now, now, action, keyCode, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD),
                displayId
            )
        }
    }

    @SuppressLint("PrivateApi")
    internal fun inject(event: InputEvent, displayId: Int) {
        try {
            if (injectMethod == null) {
                // injectInputEvent sta in InputManagerGlobal da Android 14, prima in InputManager
                val owner = try {
                    Class.forName("android.hardware.input.InputManagerGlobal")
                } catch (_: ClassNotFoundException) {
                    Class.forName("android.hardware.input.InputManager")
                }
                inputManager = owner.getMethod("getInstance").invoke(null)
                injectMethod = owner.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
                setDisplayIdMethod = InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
            }
            setDisplayIdMethod!!.invoke(event, displayId)
            injectMethod!!.invoke(inputManager, event, 0) // INJECT_INPUT_EVENT_MODE_ASYNC
        } catch (error: Throwable) {
            Log.w(TAG, "input injection failed: ${describe(error)}")
        }
    }

    // ------------------------------------------------------------------ orientamento e tastiera

    /** IWindowManager dal ServiceManager: WindowManagerGlobal su Android 17 vuole una memoria condivisa che qui non c'è. */
    @SuppressLint("PrivateApi")
    internal fun windowManager(): Any {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, Context.WINDOW_SERVICE)
        return Class.forName("android.view.IWindowManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
    }

    /**
     * Il tasto della tastiera. Lo stato si legge con l'accessibilità (un UiAutomation come quello di `uiautomator`, che
     * l'utente shell può collegare), solo per questa pressione: tastiera aperta → Indietro la chiude; campo di testo con
     * il focus → un tocco sul campo, come un dito, la apre. Le pagine web costruiscono l'albero di accessibilità a
     * richiesta: si riprova per poco.
     */
    override fun toggleKeyboard(displayId: Int): String {
        val onDisplay: Boolean
        synchronized(this) {
            val entry = entries[displayId] ?: return "error: no display"
            onDisplay = entry.keyboardOnDisplay
        }
        if (Build.VERSION.SDK_INT < 30) return "old android" // getWindowsOnAllDisplays
        synchronized(a11yLock) {
            var automation: UiAutomation? = null
            return try {
                automation = connectAutomation()
                var shown = false
                var field: AccessibilityNodeInfo? = null
                for (attempt in 0 until 4) {
                    if (attempt > 0) SystemClock.sleep(200)
                    val all = automation.getWindowsOnAllDisplays()
                    shown = hasKeyboard(all.get(displayId)) || (!onDisplay && hasKeyboard(all.get(Display.DEFAULT_DISPLAY)))
                    if (shown) break
                    field = focusedField(all.get(displayId))
                    if (field != null) break
                }
                when {
                    shown -> {
                        key(displayId, KeyEvent.KEYCODE_BACK)
                        "hidden"
                    }
                    field == null -> "no field"
                    else -> {
                        val bounds = Rect()
                        field.getBoundsInScreen(bounds)
                        tap(displayId, bounds.centerX(), bounds.centerY())
                        "shown"
                    }
                }
            } catch (error: Throwable) {
                Log.w(TAG, "toggleKeyboard failed", error)
                "error: ${describe(error)}"
            } finally {
                disconnectAutomation(automation)
            }
        }
    }

    /** 1 = il display divide il gruppo del telefono (se il telefono dorme il display si ferma), 0 = ha il suo, -1 = non si sa. */
    @Synchronized
    override fun phoneGroup(displayId: Int): Int {
        if (!entries.containsKey(displayId) || Build.VERSION.SDK_INT < 31) return -1
        return try {
            val global = Class.forName("android.hardware.display.DisplayManagerGlobal").getMethod("getInstance").invoke(null)!!
            val info = global.javaClass.getMethod("getDisplayInfo", Int::class.javaPrimitiveType)
            val mine = info.invoke(global, displayId) ?: return -1
            val phone = info.invoke(global, Display.DEFAULT_DISPLAY) ?: return -1
            val group = mine.javaClass.getField("displayGroupId")
            if (group.getInt(mine) != group.getInt(phone)) 0 else 1
        } catch (error: Throwable) {
            Log.i(TAG, "display group unknown: ${describe(error)}")
            -1
        }
    }

    /**
     * Blocco dello schermo preso dalla shell: tiene il telefono sveglio e, a ogni richiesta, lo riaccende (anche dal blocco
     * schermo). Il blocco chiaro, non quello "dim": con quello il sistema abbassa la luce prima di spegnere.
     */
    @Synchronized
    override fun keepPhoneAwake(on: Boolean): String = try {
        val pm = powerManager()
        if (on) {
            acquirePhoneLock(pm)
            "OK held interactive=${pm.isInteractive}"
        } else {
            phoneLock?.takeIf { it.isHeld }?.release()
            "OK released"
        }
    } catch (error: Throwable) {
        Log.w(TAG, "keepPhoneAwake($on) failed: ${describe(error)}")
        "ERROR:${describe(error)}"
    }

    /**
     * Riaccende il telefono spento dal tasto di blocco (o dal timeout): il tasto vince sul blocco dello schermo, quindi si
     * prende di nuovo il blocco (ACQUIRE_CAUSES_WAKEUP) e, se lo schermo è ancora spento, si chiama PowerManager.wakeUp.
     * L'app lo chiede quando sente lo schermo spegnersi e a ogni tocco sull'auto (come AnyAuto, che riaccende così).
     */
    @Synchronized
    override fun wakePhone(): String = try {
        val pm = powerManager()
        val was = pm.isInteractive
        acquirePhoneLock(pm)
        if (!pm.isInteractive) wakeUp(pm)
        "OK interactive=${pm.isInteractive} was=$was"
    } catch (error: Throwable) {
        Log.w(TAG, "wakePhone failed: ${describe(error)}")
        "ERROR:${describe(error)}"
    }

    // PowerManager con i diritti della shell: le chiamate risultano di com.android.shell
    private fun powerManager(): PowerManager =
        phoneManager ?: context.createPackageContext(SHELL, 0).getSystemService(PowerManager::class.java)
            .also { phoneManager = it }

    /** Il blocco dello schermo preso di nuovo: con ACQUIRE_CAUSES_WAKEUP riaccende lo schermo (se è già acceso non fa altro). */
    @Suppress("DEPRECATION")
    private fun acquirePhoneLock(pm: PowerManager) {
        val lock = phoneLock ?: pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "CarWeb:virtual-apps"
        ).apply { setReferenceCounted(false) }.also { phoneLock = it }
        if (lock.isHeld) lock.release()
        lock.acquire()
    }

    /** PowerManager.wakeUp (nascosto, vuole DEVICE_POWER, che la shell ha): (tempo, motivo, dettagli) o, prima, (tempo). */
    private fun wakeUp(pm: PowerManager) {
        val long = Long::class.javaPrimitiveType
        try {
            pm.javaClass.getMethod("wakeUp", long, Int::class.javaPrimitiveType, String::class.java)
                .invoke(pm, SystemClock.uptimeMillis(), 0, "CarWeb")
        } catch (_: NoSuchMethodException) {
            pm.javaClass.getMethod("wakeUp", long).invoke(pm, SystemClock.uptimeMillis())
        }
    }

    // ------------------------------------------------------------------ sonda dei tocchi della Wide

    private val touchMonitor by lazy { WideTouchMonitor { displayManager() } }

    // Non sincronizzati con i display: la sonda ha il suo stato e il suo thread
    override fun startTouchMonitor(callback: IWideTouchCallback?, displayId: Int): String = try {
        touchMonitor.start(callback, displayId)
    } catch (error: Throwable) {
        Log.e("WideTouch", "start failed", error)
        "ERROR:${describe(error)}"
    }

    override fun stopTouchMonitor(): String = try {
        touchMonitor.stop()
    } catch (error: Throwable) {
        "ERROR:${describe(error)}"
    }

    override fun touchMonitorInfo(): String = try {
        touchMonitor.info()
    } catch (error: Throwable) {
        "ERROR:${describe(error)}"
    }

    @Synchronized
    override fun info(): String =
        "Android ${Build.VERSION.SDK_INT}, uid ${Process.myUid()}, displays ${entries.entries.joinToString { "${it.key}:${it.value.width}x${it.value.height}" }}"

    // ------------------------------------------------------------------ aiuti

    @SuppressLint("DiscouragedPrivateApi")
    private fun displayManager(): DisplayManager {
        displayManager?.let { return it }
        // DisplayManager(Context) è nascosto; con il contesto shell le chiamate arrivano da com.android.shell
        val constructor = DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
        constructor.isAccessible = true
        return constructor.newInstance(context).also { displayManager = it }
    }

    @SuppressLint("PrivateApi")
    private fun activityTaskService(): Any =
        if (Build.VERSION.SDK_INT >= 29) {
            Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
        } else {
            ActivityManager::class.java.getMethod("getService").invoke(null)!!
        }

    internal fun describe(error: Throwable): String {
        val actual = if (error is InvocationTargetException && error.cause != null) error.cause!! else error
        return "${actual.javaClass.simpleName}: ${actual.message.orEmpty()}"
    }

    /** Il motivo per cui il sistema ha rifiutato il display protetto, in una riga per il registro (senza ';' e parentesi). */
    private fun refusal(error: Throwable): String =
        describe(error).replace(Regex("[;()\n]"), " ").take(160)

    /** Le chiamate ai servizi di sistema risultano di com.android.shell, il pacchetto dell'uid 2000. */
    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName(): String = SHELL
        override fun getOpPackageName(): String = SHELL

        @SuppressLint("NewApi")
        override fun getAttributionSource(): AttributionSource =
            AttributionSource.Builder(SHELL_UID).setPackageName(SHELL).build()

        override fun getApplicationContext(): Context = this
    }

    companion object {
        const val TAG = "CarWebDisplayService"
        private const val SHELL = "com.android.shell"
        const val SHELL_UID = 2000
        private const val WIFI_OFF_MS = 1_000L
        internal const val NO_CABLE = "no usb accessory"
        private const val ANDROID_AUTO = "com.google.android.projection.gearhead"
        private const val MAX_SIDE = 8192

        // DisplayManager.VIRTUAL_DISPLAY_FLAG_* (oltre ai primi tre sono nascosti)
        private const val PUBLIC = 1
        private const val PRESENTATION = 1 shl 1
        private const val OWN_CONTENT_ONLY = 1 shl 3
        private const val SUPPORTS_TOUCH = 1 shl 6
        const val TRUSTED = 1 shl 10
        private const val OWN_DISPLAY_GROUP = 1 shl 11
        private const val ALWAYS_UNLOCKED = 1 shl 12
        private const val SHOW_SYSTEM_DECORATIONS = 1 shl 9

        // AudioMixingRule.RULE_MATCH_ATTRIBUTE_USAGE e AudioMix.ROUTE_FLAG_LOOP_BACK (API di sistema)
        private const val RULE_MATCH_ATTRIBUTE_USAGE = 1
        private const val ROUTE_FLAG_LOOP_BACK = 2
        private const val TOUCH_FEEDBACK_DISABLED = 1 shl 13
        private const val OWN_FOCUS = 1 shl 14
        private const val SECURE = 1 shl 2
        private const val BASE = PUBLIC or PRESENTATION or OWN_CONTENT_ONLY or SUPPORTS_TOUCH

        @SuppressLint("PrivateApi")
        fun systemContext(): Context {
            val threadClass = Class.forName("android.app.ActivityThread")
            val thread = threadClass.getMethod("currentActivityThread").invoke(null)
                ?: threadClass.getMethod("systemMain").invoke(null)
            return threadClass.getMethod("getSystemContext").invoke(thread) as Context
        }
    }
}
