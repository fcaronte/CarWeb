// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import android.app.AppOpsManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.provider.Settings

/**
 * Modalità diretta senza Shizuku, senza tocchi: con due permessi che solo la shell dà (una volta: restano dopo il riavvio, si
 * perdono disinstallando) Android concede la condivisione dello schermo senza finestra (PROJECT_MEDIA) e CarWeb può aprirsi
 * dallo sfondo al collegamento Bluetooth (SYSTEM_ALERT_WINDOW).
 */
object AutoScreenShare {
    // La costante è nascosta nell'SDK, il nome è quello del sistema
    private const val PROJECT_MEDIA = "android:project_media"

    fun active(context: Context): Boolean = Settings.canDrawOverlays(context) && projectionAllowed(context)

    fun projectionAllowed(context: Context): Boolean = runCatching {
        val ops = context.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(PROJECT_MEDIA, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION") ops.checkOpNoThrow(PROJECT_MEDIA, Process.myUid(), context.packageName)
        }
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    /** I comandi da dare a mano: così in un terminale con Shizuku, da un PC con «adb shell» davanti. */
    fun commands(context: Context): String =
        listOf("PROJECT_MEDIA", "SYSTEM_ALERT_WINDOW").joinToString("\n") { "appops set ${context.packageName} $it allow" }
}
