// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import com.fcaronte.aabrowser.R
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
        // Senza questo, con lo schermo bloccato o spento l'attività resta in coda dietro il blocco schermo (o il
        // telefono addormentato) e il collegamento parte solo quando l'utente sblocca per conto suo (segnalato
        // dall'utente, 06/12/2026: "devo sbloccare il telefono per farlo partire quasi a primo colpo"); stesso
        // schema già usato da `StandbyActivity`/`MainActivity` per le attività aperte dalla shell mentre è bloccato
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        AppSettings.init(applicationContext)
        getSystemService(android.app.NotificationManager::class.java)?.cancel(DirectBluetoothReceiver.TAP_NOTIFICATION_ID)
        val chosen = DirectCars.target().orEmpty()
        // Con il cavo già collegato (22/12/2026: l'accessorio c'è ma nessuno l'ha aperto, o Android Auto l'ha lasciato) lo si apre
        // adesso, senza bisogno di un'autoradio Bluetooth scelta. Da shell: am start -n <pacchetto>/.direct.DirectConnectActivity
        val usb = if (AppSettings.directMode.value) DirectModeService.attachedUsbAccessory(this) else null
        if (usb != null) {
            Log.i("DirectMode", "connect shortcut: a USB accessory is attached, opening it")
            toast(R.string.direct_usb_connecting)
            DirectModeService.startUsb(this, usb, manual = true)
        } else if (!AppSettings.directMode.value || chosen.isEmpty()) {
            Log.i("DirectMode", "connect shortcut: direct mode off or no head unit chosen")
            // Dal tasto rapido o dai pannelli rapidi senza configurazione non succederebbe niente, senza dire perché
            toast(if (!AppSettings.directMode.value) R.string.direct_tile_off else R.string.direct_wireless_no_device)
        } else {
            toast(R.string.direct_wireless_connecting)
            DirectAndroidAuto.disableForConnection(this)
            if (needsScreenSharing(this)) {
                // Senza Shizuku l'audio passa dalla condivisione dello schermo: prima il consenso, poi il collegamento
                Log.i("DirectMode", "connect shortcut: no Shizuku, asking the screen sharing first")
                startActivity(android.content.Intent(this, DirectProjectionActivity::class.java))
            } else {
                Log.i("DirectMode", "connect shortcut: starting the wireless link")
                DirectModeService.connectWireless(this, chosen)
            }
        }
        finish()
    }

    private fun toast(text: Int) {
        android.widget.Toast.makeText(
            com.fcaronte.aabrowser.settings.AppLocale.wrap(applicationContext), text, android.widget.Toast.LENGTH_SHORT
        ).show()
    }

    companion object {
        /**
         * Vero se Shizuku non è pronto (e non c'è già una condivisione dello schermo attiva): l'audio ha bisogno del consenso.
         * Automatico, senza una scelta a parte: con Shizuku pronto si usa sempre quello.
         */
        fun needsScreenSharing(context: android.content.Context): Boolean =
            com.fcaronte.aabrowser.smartphone.ShizukuManager.status(context) != com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.READY &&
                !ProjectionAudio.isActive()
    }
}
