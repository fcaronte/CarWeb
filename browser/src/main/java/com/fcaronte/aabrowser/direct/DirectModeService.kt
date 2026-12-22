package com.fcaronte.aabrowser.direct

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.net.LocalServerSocket
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import androidx.core.os.HandlerCompat
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.direct.wireless.HandshakeChoice
import com.fcaronte.aabrowser.direct.wireless.WirelessConnector
import com.fcaronte.aabrowser.direct.wireless.WirelessPermissionException
import com.fcaronte.aabrowser.mediaservice.CarMediaService
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.utils.AppLog
import com.fcaronte.aabrowser.voice.VoiceCommands
import net.prototux.aare.aap.PhoneIdentity
import net.prototux.aare.aap.cert.SelfSignedCertificate
import net.prototux.aare.aap.wireless.WirelessBootstrap

/**
 * La modalità diretta (CarWeb prende il posto di Android Auto sul telefono): tiene le connessioni con l'autoradio. Per ora
 * (tappa M1) c'è solo il server di sviluppo: un socket locale `carweb_hu` che si raggiunge dal computer con
 *
 *     adb forward tcp:5277 localabstract:carweb_hu
 *
 * e a cui si collega una autoradio da scrivania (il DHU di Google, l'Open Head Unit) su localhost:5277. Il socket è locale, non
 * di rete: lo vede solo chi ha adb sul telefono. L'USB e il wireless arrivano nelle tappe dopo.
 *
 * Il server di sviluppo e la scelta dei trasporti seguono l'app di AARE (https://github.com/prototux/AARE, GPL-3.0-or-later).
 */
class DirectModeService : Service() {
    private var server: LocalServerSocket? = null
    private var acceptThread: Thread? = null
    private var tcpServer: java.net.ServerSocket? = null
    private var tcpThread: Thread? = null
    private var current: DirectSession? = null
    private val selfSigned: PhoneIdentity by lazy {
        // Un certificato nostro, come il «telefono» da scrivania di AARE: va bene per le autoradio di prova
        SelfSignedCertificate.generate("CarWeb").let { PhoneIdentity(it.certificate, it.keyPair.private) }
    }

    /** Quello salvato (importato o scaricato), se c'è e non è scaduto; altrimenti uno nostro. */
    private fun identity(): PhoneIdentity = DirectCertificate.identity(this) ?: selfSigned

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // «Disconnetti» della notifica: si chiude subito la connessione con l'autoradio e il servizio
            Log.i(TAG, "stop asked from the notification")
            stopRequested = true
            synchronized(this) { current?.stop() }
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RECONNECT_NOW) {
            // Un'impostazione che si vede solo al prossimo collegamento (i DPI): si chiude la sessione wireless in corso
            // e si riconnette subito, senza la pausa di `reconnectAfterDrop` (richiesta dell'utente, 29/11/2026)
            val address = sessionWireless
            val usb = sessionAccessory
            if (address == null && usb != null && current != null) {
                // Col cavo: si chiude la sessione e si riapre lo stesso accessorio (prima «ignored»: i DPI cambiati non si applicavano,
                // registro del 21/12/2026). Non si sa se ogni autoradio accetta una sessione nuova senza staccare il cavo.
                Log.i(TAG, "reconnect now over USB: closing the session and opening the same accessory again")
                synchronized(this) { current?.stop() }
                val app = applicationContext
                // Con Shizuku si simula lo stacca e attacca: l'autoradio rifà il collegamento e il sistema riapre da solo
                // (registro del 21/12/2026: riaprire solo la sessione non basta, l'autoradio non manda più niente). Senza Shizuku
                // o se fallisce, si riapre lo stesso accessorio come prima.
                com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.replugUsb(app) { ok, message ->
                    Log.i(TAG, "usb replug: ok=$ok ${message.take(120)}")
                    replugPending = !ok
                    // Riaprire l'accessorio da soli non serve (l'autoradio non rifà il collegamento: «no version request»):
                    // si aspetta Shizuku, che al ritorno stacca e riattacca (registro del 21/12/2026)
                    if (!ok) com.fcaronte.aabrowser.direct.DirectState.notice.value = app.getString(com.fcaronte.aabrowser.R.string.direct_replug_wait_shizuku)
                }
            } else if (address == null) {
                Log.i(TAG, "reconnect now ignored: no session running")
            } else {
                immediateReconnect = true
                synchronized(this) { current?.stop() }
            }
            return START_STICKY
        }
        if (intent?.action == ACTION_PROMOTE_MIC) {
            // Il servizio era partito dallo sfondo (dopo un'installazione, un riavvio) senza il tipo «microfono»: con l'app
            // davanti Android lo concede, e senza il riconoscimento vocale dà subito l'errore 9 (registro del 21/12/2026)
            if (micType) return START_STICKY
            Log.i(TAG, "the app is in front: asking for the microphone type again")
            startInForeground()
            return START_STICKY
        }
        if (intent?.action == ACTION_REFRESH_AUDIO) {
            // «Attiva l'audio» della notifica: niente senza una sessione già in corso (notifica rimasta da una chiusa)
            if (current == null) {
                Log.i(TAG, "refresh audio ignored: no session running")
                stopSelf()
                return START_NOT_STICKY
            }
            // La sessione (video, tocchi) resta com'è: si rifà solo il tipo del servizio per prendere la condivisione dello
            // schermo appena concessa (DirectAudio la userà al prossimo avvio del flusso audio)
            Log.i(TAG, "refreshing the foreground type after screen sharing consent")
            startInForeground()
            return START_STICKY
        }
        stopRequested = false
        val accessory = intent?.let { IntentCompat.getParcelableExtra(it, UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java) }
        val wirelessAddress = intent?.getStringExtra(EXTRA_WIRELESS)
        if (!AppSettings.directMode.value || (accessory == null && wirelessAddress == null && !AppSettings.directDevServer.value)) {
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        if (accessory != null) startUsb(accessory, 1, intent?.getBooleanExtra(EXTRA_USB_MANUAL, false) == true)
        if (wirelessAddress != null) connectWireless(wirelessAddress)
        if (AppSettings.directDevServer.value) startServer()
        return START_STICKY
    }

    @Volatile
    private var wirelessRunning = false

    private var removeShizukuListeners: (() -> Unit)? = null

    /** Lo stacca e attacca del cavo non è riuscito perché Shizuku non c'era: lo si fa quando torna. */
    @Volatile
    private var replugPending = false

    // Il servizio è in primo piano con il tipo «microfono» (serve al riconoscimento vocale con l'app non davanti)
    @Volatile
    private var micType = false

    @Volatile
    private var stopRequested = false

    // Il prossimo `onEnded` deve riconnettere subito, senza la pausa della musica (ACTION_RECONNECT_NOW)
    @Volatile
    private var immediateReconnect = false

    /**
     * Il collegamento wireless con l'autoradio [address] (già accoppiata in Bluetooth): RFCOMM, rete Wi-Fi dell'autoradio, TCP
     * (vedi `direct/wireless/WirelessConnector`, da AARE). Fino a [WIRELESS_ATTEMPTS] tentativi ogni [WIRELESS_RETRY_MS]: un
     * tentativo può perdere contro Android Auto, che tiene lo stesso canale Bluetooth (29/11/2026, log dell'utente: ha dovuto
     * premere «Connetti» a mano una ventina di volte in circa 40 s perché l'autoradio passasse a CarWeb, senza disattivare
     * Android Auto). Qui si ripete da soli, invece di fermarsi dopo pochi tentativi.
     *
     * [WIRELESS_RETRY_MS] abbassato a 300 ms (30/11/2026, log vero: ogni tentativo che fallisce lo fa già da solo in 2-3 s,
     * quando l'adattatore rifiuta il collegamento Bluetooth prima del `WifiStartRequest` — un'attesa fissa di altri 2 s
     * sopra a quella, come prima, era tempo morto in più che allungava la gara contro Android Auto senza bisogno).
     */
    @android.annotation.SuppressLint("MissingPermission") // device.name: il permesso Bluetooth lo controlla il collegamento, qui un rifiuto è gestito
    private fun connectWireless(address: String, reconnecting: Boolean = false) {
        if (wirelessRunning) return
        // L'auto ricollega il Bluetooth anche a collegamento in corso: un secondo tentativo disturbava quello buono (registro del
        // 12/12/2026, «is a projection already running on the head unit?»). Se quello è caduto davvero, se ne occupa la sua fine
        if (current != null && sessionWireless == address) {
            AppLog.i(TAG, "wireless: already connected to this car, no second attempt")
            return
        }
        wirelessRunning = true
        Thread({
            var connected = false
            var wakeLock: android.os.PowerManager.WakeLock? = null
            try {
                val adapter = getSystemService(BluetoothManager::class.java)?.adapter
                val device = adapter?.getRemoteDevice(address)
                if (device == null) {
                    AppLog.w(TAG, "wireless: no Bluetooth adapter")
                    return@Thread
                }
                val options = WirelessConnector.Options(
                    bootstrap = WirelessBootstrap.Options(handshake = HandshakeChoice.pick(AppSettings.directHandshake.value, null)),
                    releaseBluetoothAfterHandoff = AppSettings.directWirelessReleaseBt.value,
                    onBluetoothReleased = {
                        // Riconnette subito il Bluetooth dell'auto scelto nelle Impostazioni (richiesta dell'utente,
                        // 04/12/2026): senza, il telefono poteva metterci un po' a tornare da solo sul vivavoce giusto
                        val car = AppSettings.directWirelessReleaseBtCar.value
                        if (car.isNotEmpty()) {
                            com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.connectBluetoothDevice(this, car) { ok, message ->
                                AppLog.i(TAG, "wireless: reconnect of the car's Bluetooth ($car) -> ${if (ok) message else "failed: $message"}")
                            }
                        }
                    },
                )
                val connector = WirelessConnector(this, DirectLog, options)
                var attempt = 0
                val start = android.os.SystemClock.elapsedRealtime()
                // Con il consenso alla condivisione dello schermo (senza Shizuku) si aspetta a lungo: rinunciando il consenso si
                // perde, e così lo si può dare prima di salire in auto. Per fermare c'è «Disconnetti» nella notifica. Con Shizuku
                // non serve: il collegamento riparte da sé quando si vede il Bluetooth dell'auto.
                // Dopo una caduta si insiste per un paio di minuti: chiudere subito perdeva il consenso per una caduta di pochi secondi
                val waitForCar = !reconnecting && ProjectionAudio.isActive()
                val window = when {
                    reconnecting -> WIRELESS_RECONNECT_MS
                    waitForCar -> WIRELESS_CONSENT_DEADLINE_MS
                    else -> WIRELESS_DEADLINE_MS
                }
                val deadline = start + window
                if (waitForCar || reconnecting) {
                    // Il telefono in tasca si addormenta tra un tentativo e l'altro
                    wakeLock = getSystemService(android.os.PowerManager::class.java)
                        ?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "carweb:direct-wait")
                        ?.also { it.acquire(window) }
                    AppLog.i(TAG, "wireless: waiting for the car up to ${window / 60_000} min (${if (reconnecting) "the connection dropped" else "screen sharing given"})")
                }
                // Dopo una caduta un attimo di respiro: l'autoradio sta ancora chiudendo
                if (reconnecting) Thread.sleep(WIRELESS_RECONNECT_FIRST_MS)
                while (attempt < WIRELESS_ATTEMPTS && !stopRequested && android.os.SystemClock.elapsedRealtime() < deadline) {
                    attempt++
                    try {
                        val transport = connector.connectBlocking(device)
                        DirectCars.remember(this, address, runCatching { device.name }.getOrNull())
                        connected = true
                        releaseWakeLock(wakeLock)
                        begin(transport, address)
                        resumeAfterDrop()
                        return@Thread
                    } catch (error: WirelessPermissionException) {
                        AppLog.w(TAG, "wireless: missing permissions ${error.missing.map { it.substringAfterLast('.') }}")
                        return@Thread
                    } catch (error: Exception) {
                        AppLog.w(TAG, "wireless attempt $attempt/$WIRELESS_ATTEMPTS failed: ${error.javaClass.simpleName} ${error.message}")
                        // Passata la gara dei primi secondi, l'auto spenta si cerca più di rado
                        val late = reconnecting || android.os.SystemClock.elapsedRealtime() - start > WIRELESS_DEADLINE_MS
                        if (attempt < WIRELESS_ATTEMPTS && android.os.SystemClock.elapsedRealtime() < deadline) {
                            Thread.sleep(if (late) WIRELESS_LATE_RETRY_MS else WIRELESS_RETRY_MS)
                        }
                    }
                }
            } finally {
                releaseWakeLock(wakeLock)
                wirelessRunning = false
                if (!connected && current == null && !AppSettings.directDevServer.value) {
                    // Tempo scaduto e nessuna sessione: niente da tenere acceso
                    stopSelf()
                }
            }
        }, "carweb-direct-wireless").start()
    }

    private fun releaseWakeLock(lock: android.os.PowerManager.WakeLock?) {
        runCatching { if (lock?.isHeld == true) lock.release() }
    }

    /** Un'autoradio con il cavo: la connessione nuova prende il posto di quella vecchia. */
    @Synchronized
    private fun startUsb(accessory: UsbAccessory, attempt: Int = 1, manual: Boolean = false) {
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        if (!UsbAccessoryTransport.isAndroidAuto(accessory)) {
            android.util.Log.i(TAG, "usb accessory ignored: not an Android Auto head unit")
            return
        }
        val openedAt = android.os.SystemClock.elapsedRealtime()
        android.util.Log.i(TAG, "usb: opening the accessory (attempt $attempt)")
        val transport = try {
            UsbAccessoryTransport(manager, accessory)
        } catch (error: Exception) {
            android.util.Log.w(TAG, "usb accessory not opened: ${error.javaClass.simpleName} ${error.message}")
            // Prova con il DHU (22/12/2026): il primo attacco dava «cannot open USB accessory» e il secondo, dopo pochi secondi, riusciva
            // (l'oggetto dell'intent può essere già superato quando l'autoradio rinumera il cavo). Si riprova un paio di volte
            // con l'accessorio che il sistema elenca adesso, senza bloccare il thread principale
            // Avvio a freddo (prova sul Samsung, 22/12/2026 17:35): il cavo fa nascere il processo e Shizuku risponde 2 s dopo il primo
            // errore, a tentativi già finiti. Con l'opzione accesa e Shizuku installato ma non ancora collegato si continua a riprovare
            // (ogni 600 ms, fino a ~7 s) in attesa che sia pronto, poi parte la sequenza.
            val waitingForShizuku = AppSettings.directAndroidAutoTemporary.value &&
                DirectAndroidAuto.state(applicationContext) != DirectAndroidAuto.State.MISSING &&
                com.fcaronte.aabrowser.smartphone.ShizukuManager.status(applicationContext) ==
                com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.NOT_RUNNING
            // Anche all'ultimo tentativo (prova sul Samsung, 22/12 18:00: Shizuku pronto 0,1 s prima del sesto tentativo, che cadeva fuori
            // dal limite e rinunciava senza provare la sequenza): la sequenza si tenta prima di decidere se riprovare o rinunciare
            if (!stopRequested && restartUsbWithShizuku()) return
            if (attempt < (if (waitingForShizuku) USB_SHIZUKU_WAIT_ATTEMPTS else USB_OPEN_ATTEMPTS) && !stopRequested) {
                val retry = {
                    android.os.Handler(mainLooper).postDelayed({
                        val current = runCatching { manager.accessoryList?.firstOrNull { UsbAccessoryTransport.isAndroidAuto(it) } }.getOrNull()
                        if (current == null) android.util.Log.i(TAG, "usb: the accessory is gone, no more attempts")
                        else if (!manager.hasPermission(current)) android.util.Log.i(TAG, "usb: no permission for the accessory now, no more attempts")
                        else startUsb(current, attempt + 1, manual)
                    }, USB_OPEN_RETRY_MS)
                }
                // Con Android Auto già collegato (selettore alla prima volta, avvio a freddo) l'accessorio è suo e il sistema lo
                // rifiuta a chiunque altro: i tentativi non servono. Con l'opzione «disattiva temporaneamente Android Auto» e Shizuku
                // si chiude Android Auto e si simula lo stacca e attacca del cavo: al nuovo attacco Android Auto riparte da zero e CarWeb
                // vince (prova col DHU, 22/12/2026: aperto in 0 ms). Disattivarlo o sospenderlo non libera l'accessorio e uccide CarWeb
                // (provato). Una volta sola ogni minuto, mai in ciclo.
                // L'opzione serve proprio a non far vincere mai Android Auto (utente, 22/12/2026): vale a ogni attacco, non solo con «Collega ora»
                retry()
            } else if (!stopRequested) {
                android.util.Log.w(TAG, "usb: the accessory could not be opened, Android Auto probably holds it")
                com.fcaronte.aabrowser.direct.DirectState.notice.value = getString(com.fcaronte.aabrowser.R.string.direct_usb_held)
            }
            return
        }
        android.util.Log.i(TAG, "head unit connected over USB (opened in ${android.os.SystemClock.elapsedRealtime() - openedAt} ms)")
        sessionAccessory = accessory
        begin(transport)
    }

    @Volatile
    private var usbRestartAt = 0L

    /**
     * Android Auto tiene l'accessorio: con l'opzione accesa e Shizuku pronto lo si chiude e si simula lo stacca e attacca.
     * Torna true se la sequenza è partita (il nuovo attacco arriverà da solo), false se non si può o l'ha già fatta da poco.
     */
    private fun restartUsbWithShizuku(): Boolean {
        val app = applicationContext
        val now = android.os.SystemClock.elapsedRealtime()
        if (!AppSettings.directAndroidAutoTemporary.value || DirectAndroidAuto.state(app) == DirectAndroidAuto.State.MISSING ||
            com.fcaronte.aabrowser.smartphone.ShizukuManager.status(app) != com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.READY ||
            (usbRestartAt != 0L && now - usbRestartAt < USB_RESTART_GAP_MS)
        ) return false
        usbRestartAt = now
        // Su file e subito: il force-stop può uccidere anche questo processo e le righe del logcat dopo non arrivano
        com.fcaronte.aabrowser.utils.DiagnosticLog.i(TAG, "usb: Android Auto holds the accessory, closing it and unplugging the cable (simulated)")
        com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.restartUsbFromAndroidAuto(app) { ok, why ->
            android.util.Log.i(TAG, "usb: restart from Android Auto started=$ok ${if (ok) "" else why.take(80)}")
            if (!ok) com.fcaronte.aabrowser.direct.DirectState.notice.value = getString(com.fcaronte.aabrowser.R.string.direct_usb_held)
        }
        return true
    }

    /** L'accessorio USB della sessione in corso (per riaprirla quando cambia un'impostazione che vale al collegamento). */
    @Volatile
    private var sessionAccessory: UsbAccessory? = null

    /** L'auto wireless della sessione in corso (null con il cavo o la prova da PC): serve a riconnettere se il collegamento cade. */
    @Volatile
    private var sessionWireless: String? = null

    // La musica di CarWeb l'abbiamo messa in pausa noi alla caduta del collegamento
    @Volatile
    private var pausedByDrop = false

    /**
     * Il collegamento è caduto (Wi-Fi o Bluetooth) senza che l'abbiamo chiuso noi. Senza autoradio le pagine suonerebbero mute
     * (il volume del telefono resta abbassato) perdendo il punto: si mettono in pausa e ripartono al ricollegamento.
     */
    private fun reconnectAfterDrop(address: String) {
        if (stopRequested || !AppSettings.directMode.value) return
        if (CarMediaService.isBrowserPlaying()) {
            pausedByDrop = true
            // Questa pausa non è dell'utente: il punto di ripresa resta
            DirectState.endedAt = android.os.SystemClock.elapsedRealtime()
            android.os.Handler(mainLooper).post { CarMediaService.sendPlayerCommand(VoiceCommands.PlayerAction.PAUSE) }
        }
        connectWireless(address, reconnecting = true)
    }

    // L'app del telefono (Spotify…) l'abbiamo fermata noi alla fine della sessione
    @Volatile
    private var phoneAppPaused = false

    private fun resumeAfterDrop() {
        if (phoneAppPaused) {
            phoneAppPaused = false
            android.os.Handler(mainLooper).postDelayed({ com.fcaronte.aabrowser.ui.NowPlaying.resumePaused() }, RESUME_AFTER_DROP_MS)
        }
        if (!pausedByDrop) return
        pausedByDrop = false
        AppLog.i(TAG, "wireless: back after a drop, playing again")
        // Il tempo che lo schermo dell'auto e il suo audio siano pronti
        android.os.Handler(mainLooper).postDelayed(
            { CarMediaService.sendPlayerCommand(VoiceCommands.PlayerAction.PLAY) }, RESUME_AFTER_DROP_MS
        )
    }

    @Synchronized
    private fun begin(transport: net.prototux.aare.aap.Transport, wirelessAddress: String? = null) {
        current?.stop()
        sessionWireless = wirelessAddress
        DirectState.connectedCarAddress = wirelessAddress
        DirectSession(this, transport, identity(), usb = wirelessAddress == null) { ended ->
            if (current === ended) current = null
            val dropped = sessionWireless
            // Senza la cattura l'audio di un'app del telefono uscirebbe dall'altoparlante: la si ferma (e riparte al ricollegamento)
            if (current == null && DirectAudio.feedingCar()) {
                if (com.fcaronte.aabrowser.ui.NowPlaying.pausePlaying(this)) phoneAppPaused = true
            }
            if (dropped != null && current == null && !stopRequested) {
                if (immediateReconnect) {
                    immediateReconnect = false
                    connectWireless(dropped, reconnecting = true)
                } else {
                    reconnectAfterDrop(dropped)
                }
                return@DirectSession
            }
            if (current == null) DirectState.connectedCarAddress = null
            // Finita la sessione, il servizio e la sua notifica non servono più: si riavvia da sé al prossimo collegamento
            // (cavo, Bluetooth, tasto rapido). Non con la prova da PC o un collegamento wireless ancora in corso
            if (current == null && !wirelessRunning && !AppSettings.directDevServer.value) stopSelf()
        }.also {
            current = it
            it.start()
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Conta anche se poi non la usa (Shizuku pronto): l'aritmetica è innocua, e così non toglie la proiezione
        // a un mirroring di Altre App che la stesse usando insieme a questa sessione (ProjectionAudio.releaseRef)
        ProjectionAudio.acquire()
        running = true
        // Collegando l'USB Shizuku si chiude un momento e poi torna: da lì si riprende l'audio dei canali rimasti muti
        removeShizukuListeners = com.fcaronte.aabrowser.smartphone.ShizukuManager.registerListeners(
            onPermissionResult = { _, _ -> },
            onBinderReceived = {
                Log.i(TAG, "Shizuku is back: trying the audio again")
                synchronized(this) { current?.audioBack() }
                if (replugPending) {
                    replugPending = false
                    Log.i(TAG, "Shizuku is back: unplugging and plugging the USB cable (simulated) to apply the settings")
                    com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.replugUsb(applicationContext) { ok, message ->
                        Log.i(TAG, "usb replug: ok=$ok ${message.take(120)}")
                    }
                }
            }
        )
    }

    override fun onDestroy() {
        stopServer()
        ProjectionAudio.releaseRef()
        running = false
        removeShizukuListeners?.invoke()
        super.onDestroy()
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.direct_channel_name), NotificationManager.IMPORTANCE_LOW)
        )
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle(getString(R.string.direct_notification_title))
            .setContentText(getString(R.string.direct_notification_text))
            .setSmallIcon(R.drawable.ic_notification_car)
            .setOngoing(true)
            .addAction(
                0, getString(R.string.direct_notification_stop),
                android.app.PendingIntent.getService(
                    this, 0, Intent(this, DirectModeService::class.java).setAction(ACTION_STOP),
                    android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
        // Senza Shizuku, e senza una condivisione dello schermo già attiva: un tasto per darla senza chiudere la sessione
        // (video e tocchi restano) e far partire l'audio. Sparisce da sé al prossimo rifacimento della notifica dopo il consenso.
        if (DirectConnectActivity.needsScreenSharing(this)) {
            builder.addAction(
                0, getString(R.string.direct_notification_audio),
                android.app.PendingIntent.getActivity(
                    this, 0,
                    Intent(this, DirectProjectionActivity::class.java).putExtra(DirectProjectionActivity.EXTRA_REFRESH_AUDIO, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
        }
        val notification: Notification = builder.build()
        // Senza Shizuku l'audio passa dalla condivisione dello schermo: serve il tipo mediaProjection, e il token si prende dopo
        val projecting = ProjectionAudio.hasConsent() || ProjectionAudio.isActive()
        if (projecting && Build.VERSION.SDK_INT >= 29) {
            val micGranted = androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (Build.VERSION.SDK_INT >= 34) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                if (micGranted) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            try {
                startForeground(NOTIFICATION_ID, notification, type)
                micType = micGranted && Build.VERSION.SDK_INT >= 34
                android.util.Log.i("DirectModeService", "foreground with the screen sharing type")
                ProjectionAudio.adopt(this)
                // Senza Shizuku il mirroring di Altre App usa questo stesso consenso: va preparato subito, o scade
                if (com.fcaronte.aabrowser.smartphone.ShizukuManager.status(this) !=
                    com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.READY
                ) {
                    com.fcaronte.aabrowser.smartphone.ScreenMirror.prepareMirror(this)
                }
                // Un canale audio può essersi già aperto prima che il consenso arrivasse (restava muto, registro del 29/11/2026:
                // serviva disconnettersi e ricollegarsi): si ritenta subito, senza toccare la sessione
                current?.retryAudio()
                return
            } catch (error: Exception) {
                android.util.Log.i("DirectModeService", "foreground with the screen sharing type refused: ${error.javaClass.simpleName} ${error.message}")
                // si ripiega sul percorso di sempre (senza audio)
                ProjectionAudio.release()
            }
        }
        if (Build.VERSION.SDK_INT >= 34) {
            // Con il tipo «microfono» il riconoscimento vocale può usare il microfono anche con l'app non davanti (Android 14+).
            // Se il sistema non lo permette (servizio avviato dallo sfondo, permesso mancante) si parte senza.
            val micGranted = androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            val base = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            try {
                if (!micGranted) throw SecurityException("no RECORD_AUDIO")
                startForeground(NOTIFICATION_ID, notification, base or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                micType = true
                android.util.Log.i("DirectModeService", "foreground with the microphone type")
            } catch (error: Exception) {
                micType = false
                android.util.Log.i("DirectModeService", "foreground without the microphone type: ${error.javaClass.simpleName}")
                startForeground(NOTIFICATION_ID, notification, base)
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    @Synchronized
    private fun startServer() {
        // Il socket per il PC (@carweb_hu) e quello TCP per lo stesso telefono (startLoopbackServer) sono indipendenti: se uno
        // dei due non si apre (per esempio un'esecuzione precedente del servizio rimasta a metà e ancora aggrappata al socket),
        // l'altro deve provarci lo stesso. Prima qui un bind fallito chiudeva TUTTO il servizio (`stopSelf`), portandosi via
        // anche una condivisione dello schermo appena concessa: visto nel registro del 29/11/2026, «the screen sharing was
        // stopped» a ~20 ms da «consent taken», e la porta 5277 mai aperta da noi (il server di Android Auto, se rimasto acceso
        // da una prova col DHU, rispondeva al posto nostro). Righe anche in rilascio, non solo in debug (`AppLog`).
        if (acceptThread == null) {
            try {
                val socket = LocalServerSocket(SOCKET_NAME)
                server = socket
                acceptThread = Thread({
                    Log.i(TAG, "development head-unit server listening on @$SOCKET_NAME")
                    while (true) {
                        val client = try {
                            socket.accept()
                        } catch (_: Exception) {
                            break
                        }
                        Log.i(TAG, "head unit connected (development server)")
                        // Una connessione alla volta: quella nuova prende il posto della vecchia
                        begin(LocalSocketTransport(client))
                    }
                }, "carweb-direct-accept").also { it.start() }
            } catch (error: Exception) {
                Log.w(TAG, "cannot listen on @$SOCKET_NAME: ${error.javaClass.simpleName} ${error.message}")
            }
        }
        // Opzione (spenta di serie): la porta 5277 è anche quella del server di Android Auto, che la scheda «Android Auto» usa
        if (AppSettings.directDevLoopback.value) startLoopbackServer() else stopLoopbackServer()
    }

    /**
     * Anche su TCP, ma solo da questo telefono (127.0.0.1, porta 5277: quella che usano le autoradio da prova): una app che fa da
     * autoradio sullo stesso telefono (l'Open Head Unit nell'emulatore), in modalità «self», si collega qui senza PC e senza adb.
     * Fa parte del server di sviluppo, con la sua opzione (spenta di serie). Se la porta è occupata (il server di Android Auto usa la stessa) si salta, resta il socket locale.
     */
    private fun startLoopbackServer() {
        if (tcpThread != null) return
        val socket = try {
            java.net.ServerSocket(LOOPBACK_PORT, 1, java.net.InetAddress.getByName("127.0.0.1"))
        } catch (error: Exception) {
            android.util.Log.i(TAG, "loopback head-unit server not started: ${error.javaClass.simpleName} ${error.message}")
            return
        }
        tcpServer = socket
        tcpThread = Thread({
            android.util.Log.i(TAG, "development head-unit server also on 127.0.0.1:$LOOPBACK_PORT (this phone only)")
            while (true) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    break
                }
                android.util.Log.i(TAG, "head unit connected (loopback)")
                begin(net.prototux.aare.aap.SocketTransport(client))
            }
        }, "carweb-direct-loopback").also { it.start() }
    }

    private fun stopLoopbackServer() {
        runCatching { tcpServer?.close() }
        tcpServer = null
        tcpThread = null
    }

    @Synchronized
    private fun stopServer() {
        runCatching { current?.stop() }
        current = null
        runCatching { server?.close() }
        server = null
        stopLoopbackServer()
        acceptThread = null
    }

    companion object {
        private const val USB_OPEN_ATTEMPTS = 3
        private const val USB_SHIZUKU_WAIT_ATTEMPTS = 12
        private const val USB_OPEN_RETRY_MS = 600L
        private const val TAG = "DirectMode"
        private const val CHANNEL = "direct_mode"
        private const val NOTIFICATION_ID = 7310
        const val SOCKET_NAME = "carweb_hu"
        const val LOOPBACK_PORT = 5277

        const val EXTRA_WIRELESS = "wireless_address"
        private const val USB_RESTART_GAP_MS = 60_000L
        /** Il collegamento via cavo l'ha chiesto l'utente («Collega ora»): se Android Auto lo tiene, si può liberare. */
        const val EXTRA_USB_MANUAL = "com.fcaronte.aabrowser.direct.USB_MANUAL"
        const val ACTION_STOP = "com.fcaronte.aabrowser.direct.STOP"
        const val ACTION_REFRESH_AUDIO = "com.fcaronte.aabrowser.direct.REFRESH_AUDIO"
        const val ACTION_PROMOTE_MIC = "com.fcaronte.aabrowser.direct.PROMOTE_MIC"
        const val ACTION_RECONNECT_NOW = "com.fcaronte.aabrowser.direct.RECONNECT_NOW"
        // CarWeb: WIRELESS_ATTEMPTS resta solo un tetto di sicurezza (vedi WIRELESS_DEADLINE_MS qui sotto, che di
        // solito ferma il giro prima): con un tentativo che fallisce da solo in 2-3 s, 20 tentativi duravano in
        // realtà 45-65 s, non bastanti perché un tocco solo su «Connetti» vincesse la gara con Android Auto quanto
        // bastava premerlo più volte (richiesta dell'utente, 04/12/2026: un tocco solo, senza spam)
        private const val WIRELESS_ATTEMPTS = 1000
        private const val WIRELESS_RETRY_MS = 300L
        // Un giro di «Connetti» (a mano o automatico) prova per questo tempo prima di arrendersi
        private const val WIRELESS_DEADLINE_MS = 90_000L
        private const val WIRELESS_CONSENT_DEADLINE_MS = 10 * 60_000L
        private const val WIRELESS_LATE_RETRY_MS = 3_000L
        private const val WIRELESS_RECONNECT_MS = 2 * 60_000L
        private const val WIRELESS_RECONNECT_FIRST_MS = 2_000L
        private const val RESUME_AFTER_DROP_MS = 3_000L

        /** Con l'app davanti: se il servizio è in corso senza il tipo «microfono», lo richiede (Android lo concede solo da qui). */
        fun promoteMic(context: Context) {
            if (!AppSettings.directMode.value || !running) return
            try {
                context.applicationContext.startForegroundService(
                    Intent(context.applicationContext, DirectModeService::class.java).setAction(ACTION_PROMOTE_MIC)
                )
            } catch (error: Exception) {
                AppLog.w(TAG, "cannot promote the microphone type: ${error.javaClass.simpleName}")
            }
        }

        @Volatile
        private var running = false

        /** Avvia il collegamento wireless con [address]. Vero se il servizio è partito (Android può rifiutarlo dallo sfondo). */
        fun connectWireless(context: Context, address: String): Boolean {
            val app = context.applicationContext
            if (!AppSettings.directMode.value) return false
            return try {
                app.startForegroundService(Intent(app, DirectModeService::class.java).putExtra(EXTRA_WIRELESS, address))
                true
            } catch (error: Exception) {
                AppLog.w(TAG, "cannot start for wireless: ${error.javaClass.simpleName}")
                false
            }
        }

        /**
         * Riconnette subito la sessione wireless in corso (niente senza una sessione, niente col cavo o la prova da
         * PC): usata quando un'impostazione che vale «dal prossimo collegamento» (i DPI) deve vedersi senza
         * aspettare una caduta vera (richiesta dell'utente, 29/11/2026).
         */
        fun reconnectNow(context: Context) {
            context.applicationContext.startService(Intent(context, DirectModeService::class.java).setAction(ACTION_RECONNECT_NOW))
        }

        private val settingsReconnectHandler = android.os.Handler(android.os.Looper.getMainLooper())
        private val settingsReconnectToken = Any()
        private const val SETTINGS_RECONNECT_DEBOUNCE_MS = 3_000L

        /**
         * Come [reconnectNow], ma aspetta [SETTINGS_RECONNECT_DEBOUNCE_MS] senza altri cambi prima di farlo
         * davvero: il − / + dei DPI toccato più volte di fila non deve riconnettere a ogni tocco, altrimenti non si
         * riesce a finire di cambiare il valore prima che l'auto cada (richiesta dell'utente, 29/11/2026: «fa 5
         * tocchi, poi aspetta qualche secondo e poi allora applica e riavvia»). Ogni chiamata rimanda l'attesa.
         */
        fun scheduleReconnectAfterSettingChange(context: Context) {
            val app = context.applicationContext
            settingsReconnectHandler.removeCallbacksAndMessages(settingsReconnectToken)
            HandlerCompat.postDelayed(settingsReconnectHandler, { reconnectNow(app) }, settingsReconnectToken, SETTINGS_RECONNECT_DEBOUNCE_MS)
        }

        /** Chiamata da [DirectUsbActivity]: l'autoradio ha portato il telefono in modalità accessorio. */
        /** Un accessorio USB di Android Auto già collegato per cui l'app ha il permesso (null se non c'è): serve a «Collega ora» via cavo. */
        fun attachedUsbAccessory(context: Context): UsbAccessory? {
            val manager = context.getSystemService(UsbManager::class.java) ?: return null
            return runCatching {
                manager.accessoryList?.firstOrNull { UsbAccessoryTransport.isAndroidAuto(it) && manager.hasPermission(it) }
            }.getOrNull()
        }

        fun startUsb(context: Context, accessory: UsbAccessory, manual: Boolean = false) {
            val app = context.applicationContext
            if (!AppSettings.directMode.value) return
            try {
                app.startForegroundService(
                    Intent(app, DirectModeService::class.java).putExtra(UsbManager.EXTRA_ACCESSORY, accessory).putExtra(EXTRA_USB_MANUAL, manual)
                )
            } catch (error: Exception) {
                AppLog.w(TAG, "cannot start for usb: ${error.javaClass.simpleName}")
            }
        }

        /** «Attiva l'audio» della notifica, dopo che [DirectProjectionActivity] ha preso il consenso: la sessione in corso resta. */
        fun refreshAudio(context: Context) {
            val app = context.applicationContext
            try {
                app.startForegroundService(Intent(app, DirectModeService::class.java).setAction(ACTION_REFRESH_AUDIO))
            } catch (error: Exception) {
                AppLog.w(TAG, "cannot refresh audio: ${error.javaClass.simpleName}")
            }
        }

        /**
         * Avvia o ferma il servizio secondo le impostazioni (all'avvio dell'app e a ogni cambio). [offerAudioConsent]: solo da un
         * tocco esplicito dell'utente (acceso il server di sviluppo o la modalità diretta), mai da una chiamata passiva (l'avvio
         * dell'app): se l'audio ha bisogno della condivisione dello schermo e Shizuku non è pronto, si chiede prima quella (la
         * schermata del consenso richiama `apply()` da sé dopo la risposta).
         */
        fun apply(context: Context, offerAudioConsent: Boolean = false) {
            val app = context.applicationContext
            val intent = Intent(app, DirectModeService::class.java)
            if (AppSettings.directMode.value && AppSettings.directDevServer.value) {
                if (offerAudioConsent && DirectConnectActivity.needsScreenSharing(app)) {
                    try {
                        app.startActivity(
                            Intent(app, DirectProjectionActivity::class.java)
                                .putExtra(DirectProjectionActivity.EXTRA_THEN_APPLY, true)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (error: Exception) {
                        AppLog.w(TAG, "cannot ask for screen sharing: ${error.javaClass.simpleName}")
                    }
                    return
                }
                try {
                    app.startForegroundService(intent)
                } catch (error: Exception) {
                    AppLog.w(TAG, "cannot start: ${error.javaClass.simpleName}")
                }
            } else {
                app.stopService(intent)
            }
        }
    }
}
