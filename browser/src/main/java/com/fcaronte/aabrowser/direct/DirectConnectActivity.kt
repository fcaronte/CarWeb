// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import android.app.Activity
import android.os.Bundle
import android.util.Log
import com.fcaronte.aabrowser.settings.AppSettings

/**
 * Collega ora l'autoradio scelta (modalità diretta wireless) e sparisce. Serve perché Android non lascia partire un servizio in
 * primo piano dallo sfondo: da un'attività visibile sì. La apre il tasto rapido dell'icona dell'app (pressione lunga) o, con
 * Shizuku, la shell appena il Bluetooth si collega all'autoradio (`DirectBluetoothReceiver`), prima che parta Android Auto.
 */
class DirectConnectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.init(applicationContext)
        val chosen = AppSettings.directWirelessDevice.value
        if (!AppSettings.directMode.value || chosen.isEmpty()) {
            Log.i("DirectMode", "connect shortcut: direct mode off or no head unit chosen")
        } else {
            Log.i("DirectMode", "connect shortcut: starting the wireless link")
            DirectModeService.connectWireless(this, chosen)
        }
        finish()
    }
}
