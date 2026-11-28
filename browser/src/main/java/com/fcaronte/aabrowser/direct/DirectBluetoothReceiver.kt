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
        if (!AppSettings.directMode.value) return
        val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val offers = runCatching { com.fcaronte.aabrowser.direct.wireless.WirelessConnector.isHeadUnit(device) }.getOrDefault(false)
        if (!DirectCars.shouldConnect(device.address, offers)) return
        val chosen = device.address
        DirectCars.setPending(chosen)
        Log.i("DirectMode", "a known or new head unit connected over Bluetooth: starting the wireless link")
        // Con Shizuku la shell apre una schermata visibile (trasparente) che avvia il collegamento: un servizio avviato da lì può
        // avere il tipo «microfono», uno avviato dallo sfondo no, e senza il riconoscimento vocale dà errore (permessi).
        if (ShizukuManager.status(context) == ShizukuManager.Status.READY) {
            Log.i("DirectMode", "asking the shell to open the connect screen (the service then starts with the microphone)")
            ShizukuAppBridge.startOnPhone(context, ComponentName(context, DirectConnectActivity::class.java))
            return
        }
        if (!DirectModeService.connectWireless(context, chosen)) {
            Log.i("DirectMode", "background start refused and Shizuku is not ready: use the shortcut or Connect now")
        }
    }
}
