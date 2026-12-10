// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.phone

import android.content.Context
import android.content.Intent
import android.provider.Telephony
import androidx.core.content.edit

/**
 * Da quali app arrivano i messaggi in auto. Di serie le principali app di messaggi (e quella degli SMS); l'utente ne
 * spegne o ne aggiunge dalle Impostazioni, Telefono e messaggi. Si salvano solo le differenze: le app aggiunte e quelle
 * di serie spente.
 */
object MessageApps {

    val DEFAULTS = setOf(
        "com.whatsapp", "com.whatsapp.w4b",
        "org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram",
        "org.thoughtcrime.securesms",
        "com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.mms",
        "com.facebook.orca", "com.instagram.android", "com.viber.voip", "jp.naver.line.android",
        "com.tencent.mm", "com.discord",
    )

    private const val PREFS = "aa_browser_settings"
    private const val ADDED = "message_apps_added"
    private const val REMOVED = "message_apps_removed"

    /** [shown]: sta nell'elenco delle Impostazioni (accesa, o una delle principali); le altre si aggiungono a parte. */
    class Entry(val app: String, val label: String, val on: Boolean, val shown: Boolean)

    /** Accesa: aggiunta dall'utente, o di serie e non spenta. */
    fun enabled(app: String, defaults: Set<String>, added: Set<String>, removed: Set<String>): Boolean =
        app in added || (app in defaults && app !in removed)

    private fun saved(context: Context, key: String): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null)
            ?.split(',')?.filter { it.isNotEmpty() }?.toSet().orEmpty()

    private fun defaults(context: Context): Set<String> {
        val sms = runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()
        return if (sms == null) DEFAULTS else DEFAULTS + sms
    }

    fun accepts(context: Context, app: String): Boolean =
        enabled(app, defaults(context), saved(context, ADDED), saved(context, REMOVED))

    /** Scelta a mano: di lei valgono tutte le notifiche con un testo, non solo quelle segnate come messaggio. */
    fun isAdded(context: Context, app: String): Boolean = app in saved(context, ADDED)

    fun set(context: Context, app: String, on: Boolean) {
        val isDefault = app in defaults(context)
        val added = saved(context, ADDED).let { if (on && !isDefault) it + app else it - app }
        val removed = saved(context, REMOVED).let { if (!on && isDefault) it + app else it - app }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString(ADDED, added.joinToString(","))
            putString(REMOVED, removed.joinToString(","))
        }
    }

    // I nomi delle app si leggono una volta
    private val labels = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val order = compareByDescending<Entry> { it.on }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }

    /** Vero se è un'app di questo telefono che si può scegliere: installata, con un'icona, e non CarWeb. */
    fun isApp(context: Context, app: String): Boolean =
        app != context.packageName && context.packageManager.getLaunchIntentForPackage(app) != null

    /**
     * Solo le app dell'elenco delle Impostazioni (le principali installate e quelle aggiunte): si guardano una per una,
     * senza leggere tutte le app del telefono, che rallentava l'apertura delle Impostazioni.
     */
    fun shown(context: Context): List<Entry> {
        val packages = context.packageManager
        val defaults = defaults(context)
        val added = saved(context, ADDED)
        val removed = saved(context, REMOVED)
        return (defaults + added).filter { isApp(context, it) }.mapNotNull { app ->
            val label = labels[app] ?: runCatching { packages.getApplicationInfo(app, 0).loadLabel(packages).toString() }
                .getOrNull()?.also { labels[app] = it } ?: return@mapNotNull null
            Entry(app, label, enabled(app, defaults, added, removed), true)
        }.sortedWith(order)
    }

    /** Tutte le app del telefono con un'icona, per «Aggiungi un'app»: prima quelle accese, poi per nome. */
    fun all(context: Context): List<Entry> {
        val packages = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val defaults = defaults(context)
        val added = saved(context, ADDED)
        val removed = saved(context, REMOVED)
        return packages.queryIntentActivities(launcher, 0)
            .distinctBy { it.activityInfo.packageName }
            .filter { it.activityInfo.packageName != context.packageName }
            .map {
                val app = it.activityInfo.packageName
                val label = labels.getOrPut(app) { it.activityInfo.applicationInfo.loadLabel(packages).toString() }
                val on = enabled(app, defaults, added, removed)
                Entry(app, label, on, on || app in defaults)
            }
            .sortedWith(order)
    }
}
