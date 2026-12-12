package com.fcaronte.aabrowser.direct

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.bluetooth.BluetoothManager
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.net.LocalServerSocket
import android.os.Build
import android.util.Log
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.IntentCompat
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.utils.AppLog
import com.fcaronte.aabrowser.direct.wireless.HandshakeChoice
import com.fcaronte.aabrowser.direct.wireless.WirelessConnector
import com.fcaronte.aabrowser.direct.wireless.WirelessPermissionException
import net.prototux.aare.aap.PhoneIdentity
import net.prototux.aare.aap.wireless.WirelessBootstrap
import net.prototux.aare.aap.cert.SelfSignedCertificate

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
            // e si riconnette subito, senza aspettare i tempi di `scheduleReconnect` (richiesta dell'utente, 29/11/2026)
            val address = sessionWireless
            if (address == null) {
                Log.i(TAG, "reconnect now ignored: no wireless session running")
            } else {
                immediateReconnect = true
                synchronized(this) { current?.stop() }
            }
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
        if (accessory != null) startUsb(accessory)
        if (wirelessAddress != null) connectWireless(wirelessAddress)
        if (AppSettings.directDevServer.value) startServer()
        return START_STICKY
    }

    @Volatile
    private var wirelessRunning = false

    @Volatile
    private var stopRequested = false

    // Il prossimo `onEnded` deve riconnettere subito, senza l'attesa di `scheduleReconnect` (ACTION_RECONNECT_NOW)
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
    private fun connectWireless(address: String) {
        if (wirelessRunning) return
        wirelessRunning = true
        Thread({
            var connected = false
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
                val deadline = android.os.SystemClock.elapsedRealtime() + WIRELESS_DEADLINE_MS
                while (attempt < WIRELESS_ATTEMPTS && !stopRequested && android.os.SystemClock.elapsedRealtime() < deadline) {
                    attempt++
                    try {
                        val transport = connector.connectBlocking(device)
                        DirectCars.remember(this, address, runCatching { device.name }.getOrNull())
                        connected = true
                        reconnectRounds = 0
                        begin(transport, address)
                        return@Thread
                    } catch (error: WirelessPermissionException) {
                        AppLog.w(TAG, "wireless: missing permissions ${error.missing.map { it.substringAfterLast('.') }}")
                        return@Thread
                    } catch (error: Exception) {
                        AppLog.w(TAG, "wireless attempt $attempt/$WIRELESS_ATTEMPTS failed: ${error.javaClass.simpleName} ${error.message}")
                        if (attempt < WIRELESS_ATTEMPTS && android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(WIRELESS_RETRY_MS)
                    }
                }
            } finally {
                wirelessRunning = false
                if (!connected && reconnectRounds > 0 && !stopRequested) {
                    // Era una riconnessione dopo una caduta e i tre tentativi sono falliti: altro giro, con l'attesa più lunga
                    scheduleReconnect(address)
                } else if (current == null && !AppSettings.directDevServer.value) {
                    // Tre tentativi falliti e nessuna sessione: niente da tenere acceso
                    stopSelf()
                }
            }
        }, "carweb-direct-wireless").start()
    }

    /** Un'autoradio con il cavo: la connessione nuova prende il posto di quella vecchia. */
    @Synchronized
    private fun startUsb(accessory: UsbAccessory) {
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        if (!UsbAccessoryTransport.isAndroidAuto(accessory)) {
            AppLog.i(TAG, "usb accessory ignored: not an Android Auto head unit")
            return
        }
        val transport = try {
            UsbAccessoryTransport(manager, accessory)
        } catch (error: Exception) {
            AppLog.w(TAG, "usb accessory not opened: ${error.javaClass.simpleName} ${error.message}")
            return
        }
        AppLog.i(TAG, "head unit connected over USB")
        begin(transport)
    }

    /** L'auto wireless della sessione in corso (null con il cavo o la prova da PC): serve a riconnettere se il collegamento cade. */
    @Volatile
    private var sessionWireless: String? = null

    @Volatile
    private var reconnectRounds = 0

    /**
     * Il collegamento è caduto (Wi-Fi o Bluetooth) senza che l'abbiamo chiuso noi: si riprova con attese crescenti (10, 20, 40,
     * 60, 60 s). Si smette se il Bluetooth dell'auto non è più collegato (auto spenta: al prossimo collegamento riparte da sé),
     * se la modalità diretta è spenta o se l'utente ha toccato «Disconnetti».
     */
    private fun scheduleReconnect(address: String) {
        if (stopRequested || !AppSettings.directMode.value || wirelessRunning) return
        if (reconnectRounds >= RECONNECT_WAITS_S.size) {
            AppLog.i(TAG, "wireless: reconnection given up after $reconnectRounds rounds")
            stopSelf()
            return
        }
        val wait = RECONNECT_WAITS_S[reconnectRounds++]
        Thread({
            try {
                Thread.sleep(wait * 1000L)
            } catch (_: InterruptedException) {
                return@Thread
            }
            if (stopRequested || !AppSettings.directMode.value || current != null) return@Thread
            val device = runCatching { getSystemService(BluetoothManager::class.java)?.adapter?.getRemoteDevice(address) }.getOrNull()
            val btUp = device != null && WirelessConnector.isConnected(device)
            if (!btUp) {
                AppLog.i(TAG, "wireless: the car's Bluetooth is not connected, no reconnection (next Bluetooth connection starts it)")
                if (!wirelessRunning && current == null && !AppSettings.directDevServer.value) stopSelf()
                return@Thread
            }
            AppLog.i(TAG, "wireless: reconnecting (round $reconnectRounds)")
            connectWireless(address)
        }, "carweb-direct-reconnect").start()
    }

    @Synchronized
    private fun begin(transport: net.prototux.aare.aap.Transport, wirelessAddress: String? = null) {
        current?.stop()
        sessionWireless = wirelessAddress
        DirectState.connectedCarAddress = wirelessAddress
        DirectSession(this, transport, identity()) { ended ->
            if (current === ended) current = null
            val dropped = sessionWireless
            if (dropped != null && current == null && !stopRequested) {
                if (immediateReconnect) {
                    immediateReconnect = false
                    connectWireless(dropped)
                } else {
                    scheduleReconnect(dropped)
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
    }

    override fun onDestroy() {
        stopServer()
        ProjectionAudio.releaseRef()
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
                android.util.Log.i("DirectModeService", "foreground with the screen sharing type")
                ProjectionAudio.adopt(this)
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
                android.util.Log.i("DirectModeService", "foreground with the microphone type")
            } catch (error: Exception) {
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
        private const val TAG = "DirectMode"
        private const val CHANNEL = "direct_mode"
        private const val NOTIFICATION_ID = 7310
        const val SOCKET_NAME = "carweb_hu"
        const val LOOPBACK_PORT = 5277

        const val EXTRA_WIRELESS = "wireless_address"
        const val ACTION_STOP = "com.fcaronte.aabrowser.direct.STOP"
        const val ACTION_REFRESH_AUDIO = "com.fcaronte.aabrowser.direct.REFRESH_AUDIO"
        const val ACTION_RECONNECT_NOW = "com.fcaronte.aabrowser.direct.RECONNECT_NOW"
        // CarWeb: WIRELESS_ATTEMPTS resta solo un tetto di sicurezza (vedi WIRELESS_DEADLINE_MS qui sotto, che di
        // solito ferma il giro prima): con un tentativo che fallisce da solo in 2-3 s, 20 tentativi duravano in
        // realtà 45-65 s, non bastanti perché un tocco solo su «Connetti» vincesse la gara con Android Auto quanto
        // bastava premerlo più volte (richiesta dell'utente, 04/12/2026: un tocco solo, senza spam)
        private const val WIRELESS_ATTEMPTS = 200
        private const val WIRELESS_RETRY_MS = 300L
        // Un giro di «Connetti» (a mano o automatico) prova per questo tempo prima di arrendersi
        private const val WIRELESS_DEADLINE_MS = 90_000L
        private val RECONNECT_WAITS_S = intArrayOf(10, 20, 40, 60, 60)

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
            settingsReconnectHandler.postDelayed({ reconnectNow(app) }, settingsReconnectToken, SETTINGS_RECONNECT_DEBOUNCE_MS)
        }

        /** Chiamata da [DirectUsbActivity]: l'autoradio ha portato il telefono in modalità accessorio. */
        fun startUsb(context: Context, accessory: UsbAccessory) {
            val app = context.applicationContext
            if (!AppSettings.directMode.value) return
            try {
                app.startForegroundService(Intent(app, DirectModeService::class.java).putExtra(UsbManager.EXTRA_ACCESSORY, accessory))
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
