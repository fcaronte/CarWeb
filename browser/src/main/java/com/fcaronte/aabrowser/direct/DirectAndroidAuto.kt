package com.fcaronte.aabrowser.direct

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import com.fcaronte.aabrowser.smartphone.ShizukuAppBridge

/**
 * Android Auto e CarWeb in modalità diretta vogliono lo stesso accessorio USB: Android chiede quale usare («Sempre» sceglie CarWeb).
 * Questo è l'aiuto per chi vuole toglierlo di mezzo: lo stato, le sue impostazioni di sistema e, con Shizuku, la disattivazione
 * (reversibile: `pm disable-user` / `pm enable`; non si disinstalla e non si toccano i suoi dati).
 */
object DirectAndroidAuto {
    const val PACKAGE = "com.google.android.projection.gearhead"

    enum class State { MISSING, ENABLED, DISABLED }

    fun state(context: Context): State = try {
        val setting = context.packageManager.getApplicationEnabledSetting(PACKAGE)
        if (setting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER || setting == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) State.DISABLED
        else State.ENABLED
    } catch (_: Exception) {
        State.MISSING
    }

    /** Sospeso (ibernato): resta installato e con i suoi permessi, ma non parte. */
    fun suspended(context: Context): Boolean = try {
        android.os.Build.VERSION.SDK_INT >= 29 && context.packageManager.isPackageSuspended(PACKAGE)
    } catch (_: Exception) {
        false
    }

    /** I tasti «Sospendi» e «Annulla sospensione»: è una scelta dell'utente, lo spegnimento temporaneo non la tocca più. */
    fun setSuspended(context: Context, suspended: Boolean, onResult: (Boolean, String) -> Unit) {
        val app = context.applicationContext
        ShizukuAppBridge.setAndroidAutoSuspended(app, suspended) { ok, reason ->
            com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "Android Auto suspended by hand=$suspended ok=$ok ${if (ok) "" else reason}")
            if (ok) app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_SUSPENDED, false).putBoolean(KEY_TEMPORARY, false).putBoolean(KEY_WOKEN, false).apply()
            onResult(ok, reason)
        }
    }

    /** Le impostazioni di sistema dell'app (Apri per impostazione predefinita, Disattiva). Solo dal telefono. */
    fun openSystemSettings(context: Context): Boolean = try {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$PACKAGE")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (_: Exception) {
        false
    }

    /**
     * Riattiva l'accesso alle notifiche di Android Auto (si perde quando l'app è disattivata). Il servizio si cerca tra quelli
     * dell'app (`NotificationListenerService`), il nome non è scritto qui; serve Shizuku. Il risultato va nel registro.
     */
    fun allowNotifications(context: Context) {
        val app = context.applicationContext
        val service = try {
            app.packageManager.queryIntentServices(
                Intent("android.service.notification.NotificationListenerService").setPackage(PACKAGE), 0
            ).firstOrNull()?.serviceInfo
        } catch (_: Exception) {
            null
        }
        if (service == null) {
            com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "Android Auto notification access: no listener service found")
            return
        }
        ShizukuAppBridge.allowNotificationListener(app, "$PACKAGE/${service.name}") { ok, reason ->
            com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "Android Auto notification access re-granted=$ok ${if (ok) "" else reason}")
        }
    }

    private const val KEY_LENT = "lent_for_session"

    /** Vero mentre si sta riattivando: la scheda di Android Auto aspetta prima di accendere il server. */
    val lending = androidx.compose.runtime.mutableStateOf(false)

    private const val WAIT_STEP_MS = 500L
    private const val WAIT_STEPS = 40
    private const val LEND_ATTEMPTS = 3

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var waiting: Runnable? = null

    /**
     * Esegue [action] appena Shizuku risponde. Collegando il cavo sparisce per qualche secondo (log del 19/12/2026):
     * senza aspettarlo Android Auto restava disattivato. Vale solo l'ultima richiesta: la fine della sessione
     * annulla l'attesa dell'inizio, e viceversa. Dopo 20 secondi si rinuncia ([onGiveUp]).
     */
    private fun whenShizukuReady(app: Context, onGiveUp: () -> Unit, action: () -> Unit) {
        handler.post {
            waiting?.let { handler.removeCallbacks(it) }
            var left = WAIT_STEPS
            val check = object : Runnable {
                override fun run() {
                    if (com.fcaronte.aabrowser.smartphone.ShizukuManager.status(app) != com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.READY) {
                        if (left-- > 0) handler.postDelayed(this, WAIT_STEP_MS)
                        else onGiveUp()
                        return
                    }
                    action()
                }
            }
            waiting = check
            check.run()
        }
    }

    /**
     * Android Auto disattivato da CarWeb per lasciare il cavo alla modalità diretta, ma serve dentro CarWeb («Android Auto
     * dentro CarWeb»): a collegamento fatto si riattiva (l'accessorio è già di CarWeb) e [takeBack] lo toglie di nuovo alla fine.
     */
    fun lend(context: Context) {
        val app = context.applicationContext
        if (!com.fcaronte.aabrowser.settings.AppSettings.headUnitEnabled.value || !disabledByUs(app) || state(app) != State.DISABLED) return
        lending.value = true
        enableForSession(app, LEND_ATTEMPTS)
    }

    private fun enableForSession(app: Context, attempts: Int) {
        whenShizukuReady(app, onGiveUp = {
            com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "Android Auto not re-enabled: Shizuku not ready")
            lending.value = false
        }) {
            ShizukuAppBridge.setAndroidAutoEnabled(app, true) { ok, reason ->
                com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "Android Auto re-enabled for this session=$ok ${if (ok) "" else reason}")
                // La sessione è finita nel frattempo ([takeBack] spegne [lending]): niente altri tentativi
                if (!ok && attempts > 1 && lending.value) {
                    enableForSession(app, attempts - 1)
                    return@setAndroidAutoEnabled
                }
                if (ok) {
                    app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_LENT, true).apply()
                    allowNotifications(app)
                }
                lending.value = false
            }
        }
    }

    private var lastRevive = 0L

    /**
     * La scheda di Android Auto non riesce ad aprire la sua schermata («class not found», -92): Android Auto è spento o sospeso
     * (utente, 25/12/2026: dopo l'opzione che lo spegne per collegare, restava spento e il server non partiva per 2 minuti). Lo si
     * riaccende subito (con Shizuku), come [lend]; a sessione finita [takeBack] lo rimette com'era. Non più di una volta al minuto.
     */
    fun reviveForTab(context: Context) {
        val app = context.applicationContext
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastRevive < 60_000L || lending.value) return
        handler.post {
            when {
                state(app) == State.DISABLED -> {
                    lastRevive = now
                    com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "Android Auto is disabled and the tab needs it: turning it on")
                    lending.value = true
                    enableForSession(app, LEND_ATTEMPTS)
                }
                suspended(app) -> {
                    lastRevive = now
                    com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "Android Auto is suspended and the tab needs it: waking it")
                    wake(app)
                }
            }
        }
    }

    // Android Auto era sospeso e CarWeb l'ha risvegliato per mostrarlo al suo interno: poi torna sospeso
    private const val KEY_WOKEN = "woken_from_suspension"

    /** Aprendo «Android Auto dentro CarWeb» con Android Auto sospeso lo si risveglia; [sleepAgain] lo rimette come prima. */
    fun wake(context: Context) {
        val app = context.applicationContext
        if (!suspended(app)) return
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Sospeso dallo spegnimento temporaneo: ci pensa [endTemporary]
        if (prefs.getBoolean(KEY_SUSPENDED, false)) return
        lending.value = true
        whenShizukuReady(app, onGiveUp = { lending.value = false }) {
            // Il segno prima del comando: se l'app muore nel mezzo lo si risospende comunque
            prefs.edit().putBoolean(KEY_WOKEN, true).apply()
            ShizukuAppBridge.setAndroidAutoSuspended(app, false) { ok, reason ->
                com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "Android Auto woken to show it inside CarWeb=$ok ${if (ok) "" else reason}")
                lending.value = false
            }
        }
    }

    fun woken(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_WOKEN, false)

    /** Risospende Android Auto se l'aveva risvegliato [wake]; [onDone] arriva sempre. */
    fun sleepAgain(context: Context, onDone: () -> Unit = {}) {
        val app = context.applicationContext
        if (!woken(app) || com.fcaronte.aabrowser.smartphone.ShizukuManager.status(app) != com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.READY) return onDone()
        ShizukuAppBridge.setAndroidAutoSuspended(app, true) { ok, reason ->
            com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "Android Auto suspended again=$ok ${if (ok) "" else reason}")
            if (ok) app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_WOKEN, false).apply()
            onDone()
        }
    }

    private const val KEY_TEMPORARY = "temporarily_disabled"
    // Lo spegnimento temporaneo in corso è una sospensione (e non una disattivazione)
    private const val KEY_SUSPENDED = "temporarily_suspended"
    private const val TEMPORARY_TIMEOUT_MS = 90_000L
    private const val STARTUP_DELAY_MS = 10_000L
    private var restore: Runnable? = null

    /**
     * Opzione «disattiva temporaneamente Android Auto»: quando l'auto si fa sentire (Bluetooth, «Collega ora») Android Auto
     * si spegne perché il collegamento vada a CarWeb; torna appena la sessione c'è ([endTemporary]) o dopo 90 secondi senza.
     * Chi l'aveva già disattivato non lo ritrova acceso. [onDone] arriva sempre, anche se non c'era niente da fare.
     */
    fun disableForConnection(context: Context, onDone: () -> Unit = {}) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ours = prefs.getBoolean(KEY_TEMPORARY, false)
        val settings = com.fcaronte.aabrowser.settings.AppSettings
        if (!settings.directMode.value || !settings.directAndroidAutoTemporary.value || DirectState.active.value ||
            state(app) == State.MISSING || (state(app) == State.DISABLED && !ours) || (suspended(app) && !ours) ||
            com.fcaronte.aabrowser.smartphone.ShizukuManager.status(app) != com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.READY
        ) return onDone()
        // Il segno prima del comando: se l'app muore nel mezzo, al prossimo avvio lo si riaccende
        // Acceso adesso: un vecchio segno di [setEnabled] o [lend] non deve rispegnerlo a fine sessione
        prefs.edit().putBoolean(KEY_TEMPORARY, true).apply {
            if (state(app) == State.ENABLED) putBoolean(KEY_DISABLED_BY_US, false).putBoolean(KEY_LENT, false)
        }.apply()
        handler.post {
            restore?.let { handler.removeCallbacks(it) }
            restore = Runnable { endTemporary(app) }.also { handler.postDelayed(it, TEMPORARY_TIMEOUT_MS) }
        }
        // La disattivazione (provata in auto, e senza avvisi di sistema); la sospensione solo per i telefoni che la rifiutano:
        // collegando l'auto Android mostrava «non disponibile, gestita tramite Shell» (utente, 19/12/2026)
        prefs.edit().putBoolean(KEY_SUSPENDED, false).apply()
        ShizukuAppBridge.setAndroidAutoEnabled(app, false) { ok, reason ->
            com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "Android Auto disabled for the connection=$ok ${if (ok) "" else reason}")
            if (ok) {
                onDone()
                return@setAndroidAutoEnabled
            }
            prefs.edit().putBoolean(KEY_SUSPENDED, true).apply()
            ShizukuAppBridge.setAndroidAutoSuspended(app, true) { suspended, why ->
                com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "Android Auto suspended for the connection=$suspended ${if (suspended) "" else why}")
                if (!suspended) prefs.edit().putBoolean(KEY_TEMPORARY, false).putBoolean(KEY_SUSPENDED, false).apply()
                onDone()
            }
        }
    }

    /**
     * All'avvio dell'app si riaccende con calma: se ad avviarla è il Bluetooth dell'auto, [disableForConnection] deve poter
     * annullare questa attesa prima che parta (altrimenti lo riaccendeva subito dopo averlo spento).
     */
    fun endTemporaryLater(context: Context) {
        val app = context.applicationContext
        restore = Runnable { endTemporary(app) }.also { handler.postDelayed(it, STARTUP_DELAY_MS) }
    }

    /** Riaccende Android Auto spento da [disableForConnection]; senza Shizuku riprova per un po', poi al prossimo avvio. */
    fun endTemporary(context: Context, attempts: Int = WAIT_STEPS) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_TEMPORARY, false)) return
        handler.post {
            restore?.let { handler.removeCallbacks(it) }
            val retry = Runnable { endTemporary(app, attempts - 1) }
            restore = retry
            if (com.fcaronte.aabrowser.smartphone.ShizukuManager.status(app) != com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.READY) {
                if (attempts > 0) handler.postDelayed(retry, WAIT_STEP_MS)
                return@post
            }
            // La scheda di Android Auto aspetta che ci sia prima di accendere il server
            lending.value = true
            val suspended = prefs.getBoolean(KEY_SUSPENDED, false)
            val done: (Boolean, String) -> Unit = { ok, reason ->
                com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "Android Auto restored after the connection=$ok suspended=$suspended ${if (ok) "" else reason}")
                lending.value = false
                if (ok) {
                    prefs.edit().putBoolean(KEY_TEMPORARY, false).putBoolean(KEY_SUSPENDED, false).apply()
                    // Solo disattivandolo si perde l'accesso alle notifiche
                    if (!suspended) allowNotifications(app)
                } else if (attempts > WAIT_STEPS - LEND_ATTEMPTS) {
                    endTemporary(app, attempts - 1)
                }
            }
            if (suspended) ShizukuAppBridge.setAndroidAutoSuspended(app, false, done)
            else ShizukuAppBridge.setAndroidAutoEnabled(app, true, done)
        }
    }

    /** Lo disattiva di nuovo se era stato riattivato da [lend]. */
    fun takeBack(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Anche se non c'è niente da togliere: un'attesa di [lend] ancora in corso non deve riattivarlo a sessione finita
        handler.post {
            waiting?.let { handler.removeCallbacks(it) }
            lending.value = false
            sleepAgain(app)
        }
        if (!prefs.getBoolean(KEY_LENT, false)) return
        whenShizukuReady(app, onGiveUp = {
            com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "Android Auto stays enabled after the session: Shizuku not ready")
        }) {
            setEnabled(app, false) { ok, reason ->
                com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "Android Auto disabled again after the session=$ok ${if (ok) "" else reason}")
                if (ok) prefs.edit().putBoolean(KEY_LENT, false).apply()
            }
        }
    }

    private const val PREFS = "direct_aa"
    private const val KEY_DISABLED_BY_US = "disabled_by_us"

    /** Android Auto l'ha disattivato CarWeb (non l'utente): solo allora lo riattiva da sé quando si spegne la modalità diretta. */
    fun disabledByUs(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DISABLED_BY_US, false)

    /** Con Shizuku: disattiva o riattiva. [onResult] riceve (riuscito, motivo). */
    fun setEnabled(context: Context, enabled: Boolean, onResult: (Boolean, String) -> Unit) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_SUSPENDED, false) || (enabled && suspended(app))) {
            ShizukuAppBridge.setAndroidAutoSuspended(app, false) { ok, _ -> if (ok) prefs.edit().putBoolean(KEY_SUSPENDED, false).apply() }
        }
        ShizukuAppBridge.setAndroidAutoEnabled(app, enabled) { ok, reason ->
            // Si ricorda solo quello che abbiamo fatto noi
            if (ok) app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_DISABLED_BY_US, !enabled).putBoolean(KEY_TEMPORARY, false).apply()
            onResult(ok, reason)
        }
    }

    /**
     * Modalità diretta spenta mentre si è collegati in wireless: Android Auto non parte da sé. Spegnendo e
     * riaccendendo il Wi-Fi parte (provato a mano dall'utente, 20/12/2026), lo fa CarWeb con Shizuku, e ci riprova
     * finché Android Auto non risulta collegato. Il Bluetooth no: riavviandolo quello dell'auto restava scollegato.
     * Se l'utente l'ha disattivato o sospeso a mano resta com'è.
     */
    fun wakeForCar(context: Context) {
        val app = context.applicationContext
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        main.post {
            stopWaking?.invoke()
            // Il riavvio del Wi-Fi da sé non si può fare (o non è bastato): almeno si sa cosa fare
            fun tellUser() = android.widget.Toast.makeText(app, com.fcaronte.aabrowser.R.string.direct_aa_restart_wifi, android.widget.Toast.LENGTH_LONG).show()
            if (com.fcaronte.aabrowser.smartphone.ShizukuManager.status(app) != com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.READY) {
                com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "direct mode off: Shizuku not ready, asking the user to restart the Wi-Fi")
                tellUser()
                return@post
            }
            var inCar = false
            val connection = androidx.car.app.connection.CarConnection(app).type
            val observer = androidx.lifecycle.Observer<Int> {
                inCar = it == androidx.car.app.connection.CarConnection.CONNECTION_TYPE_PROJECTION
            }
            connection.observeForever(observer)
            var attempt = 0
            lateinit var next: Runnable
            val stop = {
                main.removeCallbacks(next)
                connection.removeObserver(observer)
                stopWaking = null
            }
            next = Runnable {
                val ready = com.fcaronte.aabrowser.smartphone.ShizukuManager.status(app) == com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.READY
                val why = when {
                    com.fcaronte.aabrowser.settings.AppSettings.directMode.value -> "direct mode is on again"
                    attempt > 0 && inCar -> "Android Auto is connected"
                    attempt >= WAKE_ATTEMPTS -> "no more attempts"
                    state(app) != State.ENABLED || suspended(app) -> "Android Auto is not enabled"
                    // Shizuku può cadere col cambio di rete: si aspetta il giro dopo
                    else -> null
                }
                if (why != null) {
                    com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "direct mode off: Wi-Fi restarts ended after $attempt: $why")
                    stop()
                    if (attempt >= WAKE_ATTEMPTS && !inCar && !com.fcaronte.aabrowser.settings.AppSettings.directMode.value) tellUser()
                    return@Runnable
                }
                attempt++
                val number = attempt
                if (ready) {
                    com.fcaronte.aabrowser.smartphone.ShizukuAppBridge.restartWifi(app) { ok, message ->
                        com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "direct mode off: Wi-Fi restart $number to start Android Auto=$ok $message")
                    }
                } else {
                    com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "direct mode off: Wi-Fi restart $number skipped, Shizuku not ready")
                }
                main.postDelayed(next, WAKE_RETRY_MS)
            }
            stopWaking = stop
            main.postDelayed(next, WAKE_FIRST_MS)
        }
    }

    private var stopWaking: (() -> Unit)? = null
    private const val WAKE_ATTEMPTS = 3
    private const val WAKE_FIRST_MS = 5_000L
    // Dal riavvio ad Android Auto collegato sono passati 23 s: riprovare prima interromperebbe il collegamento
    private const val WAKE_RETRY_MS = 30_000L

    /**
     * Con la modalità diretta spenta, Android Auto torna se l'aveva disattivato CarWeb (serve Shizuku). Se Shizuku non c'è
     * adesso, il segno resta e ci riprova all'avvio dell'app. Chi l'ha disattivato a mano non lo trova riattivato.
     */
    fun restoreIfNeeded(context: Context) {
        val app = context.applicationContext
        if (com.fcaronte.aabrowser.settings.AppSettings.directMode.value || !disabledByUs(app)) return
        if (state(app) != State.DISABLED) {
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_DISABLED_BY_US, false).apply()
            return
        }
        if (com.fcaronte.aabrowser.smartphone.ShizukuManager.status(app) != com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.READY) {
            com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "direct mode off: Android Auto stays disabled until Shizuku is ready")
            return
        }
        setEnabled(app, true) { ok, reason ->
            com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "direct mode off: Android Auto re-enabled=$ok ${if (ok) "" else reason}")
            if (ok) allowNotifications(app)
        }
    }
}
