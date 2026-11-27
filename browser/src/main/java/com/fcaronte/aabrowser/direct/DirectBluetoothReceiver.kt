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
        val chosen = AppSettings.directWirelessDevice.value
        if (chosen.isEmpty()) return
        val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        if (!device.address.equals(chosen, ignoreCase = true)) return
        Log.i("DirectMode", "the chosen head unit connected over Bluetooth: starting the wireless link")
        if (DirectModeService.connectWireless(context, chosen)) return
        // Dallo sfondo Android rifiuta il servizio in primo piano: con Shizuku la shell apre un'attività visibile che lo avvia
        // (stesso trucco della schermata di attesa), così si parte prima di Android Auto
        if (ShizukuManager.status(context) == ShizukuManager.Status.READY) {
            Log.i("DirectMode", "background start refused: asking the shell to open the connect screen")
            ShizukuAppBridge.startOnPhone(context, ComponentName(context, DirectConnectActivity::class.java))
        } else {
            Log.i("DirectMode", "background start refused and Shizuku is not ready: use the shortcut or Connect now")
        }
    }
}
