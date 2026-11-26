package com.fcaronte.aabrowser.direct

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.LocalServerSocket
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.utils.AppLog
import net.prototux.aare.aap.PhoneIdentity
import net.prototux.aare.aap.cert.SelfSignedCertificate

/**
 * La modalità diretta (CarWeb prende il posto di Android Auto sul telefono): tiene le connessioni con l'autoradio. Per ora
 * (tappa M1) c'è solo il server di sviluppo: un socket locale `carweb_hu` che si raggiunge dal computer con
 *
 *     adb forward tcp:5277 localabstract:carweb_hu
 *
 * e a cui si collega una autoradio da scrivania (il DHU di Google, l'Open Head Unit) su localhost:5277. Il socket è locale, non
 * di rete: lo vede solo chi ha adb sul telefono. L'USB e il wireless arrivano nelle tappe dopo.
 */
class DirectModeService : Service() {
    private var server: LocalServerSocket? = null
    private var acceptThread: Thread? = null
    private var current: DirectSession? = null
    private val identity: PhoneIdentity by lazy {
        // Un certificato nostro, come il «telefono» da scrivania di AARE: va bene per le autoradio di prova. Quello di Google
        // per le auto vere arriva con il menu dei certificati (tappa M3)
        SelfSignedCertificate.generate("CarWeb").let { PhoneIdentity(it.certificate, it.keyPair.private) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!AppSettings.directMode.value || !AppSettings.directDevServer.value) {
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        startServer()
        return START_STICKY
    }

    override fun onDestroy() {
        stopServer()
        super.onDestroy()
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.direct_channel_name), NotificationManager.IMPORTANCE_LOW)
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle(getString(R.string.direct_notification_title))
            .setContentText(getString(R.string.direct_notification_text))
            .setSmallIcon(R.drawable.ic_notification_car)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    @Synchronized
    private fun startServer() {
        if (acceptThread != null) return
        val socket = try {
            LocalServerSocket(SOCKET_NAME)
        } catch (error: Exception) {
            AppLog.w(TAG, "cannot listen: ${error.javaClass.simpleName} ${error.message}")
            stopSelf()
            return
        }
        server = socket
        acceptThread = Thread({
            AppLog.i(TAG, "development head-unit server listening on @$SOCKET_NAME")
            while (true) {
                val client = try {
                    socket.accept()
                } catch (_: Exception) {
                    break
                }
                AppLog.i(TAG, "head unit connected")
                // Una connessione alla volta: quella nuova prende il posto della vecchia
                current?.stop()
                DirectSession(this, LocalSocketTransport(client), identity) { ended ->
                    if (current === ended) current = null
                }.also {
                    current = it
                    it.start()
                }
            }
        }, "carweb-direct-accept").also { it.start() }
    }

    @Synchronized
    private fun stopServer() {
        runCatching { current?.stop() }
        current = null
        runCatching { server?.close() }
        server = null
        acceptThread = null
    }

    companion object {
        private const val TAG = "DirectMode"
        private const val CHANNEL = "direct_mode"
        private const val NOTIFICATION_ID = 7310
        const val SOCKET_NAME = "carweb_hu"

        /** Avvia o ferma il servizio secondo le impostazioni (all'avvio dell'app e a ogni cambio). */
        fun apply(context: Context) {
            val app = context.applicationContext
            val intent = Intent(app, DirectModeService::class.java)
            if (AppSettings.directMode.value && AppSettings.directDevServer.value) {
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
