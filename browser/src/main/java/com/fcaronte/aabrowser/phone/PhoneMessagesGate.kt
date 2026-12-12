package com.fcaronte.aabrowser.phone

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import androidx.car.app.connection.CarConnection
import com.fcaronte.aabrowser.direct.DirectState
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.utils.DiagnosticLog

/**
 * Collega [MessageListener] solo quando serve: la funzione è voluta (`AppSettings.phoneAvailable()`) E si è collegati (una
 * sessione diretta, o Android Auto via `CarConnection`). Fuori dall'auto lo si scollega con `requestUnbind()` (dopo
 * [UNBIND_DELAY_MS], per le riconnessioni rapide) e lo si richiede con `requestRebind()`: il permesso «accesso alle
 * notifiche» resta dato. Collegato sempre, Android teneva vivo il processo tutto il giorno (batteria in background).
 * La decisione è in [ListenerPolicy]. Righe `PhoneGate` nel registro, anche in rilascio.
 *
 * Con il processo chiuso nessuno avvisa che l'auto si è collegata: si ricollega all'apertura di CarWeb (e le notifiche
 * ancora nella tendina si rileggono).
 *
 * **Mai spegnere il componente di `MessageListener` con `PackageManager.setComponentEnabledSetting`** (si faceva fino
 * al 05/12/2026): Android toglie il permesso «accesso alle notifiche» stesso quando il componente di un
 * `NotificationListenerService` è disabilitato (log dell'utente del 05/12/2026, `PhoneApi: status: access=false`), e
 * l'utente doveva ridarlo a mano. `requestUnbind()` non lo tocca.
 */
object PhoneMessagesGate {
    private const val TAG = "PhoneGate"
    private const val UNBIND_DELAY_MS = 5 * 60_000L
    private const val REBIND_CHECK_MS = 10_000L
    private const val REBIND_ATTEMPTS = 3

    /** Vero se un messaggio arrivato adesso va mostrato: lo legge [MessageListener]. */
    @Volatile
    var wanted = false
        private set

    private var carConnected: Boolean? = null

    /** Android Auto collegato, null se non si sa ancora. */
    val car: Boolean? get() = carConnected
    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var unbindPending = false
    private var rebindAttempts = 0

    private val unbind = Runnable {
        unbindPending = false
        val listener = MessageListener.instance
        if (!wanted && listener != null) {
            DiagnosticLog.i(TAG, "not in the car: unbinding the notification listener")
            runCatching { listener.requestUnbind() }.onFailure { DiagnosticLog.w(TAG, "requestUnbind failed: ${it.javaClass.simpleName}") }
        }
    }

    // requestRebind non risponde: se poco dopo non è collegato si riprova, poi lo dice il registro
    private val rebindCheck = object : Runnable {
        override fun run() {
            if (!wanted || MessageListener.instance != null) return
            if (rebindAttempts >= REBIND_ATTEMPTS) {
                DiagnosticLog.w(TAG, "the notification listener did not bind after $rebindAttempts requests")
                return
            }
            requestRebind()
        }
    }

    /** All'avvio dell'app: segue il collegamento ad Android Auto finché il processo è vivo. */
    fun watch(app: Application) {
        appContext = app
        ensureEnabled(app)
        if (AppSettings.phoneAlerts.value && AppSettings.phoneAlertsAsNotification.value) CarMessageNotification.createChannel(app)
        CarConnection(app).type.observeForever { type ->
            carConnected = type != CarConnection.CONNECTION_TYPE_NOT_CONNECTED
            // Fuori dall'auto non resta nessuna notifica nostra dei messaggi
            if (carConnected == false) CarMessageNotification.clearAll(app)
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
        appContext = context.applicationContext
        if (Looper.myLooper() == Looper.getMainLooper()) apply() else main.post { apply() }
    }

    /** [MessageListener] si è collegato o scollegato. */
    fun listenerChanged() {
        main.post {
            if (MessageListener.instance != null) rebindAttempts = 0
            apply()
        }
    }

    private fun apply() {
        val app = appContext ?: return
        val decision = ListenerPolicy.wanted(AppSettings.phoneAvailable(), carConnected, DirectState.active.value)
        val before = wanted
        wanted = decision == true
        if (wanted != before) DiagnosticLog.i(TAG, "wanted=$wanted (car=$carConnected, direct=${DirectState.active.value})")
        if (wanted && !before) {
            rebindAttempts = 0
            // Ancora collegato (riconnessione prima dello scollegamento): quello arrivato nel frattempo è nella tendina
            MessageListener.instance?.readActive()
            PhoneCalls.resumeWatching()
        }
        when (ListenerPolicy.action(decision, MessageListener.instance != null)) {
            ListenerPolicy.Action.REBIND -> {
                cancelUnbind()
                // Una richiesta alla volta: le altre le fa il controllo
                if (rebindAttempts == 0 && PhoneApi.hasAccess(app)) requestRebind()
            }

            ListenerPolicy.Action.KEEP -> cancelUnbind()
            ListenerPolicy.Action.UNBIND_LATER -> if (!unbindPending) {
                unbindPending = true
                main.postDelayed(unbind, UNBIND_DELAY_MS)
            }

            ListenerPolicy.Action.NONE -> if (decision == false) cancelUnbind()
        }
    }

    private fun cancelUnbind() {
        unbindPending = false
        main.removeCallbacks(unbind)
    }

    private fun requestRebind() {
        val app = appContext ?: return
        rebindAttempts++
        DiagnosticLog.i(TAG, "binding the notification listener (request $rebindAttempts)")
        runCatching { NotificationListenerService.requestRebind(ComponentName(app, MessageListener::class.java)) }
            .onFailure { DiagnosticLog.w(TAG, "requestRebind failed: ${it.javaClass.simpleName}") }
        main.removeCallbacks(rebindCheck)
        main.postDelayed(rebindCheck, REBIND_CHECK_MS)
    }
}
