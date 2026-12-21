// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.voice

import android.content.Context
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.smartphone.ShizukuManager
import com.fcaronte.aabrowser.smartphone.VirtualApps
import java.text.Normalizer

/**
 * «Apri <app>» e «chiedi a <app> …»: trova l'app del telefono dal nome detto, tra quelle con un'icona nel launcher. Si apre sullo
 * schermo dell'auto con Shizuku, come le «Altre App»; senza Shizuku non si fa niente e il chiamante ripiega sul resto.
 */
object VoiceApps {
    class Match(val packageName: String, val label: String, /** La domanda per l'app (solo con «chiedi a»), null se si apre soltanto. */ val text: String?)

    /** Il testo senza accenti, maiuscole, punteggiatura né spazi: «What's App» e «whatsapp» sono lo stesso nome. */
    internal fun key(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").filter { it.isLetterOrDigit() }

    fun available(context: Context): Boolean =
        AppSettings.virtualAppsEnabled.value && ShizukuManager.status(context) == ShizukuManager.Status.READY

    fun resolve(context: Context, plan: VoiceCommands.Plan.App): Match? {
        if (!available(context)) return null
        val apps = VirtualApps.installed(context, includeSystem = true).filter { it.packageName != context.packageName }
        return if (plan.ask) ask(apps, plan.spoken) else open(apps, plan.spoken)
    }

    internal fun open(apps: List<VirtualApps.AppEntry>, spoken: String): Match? {
        val wanted = key(spoken)
        if (wanted.length < 2) return null
        // Il nome uguale vince; poi quello che lo contiene (o è contenuto, se lungo): «apri maps» → «Maps»
        val best = apps.mapNotNull { app ->
            val name = key(app.name)
            when {
                name.isEmpty() -> null
                name == wanted -> app to 3
                name.length >= 4 && wanted.contains(name) -> app to 2
                wanted.length >= 4 && name.contains(wanted) -> app to 1
                else -> null
            }
        }.sortedWith(compareByDescending<Pair<VirtualApps.AppEntry, Int>> { it.second }.thenBy { it.first.name.length }).firstOrNull()
        return best?.first?.let { Match(it.packageName, it.name, null) }
    }

    /** «ChatGPT che tempo fa»: l'app è il nome più lungo con cui comincia il testo; il resto è la domanda. */
    internal fun ask(apps: List<VirtualApps.AppEntry>, spoken: String): Match? {
        val words = spoken.trim().split(Regex("\\s+"))
        for (count in words.size downTo 1) {
            val name = key(words.take(count).joinToString(" "))
            if (name.length < 2) continue
            val app = apps.filter { key(it.name) == name }.minByOrNull { it.name.length } ?: continue
            val question = words.drop(count).joinToString(" ").trim()
            return Match(app.packageName, app.name, question.ifEmpty { null })
        }
        return null
    }
}
