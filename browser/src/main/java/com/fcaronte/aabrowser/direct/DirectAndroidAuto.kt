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

    /** Con Shizuku: disattiva o riattiva. [onResult] riceve (riuscito, motivo). */
    fun setEnabled(context: Context, enabled: Boolean, onResult: (Boolean, String) -> Unit) =
        ShizukuAppBridge.setAndroidAutoEnabled(context, enabled, onResult)
}
