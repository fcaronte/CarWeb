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

    /**
     * Android Auto disattivato da CarWeb per lasciare il cavo alla modalità diretta, ma serve dentro CarWeb («Android Auto
     * dentro CarWeb»): a collegamento fatto si riattiva (l'accessorio è già di CarWeb) e [takeBack] lo toglie di nuovo alla fine.
     */
    fun lend(context: Context) {
        val app = context.applicationContext
        if (!com.fcaronte.aabrowser.settings.AppSettings.headUnitEnabled.value || !disabledByUs(app) || state(app) != State.DISABLED) return
        if (com.fcaronte.aabrowser.smartphone.ShizukuManager.status(app) != com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.READY) return
        lending.value = true
        ShizukuAppBridge.setAndroidAutoEnabled(app, true) { ok, reason ->
            com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "Android Auto re-enabled for this session=$ok ${if (ok) "" else reason}")
            if (ok) {
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_LENT, true).apply()
                allowNotifications(app)
            }
            lending.value = false
        }
    }

    /** Lo disattiva di nuovo se era stato riattivato da [lend]. */
    fun takeBack(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_LENT, false)) return
        if (com.fcaronte.aabrowser.smartphone.ShizukuManager.status(app) != com.fcaronte.aabrowser.smartphone.ShizukuManager.Status.READY) return
        setEnabled(app, false) { ok, reason ->
            com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "Android Auto disabled again after the session=$ok ${if (ok) "" else reason}")
            if (ok) prefs.edit().putBoolean(KEY_LENT, false).apply()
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
        ShizukuAppBridge.setAndroidAutoEnabled(app, enabled) { ok, reason ->
            // Si ricorda solo quello che abbiamo fatto noi
            if (ok) app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_DISABLED_BY_US, !enabled).apply()
            onResult(ok, reason)
        }
    }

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
