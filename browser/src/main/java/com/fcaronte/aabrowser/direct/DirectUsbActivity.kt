package com.fcaronte.aabrowser.direct

import android.app.Activity
import android.content.Intent
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Bundle
import androidx.core.content.IntentCompat
import com.fcaronte.aabrowser.utils.AppLog

/**
 * Riceve USB_ACCESSORY_ATTACHED quando l'autoradio porta il telefono in modalità accessorio, passa l'accessorio al servizio e
 * sparisce (Android consegna l'accessorio, con il permesso già dato, solo alle attività). Da AARE (UsbAccessoryActivity).
 */
class DirectUsbActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        forward(intent)
        finish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        forward(intent)
        finish()
    }

    private fun forward(intent: Intent?) {
        // L'attività è esportata (la apre il sistema): da un'altra app non deve far partire niente. Conta solo l'evento vero del
        // sistema e un accessorio per cui l'app ha il permesso (un oggetto costruito da un'altra app non ce l'ha)
        // Una riga per ogni uscita (solo valori): al 22/12/2026 una sessione USB non è partita e il registro non diceva dove
        if (intent?.action != UsbManager.ACTION_USB_ACCESSORY_ATTACHED) {
            AppLog.i("DirectMode", "usb attach: ignored, not the system's accessory event")
            return
        }
        val accessory = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)
        if (accessory == null) {
            AppLog.i("DirectMode", "usb attach: no accessory in the intent")
            return
        }
        val manager = getSystemService(UsbManager::class.java)
        if (manager == null || !manager.hasPermission(accessory)) {
            AppLog.i("DirectMode", "usb attach: no permission for the accessory")
            return
        }
        AppLog.i("DirectMode", "usb attach: accessory handed to the service")
        DirectModeService.startUsb(this, accessory)
    }
}
