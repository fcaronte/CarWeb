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
        if (!wanted) return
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
        if (!DirectModeService.connectWireless(context, chosen)) {
            Log.i("DirectMode", "background start refused and Shizuku is not ready: use the shortcut or Connect now")
        }
    }
}
