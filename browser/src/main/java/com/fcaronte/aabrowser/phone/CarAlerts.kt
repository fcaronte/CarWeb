// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.phone

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.fcaronte.aabrowser.R
import com.fcaronte.aabrowser.direct.DirectState
import com.fcaronte.aabrowser.settings.AppLocale
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.utils.DiagnosticLog

/** Quali avvisi mostrare in Android Auto, senza Android (con i test). */
object CarAlertRules {
    /** [native]: Android Auto quel messaggio lo mostra già da sé. */
    fun message(enabled: Boolean, skipNative: Boolean, native: Boolean): Boolean = enabled && !(skipNative && native)

    /** Le chiamate Android Auto le mostra sempre: con «salta quelli che mostra già» non compaiono. */
    fun call(enabled: Boolean, calls: Boolean, skipNative: Boolean): Boolean = enabled && calls && !skipNative
}

/**
 * Gli avvisi di messaggi e chiamate con Android Auto (in modalità diretta ci sono sempre): il riquadro sulla Main
 * (`MainScreen`), un avviso breve sulla Wide quando è davanti ([wideToast]) e un suono fatto da CarWeb, che si sente anche
 * quando nessuna delle due si vede. Il testo dei messaggi non va mai nel registro.
 */
object CarAlerts {
    private const val SOUND_GAP_MS = 3_000L
    private const val SOUND_MAX_MS = 5_000L
    private const val TEST_DELAY_MS = 5_000L

    private val main = Handler(Looper.getMainLooper())
    private var lastSoundAt = 0L
    private var player: MediaPlayer? = null
    private var lastCall = PhoneCalls.State.IDLE

    /** La Wide, finché è davanti. */
    @Volatile
    var wideToast: ((String) -> Unit)? = null

    private fun inAndroidAuto(): Boolean = !DirectState.active.value && PhoneMessagesGate.car == true

    private fun enabled(): Boolean = AppSettings.phoneInAndroidAuto.value && AppSettings.phoneAlerts.value

    // Con la notifica di Android Auto quelli che l'auto mostra già si saltano sempre: sarebbero due notifiche uguali
    private fun wantsMessage(native: Boolean): Boolean = inAndroidAuto() &&
        CarAlertRules.message(enabled(), AppSettings.phoneAlertsSkipNative.value || AppSettings.phoneAlertsAsNotification.value, native)

    /** Il riquadro di CarWeb sulla Main. */
    fun showsMessage(native: Boolean): Boolean = !AppSettings.phoneAlertsAsNotification.value && wantsMessage(native)

    fun showsCalls(): Boolean = inAndroidAuto() &&
        CarAlertRules.call(enabled(), AppSettings.phoneAlertsCalls.value, AppSettings.phoneAlertsSkipNative.value)

    fun onMessage(context: Context, id: String, key: String, title: String, text: String, native: Boolean) {
        val shown = wantsMessage(native)
        val asNotification = AppSettings.phoneAlertsAsNotification.value
        if (enabled()) DiagnosticLog.i(TAG, "message alert: shown=$shown handledByAndroidAuto=$native asNotification=$asNotification")
        if (!shown) return
        val app = context.applicationContext
        main.post {
            if (asNotification) {
                CarMessageNotification.post(app, id, key, title, text, System.currentTimeMillis())
                return@post
            }
            if (AppSettings.phoneAlertsSound.value) sound(app)
            wideToast?.invoke(if (text.isBlank()) title else "$title: $text")
        }
    }

    /** Il tasto di prova delle Impostazioni: un messaggio finto dopo qualche secondo, con il modo scelto. Con l'auto collegata. */
    fun test(context: Context): Boolean {
        if (!inAndroidAuto() || !enabled()) return false
        val app = context.applicationContext
        main.postDelayed({
            val text = AppLocale.wrap(app).getString(R.string.phone_test_text)
            MessageStore.injectTest("Mario Rossi", text)
            onMessage(app, "test", "test", "Mario Rossi", text, native = false)
        }, TEST_DELAY_MS)
        return true
    }

    /** A ogni cambio dello stato della chiamata: sulla Wide si dice solo quando comincia a squillare. */
    fun onCall(context: Context, status: PhoneCalls.Status) {
        val before = lastCall
        lastCall = status.state
        if (status.state != PhoneCalls.State.RINGING || before == PhoneCalls.State.RINGING || !showsCalls()) return
        val who = status.name.ifBlank { status.number }
        val incoming = AppLocale.wrap(context).getString(R.string.phone_calls_incoming)
        main.post { wideToast?.invoke(if (who.isBlank()) incoming else "$incoming: $who") }
    }

    // Il suono delle notifiche del telefono, con l'uso della voce del navigatore: va agli altoparlanti dell'auto e abbassa
    // un momento la musica senza fermarla (SpeechDucking)
    private fun sound(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastSoundAt < SOUND_GAP_MS) return
        lastSoundAt = now
        stopSound()
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) ?: return
            val created = MediaPlayer()
            player = created
            created.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            )
            created.setDataSource(context, uri)
            created.setOnCompletionListener { stopSound() }
            created.prepare()
            SpeechDucking.begin(context)
            created.start()
            main.postDelayed(stopRunnable, SOUND_MAX_MS)
        } catch (error: Exception) {
            DiagnosticLog.w(TAG, "alert sound not played: ${error.javaClass.simpleName}")
            stopSound()
        }
    }

    private val stopRunnable = Runnable { stopSound() }

    private fun stopSound() {
        main.removeCallbacks(stopRunnable)
        val current = player ?: return
        player = null
        runCatching { current.release() }
        SpeechDucking.end()
    }

    private const val TAG = "CarAlerts"
}
