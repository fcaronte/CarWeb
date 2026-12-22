package com.fcaronte.aabrowser.smartphone

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import rikka.shizuku.Shizuku
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Lato app del servizio di Shizuku ([VirtualDisplayService]): un'unica connessione per tutta l'app (Main sul telefono,
 * Main in auto, Wide), che resta agganciata finché vive il processo (Shizuku ferma il servizio quando muore).
 *
 * Tutte le chiamate partono da un solo thread, in ordine: i tocchi arrivano al display nell'ordine in cui sono stati
 * fatti. Non si aspetta mai sul thread dell'interfaccia: i risultati tornano sul thread principale.
 */
object ShizukuAppBridge {
    private const val TAG = "ShizukuAppBridge"

    // Da alzare a ogni modifica di VirtualDisplayService: Shizuku altrimenti riusa il processo di prima con il codice vecchio
    private const val SERVICE_VERSION = 43
    private const val CONNECT_TIMEOUT_SECONDS = 20L

    private val thread = HandlerThread("carweb-virtual-apps").apply { start() }
    private val io = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()

    @Volatile
    private var remote: IVirtualDisplayService? = null
    private var connection: ServiceConnection? = null
    private var userServiceArgs: Shizuku.UserServiceArgs? = null
    private var connectionFuture: CompletableFuture<IVirtualDisplayService>? = null

    /** true quando il servizio è collegato: i tocchi servono solo allora. */
    val isConnected: Boolean get() = remote?.asBinder()?.isBinderAlive == true

    fun createDisplay(
        context: Context, surface: Surface?, width: Int, height: Int, dpi: Int, keyboardOnDisplay: Boolean, secure: Boolean,
        decorations: Boolean = false,
        onResult: (displayId: Int, message: String) -> Unit
    ) {
        run(context.applicationContext, onFailure = { main.post { onResult(-1, it) } }) { service ->
            if (decorations) service.setNextDisplayHome(true)
            val reply = service.createDisplay(surface, width, height, dpi, keyboardOnDisplay, secure)
            // "OK:<id>;<dettagli>": i dettagli (flag, orientamento, tastiera) vanno nel registro, che si condivide dall'app
            val id = if (reply.startsWith("OK:")) reply.removePrefix("OK:").substringBefore(';').toIntOrNull() ?: -1 else -1
            Log.i(TAG, "createDisplay ${width}x$height@$dpi secure=$secure -> ${reply.take(400)}")
            // Aperto: i dettagli del servizio (flag, protetto sì o no, orientamento, tastiera); fallito: il motivo
            main.post { onResult(id, if (id > 0) reply.substringAfter(';', "") else reply.removePrefix("ERROR:")) }
        }
    }

    fun updateDisplay(
        context: Context, displayId: Int, surface: Surface?, width: Int, height: Int, dpi: Int,
        onResult: ((Boolean, String) -> Unit)? = null
    ) {
        run(context.applicationContext, onFailure = { message -> onResult?.let { main.post { it(false, message) } } }) { service ->
            val reply = service.updateDisplay(displayId, surface, width, height, dpi)
            Log.i(TAG, "updateDisplay display=$displayId surface=${surface != null} ${width}x$height -> $reply")
            onResult?.let { callback -> main.post { callback(reply.startsWith("OK"), reply.removePrefix("ERROR:")) } }
        }
    }

    fun releaseDisplay(context: Context, displayId: Int) {
        if (displayId <= 0) return
        run(context.applicationContext, onFailure = {}) { service ->
            val reply = service.releaseDisplay(displayId)
            if (!reply.startsWith("OK")) Log.w(TAG, "releaseDisplay: $reply")
        }
    }

    /** Avvia l'app sul display (o ci porta il suo task). Con [displayId] 0 sullo schermo del telefono. */
    fun launch(context: Context, displayId: Int, component: ComponentName, onResult: ((Boolean, String) -> Unit)? = null) {
        run(context.applicationContext, onFailure = { message -> onResult?.let { main.post { it(false, message) } } }) { service ->
            val reply = service.launch(displayId, component)
            Log.i(TAG, "launch display=$displayId -> ${reply.take(160)}")
            onResult?.let { callback -> main.post { callback(reply.startsWith("OK"), reply.removePrefix("ERROR:")) } }
        }
    }

    /** «Chiedi a <app> …»: avvia l'app sul display con la domanda (testo condiviso o ricerca, se l'app li accetta). */
    fun askApp(context: Context, displayId: Int, packageName: String, text: String, onResult: (Boolean, String) -> Unit) {
        run(context.applicationContext, onFailure = { message -> main.post { onResult(false, message) } }) { service ->
            val reply = service.askApp(displayId, packageName, text)
            // Il modo scelto (testo condiviso, ricerca o solo aperta) nel registro, senza la domanda né il pacchetto
            Log.i(TAG, "askApp display=$displayId -> ${reply.take(80)}")
            main.post { onResult(reply.startsWith("OK"), reply.removePrefix("ERROR:")) }
        }
    }

    fun openMapsLink(context: Context, displayId: Int, link: String, onResult: (Boolean, String) -> Unit) {
        run(context.applicationContext, onFailure = { message -> main.post { onResult(false, message) } }) { service ->
            val reply = service.openMapsLink(displayId, link)
            Log.i(TAG, "openMapsLink display=$displayId -> ${reply.take(160)}")
            main.post { onResult(reply.startsWith("OK"), reply.removePrefix("ERROR:")) }
        }
    }

    /** La schermata Home (il launcher) sul display, che deve essere nato con le decorazioni di sistema. */
    fun launchHome(context: Context, displayId: Int, onResult: ((Boolean, String) -> Unit)? = null) {
        run(context.applicationContext, onFailure = { message -> onResult?.let { main.post { it(false, message) } } }) { service ->
            val reply = service.launchHome(displayId)
            Log.i(TAG, "launchHome display=$displayId -> ${reply.take(160)}")
            onResult?.let { callback -> main.post { callback(reply.startsWith("OK"), reply.removePrefix("ERROR:")) } }
        }
    }

    /** L'app del display è finita sul telefono? Se il servizio non risponde, no. */
    fun movedToPhone(context: Context, displayId: Int, packageName: String, onResult: (Boolean) -> Unit) {
        run(context.applicationContext, onFailure = { main.post { onResult(false) } }) { service ->
            val moved = service.movedToPhone(displayId, packageName)
            main.post { onResult(moved) }
        }
    }

    /** Accende o spegne il server dell'head unit di Android Auto (con Shizuku, sul telefono, senza mostrare niente). */
    fun setHeadUnitServer(context: Context, on: Boolean, onResult: (Boolean, String) -> Unit) {
        run(context.applicationContext, onFailure = { message -> main.post { onResult(false, message) } }) { service ->
            val reply = service.headUnitServer(on)
            Log.i(TAG, "headUnitServer($on) -> ${reply.take(200)}")
            main.post { onResult(reply.startsWith("OK"), reply.substringAfter(':')) }
        }
    }

    /** Ferma il server chiudendo Android Auto (con Shizuku): immediato, chiude anche una sessione vera. Per l'uscita da CarWeb. */
    fun forceStopHeadUnitServer(context: Context, onResult: (Boolean, String) -> Unit) {
        run(context.applicationContext, onFailure = { message -> main.post { onResult(false, message) } }) { service ->
            val reply = service.forceStopHeadUnitServer()
            Log.i(TAG, "forceStopHeadUnitServer -> ${reply.take(200)}")
            main.post { onResult(reply.startsWith("OK"), reply.substringAfter(':')) }
        }
    }

    /** I permessi per la modalità diretta senza Shizuku (vedi AutoScreenShare). */
    fun allowAutoScreenShare(context: Context, onResult: (Boolean, String) -> Unit) {
        run(context.applicationContext, onFailure = { message -> main.post { onResult(false, message) } }) { service ->
            val reply = service.allowAutoScreenShare()
            Log.i(TAG, "allowAutoScreenShare -> ${reply.take(200)}")
            main.post { onResult(reply.startsWith("OK"), reply.removePrefix("ERROR:")) }
        }
    }

    fun setAndroidAutoSuspended(context: Context, suspended: Boolean, onResult: (Boolean, String) -> Unit) {
        run(context.applicationContext, onFailure = { message -> main.post { onResult(false, message) } }) { service ->
            val reply = service.setAndroidAutoSuspended(suspended)
            Log.i(TAG, "setAndroidAutoSuspended($suspended) -> ${reply.take(160)}")
            main.post { onResult(reply.startsWith("OK"), reply.removePrefix("ERROR:")) }
        }
    }

    /** CarWeb predefinita (o no) per il cavo USB dell'auto. Il risultato torna sul thread principale. */
    fun setUsbAccessoryDefault(context: Context, set: Boolean, onResult: (Boolean, String) -> Unit) {
        run(context.applicationContext, onFailure = { message -> main.post { onResult(false, message) } }) { service ->
            val reply = service.setUsbAccessoryDefault(set)
            com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "usb accessory default($set, test 4) -> ${reply.take(4000).trim().replace("\n", " | ")}")
            main.post { onResult(reply.startsWith("OK"), reply.removePrefix("ERROR:").substringBefore('\n')) }
        }
    }

    /** Simula lo stacca e attacca del cavo USB (con Shizuku). Il risultato torna sul thread principale. */
    fun replugUsb(context: Context, onResult: (Boolean, String) -> Unit) {
        run(context.applicationContext, onFailure = { message -> main.post { onResult(false, message) } }) { service ->
            val reply = service.replugUsb()
            com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "usb replug -> ${reply.take(200)}")
            main.post { onResult(reply.startsWith("OK"), reply.removePrefix("ERROR:")) }
        }
    }

    /** Chiude Android Auto e simula lo stacca e attacca del cavo, in un processo staccato (con Shizuku). */
    fun restartUsbFromAndroidAuto(context: Context, onResult: (Boolean, String) -> Unit) {
        run(context.applicationContext, onFailure = { message -> main.post { onResult(false, message) } }) { service ->
            val reply = service.restartUsbFromAndroidAuto()
            com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "usb restart from Android Auto -> ${reply.take(200)}")
            main.post { onResult(reply.startsWith("OK"), reply.removePrefix("ERROR:")) }
        }
    }

    /** Disattiva o riattiva Android Auto (con Shizuku). Il risultato torna sul thread principale. */
    fun setAndroidAutoEnabled(context: Context, enabled: Boolean, onResult: (Boolean, String) -> Unit) {
        run(context.applicationContext, onFailure = { message -> main.post { onResult(false, message) } }) { service ->
            val reply = service.setAndroidAutoEnabled(enabled)
            Log.i(TAG, "setAndroidAutoEnabled($enabled) -> ${reply.take(160)}")
            main.post { onResult(reply.startsWith("OK"), reply.removePrefix("ERROR:")) }
        }
    }

    /**
     * Riconnette vivavoce e musica di un dispositivo Bluetooth già accoppiato (con Shizuku): usato dopo che la
     * modalità diretta libera il Bluetooth dell'autoradio aftermarket, per ridare subito le chiamate al Bluetooth
     * vero dell'auto scelto nelle Impostazioni.
     */
    fun connectBluetoothDevice(context: Context, address: String, onResult: (Boolean, String) -> Unit) {
        run(context.applicationContext, onFailure = { message -> main.post { onResult(false, message) } }) { service ->
            val reply = service.connectBluetoothDevice(address)
            Log.i(TAG, "connectBluetoothDevice -> ${reply.take(160)}")
            main.post { onResult(reply.startsWith("OK"), reply.removePrefix("ERROR:")) }
        }
    }

    /** Spegne e riaccende il Wi-Fi (con Shizuku). Il risultato torna sul thread principale. */
    fun restartWifi(context: Context, onResult: (Boolean, String) -> Unit) {
        run(context.applicationContext, onFailure = { message -> main.post { onResult(false, message) } }) { service ->
            val reply = service.restartWifi()
            main.post { onResult(reply.startsWith("OK"), reply.removePrefix("ERROR:")) }
        }
    }

    /** L'indirizzo Bluetooth del telefono (con Shizuku), o null. Il risultato torna sul thread principale. */
    fun bluetoothAddress(context: Context, onResult: (String?) -> Unit) {
        run(context.applicationContext, onFailure = { message -> Log.i(TAG, "bluetoothAddress: $message"); main.post { onResult(null) } }) { service ->
            val reply = service.bluetoothAddress()
            if (!reply.startsWith("OK:")) Log.i(TAG, "bluetoothAddress -> ${reply.take(120)}")
            main.post { onResult(reply.takeIf { it.startsWith("OK:") }?.removePrefix("OK:")) }
        }
    }

    /** Una di queste app suona senza focus audio (con Shizuku). Il risultato torna sul thread principale. */
    fun playsWithoutFocus(context: Context, packages: Set<String>, onResult: (silent: Boolean, card: Boolean) -> Unit) {
        run(context.applicationContext, onFailure = { message -> logFocusCheck("failed: ${message.take(120)}"); main.post { onResult(false, false) } }) { service ->
            val reply = service.playsWithoutFocus(packages.toTypedArray())
            logFocusCheck(reply.take(220))
            main.post { onResult(reply.startsWith("OK:true"), reply.contains(";card=true")) }
        }
    }

    private var lastFocusCheck = ""
    private var focusChecksLogged = 0

    // Solo quando cambia: la risposta ha soltanto numeri, mai i nomi delle app
    private fun logFocusCheck(state: String) {
        if (state == lastFocusCheck || focusChecksLogged >= 60) return
        lastFocusCheck = state
        focusChecksLogged++
        com.fcaronte.aabrowser.utils.DiagnosticLog.i("AppAudioFocus", "check -> $state")
    }

    /** Ridà ad Android Auto l'accesso alle notifiche (con Shizuku). [component] è «pacchetto/classe» di un suo servizio. */
    fun allowNotificationListener(context: Context, component: String, onResult: (Boolean, String) -> Unit) {
        run(context.applicationContext, onFailure = { message -> main.post { onResult(false, message) } }) { service ->
            val reply = service.allowNotificationListener(component)
            Log.i(TAG, "allowNotificationListener -> ${reply.take(160)}")
            main.post { onResult(reply.startsWith("OK"), reply.removePrefix("ERROR:")) }
        }
    }

    /** Il vocale WhatsApp più recente (modificato dopo [sinceMs]) in sola lettura; null se non c'è o senza Shizuku. */
    fun openVoiceNote(context: Context, appPackage: String, sinceMs: Long, onResult: (android.os.ParcelFileDescriptor?) -> Unit) {
        run(context.applicationContext, onFailure = { main.post { onResult(null) } }) { service ->
            val file = service.openVoiceNote(appPackage, sinceMs)
            if (file == null) Log.i(TAG, "openVoiceNote: nothing (${runCatching { service.audioError() }.getOrDefault("?")})")
            main.post { onResult(file) }
        }
    }

    /** L'audio delle app come PCM a 16 bit da un tubo (vedi IVirtualDisplayService.startAudioCapture); null se non si può. */
    fun startAudioCapture(context: Context, kind: Int, sampleRate: Int, channels: Int, onResult: (android.os.ParcelFileDescriptor?) -> Unit) {
        run(context.applicationContext, onFailure = { main.post { onResult(null) } }) { service ->
            val pipe = service.startAudioCapture(kind, sampleRate, channels)
            Log.i(TAG, "startAudioCapture($kind, $sampleRate, $channels) -> ${if (pipe != null) "pipe (" + runCatching { service.audioError() }.getOrDefault("?").take(200) + ")" else "refused: " + runCatching { service.audioError() }.getOrDefault("?")}")
            main.post { onResult(pipe) }
        }
    }

    fun stopAudioCapture(context: Context, kind: Int) {
        run(context.applicationContext, onFailure = {}) { service -> service.stopAudioCapture(kind) }
    }

    /** Un tocco sul display. L'evento si copia: chi chiama può riusare o riciclare il suo. */
    fun touch(displayId: Int, event: MotionEvent) {
        if (displayId <= 0) return
        val service = remote ?: return
        val copy = MotionEvent.obtain(event)
        copy.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
        io.post {
            try {
                service.touch(displayId, copy)
            } catch (error: Throwable) {
                Log.w(TAG, "touch failed: ${error.javaClass.simpleName}")
                lost(service)
            } finally {
                copy.recycle()
            }
        }
    }

    fun key(displayId: Int, keyCode: Int) {
        if (displayId <= 0) return
        val service = remote ?: return
        io.post {
            try {
                service.key(displayId, keyCode)
            } catch (error: Throwable) {
                Log.w(TAG, "key failed: ${error.javaClass.simpleName}")
                lost(service)
            }
        }
    }

    fun closeApp(context: Context, displayId: Int, onResult: ((String) -> Unit)? = null) {
        run(context.applicationContext, onFailure = { message -> onResult?.let { main.post { it("ERROR:$message") } } }) { service ->
            val reply = service.closeApp(displayId)
            onResult?.let { callback -> main.post { callback(reply) } }
        }
    }

    /** "shown", "hidden", "no field", "old android" o "error: ..." (vedi il servizio). */
    fun toggleKeyboard(context: Context, displayId: Int, onResult: (String) -> Unit) {
        run(context.applicationContext, onFailure = { message -> main.post { onResult("error: $message") } }) { service ->
            val reply = service.toggleKeyboard(displayId)
            main.post { onResult(reply) }
        }
    }

    /** 1 = il display divide il gruppo del telefono, 0 = ne ha uno suo, -1 = non si sa. */
    fun phoneGroup(context: Context, displayId: Int, onResult: (Int) -> Unit) {
        run(context.applicationContext, onFailure = { main.post { onResult(-1) } }) { service ->
            val group = service.phoneGroup(displayId)
            main.post { onResult(group) }
        }
    }

    /** Tiene sveglio il telefono (e lo accende) con un blocco della shell; false lo lascia. */
    fun keepPhoneAwake(context: Context, on: Boolean) {
        run(context.applicationContext, onFailure = {}) { service ->
            Log.i(TAG, "keepPhoneAwake($on) -> ${service.keepPhoneAwake(on)}")
        }
    }

    /**
     * Riaccende il telefono spento o bloccato (il tasto di blocco vince sul blocco dello schermo). La risposta del servizio
     * ("OK interactive=… was=…" o l'errore) va al registro e a [onResult], sul thread principale.
     */
    fun wakePhone(context: Context, onResult: ((String) -> Unit)? = null) {
        run(context.applicationContext, onFailure = { message ->
            Log.w(TAG, "wakePhone failed: $message")
            onResult?.let { main.post { it("ERROR:$message") } }
        }) { service ->
            val reply = service.wakePhone()
            Log.i(TAG, "wakePhone -> $reply")
            onResult?.let { callback -> main.post { callback(reply) } }
        }
    }

    /**
     * Sonda dei tocchi della Wide: apre il monitor di input sul display di Android Auto ([displayId] negativo = lo sceglie il
     * servizio). [onResult] (thread principale): prima riga "OK:display=…" o "ERROR:…", poi i display trovati.
     */
    fun startTouchMonitor(context: Context, displayId: Int, callback: IWideTouchCallback, onResult: (String) -> Unit) {
        run(context.applicationContext, onFailure = { message -> main.post { onResult("ERROR:$message") } }) { service ->
            val reply = service.startTouchMonitor(callback, displayId)
            // Tutta la risposta, una riga per volta: dopo la prima ci sono i display trovati
            reply.lineSequence().take(40).forEach { Log.i(TAG, "startTouchMonitor -> ${it.take(450)}") }
            main.post { onResult(reply) }
        }
    }

    fun stopTouchMonitor(context: Context, onResult: ((String) -> Unit)? = null) {
        run(context.applicationContext, onFailure = { message -> onResult?.let { main.post { it("ERROR:$message") } } }) { service ->
            val reply = service.stopTouchMonitor()
            onResult?.let { callback -> main.post { callback(reply) } }
        }
    }

    /** Stato del monitor e display trovati, per il rapporto. */
    fun touchMonitorInfo(context: Context, onResult: (String) -> Unit) {
        run(context.applicationContext, onFailure = { message -> main.post { onResult("ERROR:$message") } }) { service ->
            val reply = service.touchMonitorInfo()
            main.post { onResult(reply) }
        }
    }

    /**
     * Avvia un'attività di CarWeb sullo schermo del telefono dalla shell: dallo sfondo l'app non può (limiti degli avvii),
     * ed è così che la schermata di attesa compare sul telefono bloccato.
     */
    fun startOnPhone(context: Context, component: ComponentName, onResult: ((Boolean, String) -> Unit)? = null) =
        launch(context, 0, component, onResult)

    // ------------------------------------------------------------------ connessione

    private fun run(
        context: Context, onFailure: (String) -> Unit, operation: (IVirtualDisplayService) -> Unit
    ) {
        io.post {
            val service = try {
                obtain(context)
            } catch (error: Throwable) {
                Log.w(TAG, "Shizuku service unavailable: ${error.javaClass.simpleName}: ${error.message}")
                onFailure(error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName)
                return@post
            }
            try {
                operation(service)
            } catch (error: Throwable) {
                Log.w(TAG, "Shizuku call failed", error)
                lost(service)
                onFailure("${error.javaClass.simpleName}: ${error.message.orEmpty()}")
            }
        }
    }

    private fun dropConnection() {
        val stale = synchronized(lock) { connection.also { connection = null } } ?: return
        try {
            Shizuku.unbindUserService(userServiceArgs ?: return, stale, true)
        } catch (error: Throwable) {
            Log.w(TAG, "unbind of the silent service failed", error)
        }
    }

    private fun lost(service: IVirtualDisplayService) {
        synchronized(lock) {
            if (remote === service) {
                remote = null
                connectionFuture = null
            }
        }
    }

    private fun obtain(context: Context): IVirtualDisplayService {
        if (!ShizukuManager.isShizukuRunning()) throw IllegalStateException("Shizuku non è in esecuzione")
        if (!ShizukuManager.hasPermission()) throw SecurityException("Permesso Shizuku non concesso")

        val future: CompletableFuture<IVirtualDisplayService> = synchronized(lock) {
            remote?.takeIf { it.asBinder().isBinderAlive }?.let { return it }
            remote = null
            connectionFuture ?: CompletableFuture<IVirtualDisplayService>().also { pending ->
                connectionFuture = pending
                pending.whenComplete { _, error ->
                    if (error != null) synchronized(lock) {
                        if (connectionFuture === pending) connectionFuture = null
                        remote = null
                    }
                }
                val args = Shizuku.UserServiceArgs(ComponentName(context, VirtualDisplayService::class.java))
                    .processNameSuffix("virtual_display")
                    .daemon(false)
                    .debuggable(false)
                    .version(SERVICE_VERSION)
                userServiceArgs = args
                val serviceConnection = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                        val service = binder?.takeIf { it.pingBinder() }?.let(IVirtualDisplayService.Stub::asInterface)
                        if (service == null) {
                            pending.completeExceptionally(IllegalStateException("Shizuku ha dato un servizio non valido"))
                        } else {
                            synchronized(lock) { remote = service }
                            Log.i(TAG, "display service connected")
                            pending.complete(service)
                        }
                    }

                    override fun onServiceDisconnected(name: ComponentName?) {
                        Log.i(TAG, "display service disconnected")
                        synchronized(lock) {
                            remote = null
                            connectionFuture = null
                        }
                    }
                }
                connection = serviceConnection
                try {
                    Shizuku.bindUserService(args, serviceConnection)
                } catch (error: Throwable) {
                    pending.completeExceptionally(error)
                }
            }
        }
        return try {
            future.get(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (timeout: TimeoutException) {
            // Un collegamento senza risposta non si tiene: le richieste dopo aspettavano sempre questo, fino al riavvio
            // dell'app (log del 19/12/2026). Si stacca e la prossima ne chiede uno nuovo
            future.completeExceptionally(timeout)
            dropConnection()
            throw timeout
        }
    }
}
