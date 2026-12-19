package com.fcaronte.aabrowser.direct

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.IntentCompat
import com.fcaronte.aabrowser.settings.AppSettings
import android.content.ComponentName
import android.util.Log
import com.fcaronte.aabrowser.smartphone.ShizukuAppBridge
import com.fcaronte.aabrowser.smartphone.ShizukuManager

/**
 * Il Bluetooth si collega all'autoradio scelta (nelle Impostazioni, modalità diretta wireless): parte il collegamento. Android può
 * rifiutare l'avvio di un servizio dallo sfondo: il tasto «Collega ora» resta la strada sicura.
 */
class DirectBluetoothReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_CONNECTED) return
        AppSettings.init(context.applicationContext)
        // Righe in rilascio, senza nomi né indirizzi: dicono perché il collegamento da solo è partito o no
        if (!AppSettings.directMode.value) {
            Log.i("DirectMode", "bluetooth connected: direct mode is off, nothing to do")
            return
        }
        val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val offers = runCatching { com.fcaronte.aabrowser.direct.wireless.WirelessConnector.isHeadUnit(device) }.getOrDefault(false)
        val wanted = DirectCars.shouldConnect(device.address, offers)
        Log.i(
            "DirectMode",
            "bluetooth connected: offers wireless Android Auto=$offers, known=${DirectCars.isKnown(device.address)}, " +
                "chosen=${device.address.equals(AppSettings.directWirelessDevice.value, ignoreCase = true)}, " +
                "learn=${AppSettings.directWirelessLearn.value} -> ${if (wanted) "connect" else "ignored"}"
        )
        if (!wanted) {
            // Con il cavo l'auto non è «da collegare» via wireless, ma Android Auto va spento ora, prima che si inserisca
            if (DirectCars.isKnown(device.address)) {
                val pending = goAsync()
                DirectAndroidAuto.disableForConnection(context) { runCatching { pending.finish() } }
            }
            return
        }
        // Accodato prima dell'apertura della schermata di collegamento: la shell esegue in ordine
        DirectAndroidAuto.disableForConnection(context)
        val chosen = device.address
        DirectCars.setPending(chosen)
        // Con Shizuku la shell apre una schermata visibile (trasparente) che avvia il collegamento: un servizio avviato da lì può
        // avere il tipo «microfono», uno avviato dallo sfondo no, e senza il riconoscimento vocale dà errore (permessi).
        if (ShizukuManager.status(context) == ShizukuManager.Status.READY) {
            Log.i("DirectMode", "asking the shell to open the connect screen (the service then starts with the microphone)")
            // Il collegamento con Shizuku e la richiesta alla shell durano qualche secondo: senza goAsync il sistema può fermare il
            // processo appena finito onReceive, e la schermata non si apre mai
            val pending = goAsync()
            val handler = android.os.Handler(android.os.Looper.getMainLooper())
            var finished = false
            val finish = {
                if (!finished) {
                    finished = true
                    runCatching { pending.finish() }
                }
            }
            handler.postDelayed({ finish() }, 9_000L)
            ShizukuAppBridge.startOnPhone(context, ComponentName(context, DirectConnectActivity::class.java)) { ok, reason ->
                Log.i("DirectMode", "the shell opened the connect screen: ${if (ok) "yes" else "NO ($reason)"}")
                // Se la shell non ce l'ha fatta si prova lo stesso dallo sfondo (Android può rifiutarlo: resta il tasto «Collega auto»)
                if (!ok && !DirectModeService.connectWireless(context, chosen)) {
                    Log.i("DirectMode", "background start refused: use the shortcut or Connect now")
                }
                finish()
            }
            return
        }
        // Senza Shizuku l'audio ha bisogno del consenso alla condivisione dello schermo, che si dà solo con un tocco sul telefono:
        // una notifica («Tocca per collegare»), che apre la schermata del consenso
        if (DirectConnectActivity.needsScreenSharing(context)) {
            if (AutoScreenShare.active(context)) {
                // Coi due permessi il consenso arriva da solo: si apre subito. La notifica resta di riserva (un avvio dallo sfondo
                // rifiutato non dà errore) e la toglie la schermata quando si apre
                com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "no Shizuku, screen sharing already allowed: connecting by itself")
                notifyTapToConnect(context)
                context.startActivity(
                    android.content.Intent(context, DirectConnectActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                return
            }
            Log.i("DirectMode", "no Shizuku: asking the user to tap the notification (screen sharing for the audio)")
            notifyTapToConnect(context)
            return
        }
        if (!DirectModeService.connectWireless(context, chosen)) {
            Log.i("DirectMode", "background start refused and Shizuku is not ready: use the shortcut or Connect now")
        }
    }

    /** «Auto collegata: tocca per collegare e scegli Tutto lo schermo»: apre [DirectConnectActivity], che chiede il consenso. */
    @android.annotation.SuppressLint("MissingPermission") // POST_NOTIFICATIONS: senza, la notifica non compare e resta il tasto «Collega auto»
    private fun notifyTapToConnect(context: Context) {
        val manager = context.getSystemService(android.app.NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            android.app.NotificationChannel(TAP_CHANNEL, context.getString(com.fcaronte.aabrowser.R.string.direct_tap_channel), android.app.NotificationManager.IMPORTANCE_HIGH)
        )
        val open = android.app.PendingIntent.getActivity(
            context, 0, android.content.Intent(context, DirectConnectActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = androidx.core.app.NotificationCompat.Builder(context, TAP_CHANNEL)
            .setContentTitle(context.getString(com.fcaronte.aabrowser.R.string.direct_tap_title))
            .setContentText(context.getString(com.fcaronte.aabrowser.R.string.direct_tap_text))
            .setSmallIcon(com.fcaronte.aabrowser.R.drawable.ic_notification_car)
            .setAutoCancel(true)
            .setContentIntent(open)
            .setCategory(androidx.core.app.NotificationCompat.CATEGORY_CALL)
            .setFullScreenIntent(open, true)
            .build()
        manager.notify(TAP_NOTIFICATION_ID, notification)
    }

    companion object {
        private const val TAP_CHANNEL = "direct_tap"
        const val TAP_NOTIFICATION_ID = 7311
    }
}
