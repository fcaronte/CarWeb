package com.fcaronte.aabrowser.phone

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.car.app.connection.CarConnection
import com.fcaronte.aabrowser.direct.DirectState
import com.fcaronte.aabrowser.settings.AppSettings

/**
 * Se un messaggio arrivato viene mostrato (scheda sull'auto, pagina Messaggi, lettura a voce): solo quando la
 * funzione è voluta (`AppSettings.phoneAvailable()`) E si è davvero collegati (una sessione diretta in corso, o
 * Android Auto classico via `CarConnection`). [MessageListener] legge [wanted] da sé prima di passare una notifica
 * a [MessageStore].
 *
 * **Mai spegnere il componente di `MessageListener` con `PackageManager.setComponentEnabledSetting`** (si faceva fino
 * al 05/12/2026, per lo stesso motivo di sopra): Android toglie il permesso «accesso alle notifiche» stesso quando il
 * componente di un `NotificationListenerService` è disabilitato (non solo lo scollega), proprio come già sapevamo per
 * Android Auto (`DirectAndroidAuto.allowNotifications`, "si perde quando l'app è disattivata") — confermato da un log
 * dell'utente il 05/12/2026 (`PhoneApi: status: access=false` dopo che il gate aveva disabilitato e riabilitato il
 * componente più volte): l'utente doveva riconcedere il permesso a mano dalle Impostazioni di Android, altrimenti
 * NESSUN messaggio arrivava più, nemmeno in auto. Il listener resta sempre acceso (costo di batteria in background,
 * segnalato il 30/11/2026: si accetta, è meglio di rompere la funzione).
 */
object PhoneMessagesGate {
    @Volatile
    var wanted = false
        private set

    @Volatile
    private var carConnected = false

    /** All'avvio dell'app: segue il collegamento ad Android Auto finché il processo è vivo. */
    fun watch(app: Application) {
        ensureEnabled(app)
        CarConnection(app).type.observeForever { type ->
            carConnected = type != CarConnection.CONNECTION_TYPE_NOT_CONNECTED
            update(app)
        }
    }

    /**
     * Rimedio una tantum: le versioni fino al 05/12/2026 potevano aver lasciato il componente di [MessageListener]
     * disabilitato (vedi sopra), e da quel momento Android non lo offre più nemmeno nell'elenco «Accesso alle
     * notifiche» delle Impostazioni (un componente disabilitato non risulta tra i servizi del pacchetto) — l'utente
     * non riusciva a riconcederlo perché CarWeb non compariva più in quell'elenco (segnalato il 05/12/2026). Qui non
     * si spegne mai più nessuno, ma un'installazione che arriva da una versione più vecchia va riportata ENABLED
     * esplicitamente una volta, altrimenti resterebbe disabilitata per sempre (nessun altro codice la tocca più).
     */
    private fun ensureEnabled(context: Context) {
        val component = ComponentName(context, MessageListener::class.java)
        try {
            if (context.packageManager.getComponentEnabledSetting(component) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                context.packageManager.setComponentEnabledSetting(
                    component, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP
                )
            }
        } catch (_: Exception) {
        }
    }

    /** Da chiamare quando cambia qualcosa che conta: le impostazioni del telefono, o l'inizio/fine di una sessione diretta. */
    fun update(context: Context) {
        wanted = AppSettings.phoneAvailable() && (carConnected || DirectState.active.value)
    }
}
