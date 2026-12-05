package com.fcaronte.aabrowser.phone

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.car.app.connection.CarConnection
import com.fcaronte.aabrowser.direct.DirectState
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.utils.AppLog

/**
 * L'accesso alle notifiche (`MessageListener`) resta collegato dal sistema per tutto il tempo in cui il permesso è
 * concesso, anche fuori dall'auto (segnalato dall'utente, 30/11/2026: 13h "in background" nelle statistiche della
 * batteria di Samsung) — è così per qualunque `NotificationListenerService`, non un nostro difetto, ma qui non
 * serve finché non si è davvero in auto. Si spegne/accende il componente (come `CarShareTarget`, stesso trucco:
 * Android scollega da solo un listener il cui componente è disabilitato): acceso solo quando la funzione è voluta
 * (`AppSettings.phoneAvailable()`) E si è davvero collegati (una sessione diretta in corso, o Android Auto classico
 * via `CarConnection`).
 */
object PhoneMessagesGate {
    private const val TAG = "PhoneMessagesGate"

    @Volatile
    private var carConnected = false

    /** All'avvio dell'app: segue il collegamento ad Android Auto finché il processo è vivo. */
    fun watch(app: Application) {
        CarConnection(app).type.observeForever { type ->
            carConnected = type != CarConnection.CONNECTION_TYPE_NOT_CONNECTED
            update(app)
        }
    }

    /** Da chiamare quando cambia qualcosa che conta: le impostazioni del telefono, o l'inizio/fine di una sessione diretta. */
    fun update(context: Context) {
        val wanted = AppSettings.phoneAvailable() && (carConnected || DirectState.active.value)
        setEnabled(context, wanted)
    }

    private fun setEnabled(context: Context, enabled: Boolean) {
        val component = ComponentName(context, MessageListener::class.java)
        val state = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            // DEFAULT non spegne niente: il manifest non dichiara android:enabled, quindi il default è "acceso"
            // (a differenza di CarShareTarget, la cui activity è spenta nel manifest) — serve DISABLED esplicito
            // (05/12/2026, segnalato dall'utente: sentiva ancora il suono dei messaggi fuori dall'auto)
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        try {
            if (context.packageManager.getComponentEnabledSetting(component) != state) {
                context.packageManager.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
                AppLog.d(TAG, "notification listener enabled=$enabled")
            }
        } catch (error: Exception) {
            AppLog.w(TAG, "notification listener not updated: ${error.javaClass.simpleName}")
        }
    }
}
