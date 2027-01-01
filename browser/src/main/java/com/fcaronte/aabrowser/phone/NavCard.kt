// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.phone

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.service.notification.StatusBarNotification
import android.view.Gravity
import androidx.compose.runtime.mutableStateOf
import com.fcaronte.aabrowser.direct.DirectState

/**
 * La scheda con la prossima svolta, sullo schermo dell'auto (richiesta degli utenti, 21/12/2026: un'altra app la disegna sopra il
 * video perché Android Auto non lo fa a schermo intero). I dati sono quelli della notifica fissa di Google Maps: la distanza nel
 * titolo, la via nel testo e la freccia nell'icona grande. Waze non li mette nella notifica (solo in Android Auto), quindi con
 * Waze la scheda non compare. Titoli e vie non vanno mai nel registro.
 */
object NavCard {
    class Info(val distance: String, val street: String, val arrow: Bitmap?, val meters: Int?, val pkg: String = "", val instruction: String = "")

    enum class Position(
        val value: String,
        val gravity: Int,
        val isTop: Boolean,
        val isLeft: Boolean,
        val isRight: Boolean
    ) {
        TOP_LEFT("top_left", Gravity.TOP or Gravity.LEFT, true, true, false),
        TOP_CENTER("top_center", Gravity.TOP or Gravity.CENTER_HORIZONTAL, true, false, false),
        TOP_RIGHT("top_right", Gravity.TOP or Gravity.RIGHT, true, false, true),
        BOTTOM_LEFT("bottom_left", Gravity.BOTTOM or Gravity.LEFT, false, true, false),
        BOTTOM_CENTER("bottom_center", Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, false, false, false),
        BOTTOM_RIGHT("bottom_right", Gravity.BOTTOM or Gravity.RIGHT, false, false, true);

        companion object {
            fun from(value: String?): Position = values().firstOrNull { it.value == value } ?: TOP_CENTER

            /** FrameLayout applies the difference of center margins as a full offset, so viewport insets need halving. */
            fun centerOffset(leftInset: Int, rightInset: Int): Int = (leftInset - rightInset) / 2
        }
    }

    val info = mutableStateOf<Info?>(null)
    private var key: String? = null

    // Chi disegna con le View (la Wide) e non con Compose: avvisato, sul thread principale, a ogni cambio
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    fun listen(l: () -> Unit) { listeners.add(l) }
    fun unlisten(l: () -> Unit) { listeners.remove(l) }
    fun changed() { main.post { listeners.forEach { runCatching { it() } } } }

    private const val NEAR_METERS = 500
    private val DISTANCE = Regex("(\\d+(?:[.,]\\d+)?)[\\s\\u00A0\\u202F]*(km|m|mi|ft|yd)\\b", RegexOption.IGNORE_CASE)

    /** La distanza scritta («300 m», «4 km», «0,3 mi», «500 ft») in metri; null se non si legge. */
    fun parseMeters(text: String): Int? {
        val match = DISTANCE.find(text) ?: return null
        val value = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val meters = when (match.groupValues[2].lowercase()) {
            "km" -> value * 1000
            "m" -> value
            "mi" -> value * 1609.344
            "ft" -> value * 0.3048
            "yd" -> value * 0.9144
            else -> return null
        }
        return meters.toInt()
    }

    const val WIDE = "wide"
    const val DIRECT = "direct"
    const val MAIN = "main"

    /**
     * Se la scheda si vede. [mode] = quando: «near» (entro 500 m dalla svolta; se la distanza non si legge, sempre), «always» o «off»
     * (il vecchio «auto» vale «near»). [where] = dove: «default» (Wide e modalità diretta, non la Main con Android Auto classico, che
     * ha già la sua scheda), «everywhere» o «wide» (solo la Wide). [surface] = lo schermo che disegna: wide, direct o main.
     */
    fun shouldShow(mode: String, where: String, surface: String, meters: Int?): Boolean {
        val placed = when (where) {
            "everywhere" -> true
            "wide" -> surface == WIDE
            else -> surface != MAIN
        }
        if (!placed) return false
        return when (mode) {
            "always" -> true
            "off" -> false
            else -> meters == null || meters <= NEAR_METERS
        }
    }

    /**
     * [frontApp]: l'app del telefono che è davanti sullo schermo dell'auto (pacchetto). Se è la stessa che manda la svolta (Maps o Waze
     * aperti in una scheda) la scheda sta zitta: l'app ha già la sua navigazione (utente, 22/12/2026, Ford in modalità diretta).
     */
    fun visible(mode: String, where: String, surface: String, current: Info?, frontApp: String? = null): Boolean =
        current != null && (frontApp == null || current.pkg != frontApp) && shouldShow(mode, where, surface, current.meters)

    private val NAV_APPS = setOf("com.google.android.apps.maps", "com.waze")

    // I testi dove Maps può scrivere la distanza e la via: la notifica di prima, e quella «promossa» di Android 16 (primaryInfo…)
    private val TEXT_KEYS = listOf(
        "android.title", "android.text", "android.subText", "android.primaryInfo", "android.secondaryInfo",
        "android.nowbarPrimaryInfo", "android.nowbarSecondaryInfo", "android.shortCriticalText", "android.infoText"
    )

    /** Una notifica di navigazione (categoria «navigazione», fissa) con una distanza in uno dei suoi testi. */
    fun onPosted(context: Context, sbn: StatusBarNotification) {
        val n = sbn.notification ?: return
        if (n.category != Notification.CATEGORY_NAVIGATION || !sbn.isOngoing || sbn.packageName == context.packageName) return
        val texts = TEXT_KEYS.mapNotNull { k -> n.extras.getCharSequence(k)?.toString()?.trim()?.takeIf { it.isNotEmpty() && it.length <= 160 } }
        val found = texts.firstOrNull { parseMeters(it) != null }
        // Senza una distanza (Waze, o Maps quando il titolo è già l'istruzione) vale il titolo, ma solo per le due app di navigazione:
        // la notifica di navigazione di altre app (Android Auto stesso) non ha un'istruzione. Come fa l'altra app per l'auto, che legge
        // titolo e testo di Maps e Waze (yt-auto, 21/12/2026)
        if (found == null && sbn.packageName !in NAV_APPS) return
        val distance = found ?: ""
        // La via: il primo testo che non è la distanza, senza cifre di sola distanza
        val street = if (found != null) texts.firstOrNull { it != found && parseMeters(it) == null }.orEmpty()
        else texts.firstOrNull { !it.startsWith("android.") }.orEmpty()
        val arrow = runCatching { n.getLargeIcon()?.loadDrawable(context)?.let { toBitmap(it) } }.getOrNull()
        key = sbn.key
        // L'istruzione («Alla rotonda prendi la 2ª uscita…»): Maps la scrive nel titolo dopo la distanza, Waze nel testo
        val inTitle = found?.let { DISTANCE.replaceFirst(it, "").trim(' ', '\u00B7', '-', '\u2013', ',', ':', '\u00A0') }.orEmpty()
        val instruction = if (inTitle.length > 3) inTitle else street
        info.value = Info(distance, street, arrow, if (found != null) parseMeters(found) else null, sbn.packageName, instruction)
        // Svolta senza direzione scritta (Waze): si raccoglie la firma dell'icona per studiarla
        info.value?.let { com.fcaronte.aabrowser.direct.NavArrowSampler.sample(it) }
        changed()
    }

    fun onRemoved(sbn: StatusBarNotification) {
        if (sbn.key == key) {
            key = null
            info.value = null
            changed()
        }
    }

    private fun toBitmap(drawable: android.graphics.drawable.Drawable): Bitmap {
        val size = 96
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return bitmap
    }
}
