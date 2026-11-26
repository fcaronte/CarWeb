package com.fcaronte.aabrowser.direct

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.IntentCompat
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.utils.AppLog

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
        AppLog.i("DirectMode", "the chosen head unit connected over Bluetooth: starting the wireless link")
        DirectModeService.connectWireless(context, chosen)
    }
}
