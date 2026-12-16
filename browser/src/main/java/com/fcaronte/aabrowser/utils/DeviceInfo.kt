// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.utils

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.webkit.WebView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Una riga sul telefono per il registro (modello, Android, memoria, WebView): chi manda il log non deve ricordarsi di dirlo, e per i
 * problemi di lentezza serve sapere se è un telefono di fascia bassa. Nessun dato personale.
 */
object DeviceInfo {
    fun line(context: Context): String {
        val memory = ActivityManager.MemoryInfo()
        val manager = context.getSystemService(ActivityManager::class.java)
        manager?.getMemoryInfo(memory)
        val webView = runCatching { WebView.getCurrentWebViewPackage()?.versionName }.getOrNull() ?: "unknown"
        val info = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        val version = info?.versionName ?: "?"
        // Gli APK di prova hanno tutti lo stesso nome e numero: l'ora di installazione dice quale sta girando
        val installed = info?.let { SimpleDateFormat("dd/MM HH:mm", Locale.ROOT).format(Date(it.lastUpdateTime)) } ?: "?"
        return "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), " +
            "RAM ${memory.totalMem / (1024 * 1024)} MB, lowRam=${manager?.isLowRamDevice}, WebView $webView, CarWeb $version (installed $installed)"
    }
}
