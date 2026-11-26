package com.fcaronte.aabrowser.direct

import android.app.Activity
import android.content.Intent
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Bundle
import androidx.core.content.IntentCompat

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
        val accessory = intent?.let { IntentCompat.getParcelableExtra(it, UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java) } ?: return
        DirectModeService.startUsb(this, accessory)
    }
}
