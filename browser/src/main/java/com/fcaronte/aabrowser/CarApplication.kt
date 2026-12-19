package com.fcaronte.aabrowser

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import androidx.appcompat.app.AppCompatDelegate
import com.fcaronte.aabrowser.model.WebStateRepository
import com.fcaronte.aabrowser.settings.AdBlockSettings
import com.fcaronte.aabrowser.settings.AppSettings
import com.fcaronte.aabrowser.adblock.AdBlockHost
import com.fcaronte.aabrowser.adblock.AdBlockLists
import com.fcaronte.aabrowser.utils.AppLog
import com.fcaronte.aabrowser.phone.PhoneMessagesGate
import com.fcaronte.aabrowser.utils.CarShareTarget
import com.fcaronte.aabrowser.web.DesktopModeSites
import com.google.android.material.color.DynamicColors

class CarApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        com.fcaronte.aabrowser.utils.DiagnosticLog.init(this)
        com.fcaronte.aabrowser.utils.LogRecorder.start(this)
        com.fcaronte.aabrowser.utils.DiagnosticLog.i("Device", com.fcaronte.aabrowser.utils.DeviceInfo.line(this))
        AppSettings.init(this)
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
        DynamicColors.applyToActivitiesIfAvailable(this)

        // Inizializza il gestore delle pubblicità (AdBlock leggero). Qui e non nella Main:
        // se Android Auto avvia solo la Wide, le impostazioni restavano ai valori predefiniti
        // (AdBlock di YouTube spento) finché non si apriva la Main
        AdBlockSettings.init(this)
        AdBlockHost.init(this)
        DesktopModeSites.init(this)
        AdBlockLists.init(this)
        CarShareTarget.watch(this)
        PhoneMessagesGate.watch(this)
        com.fcaronte.aabrowser.voice.ResumeGate.watch(this)
        com.fcaronte.aabrowser.utils.BackgroundReport.start(this)
        com.fcaronte.aabrowser.utils.BackgroundRest.start(this)
        WebStateRepository.init(this)
        watchStartupStalls()
        // Rimasto spento per un collegamento che non è arrivato in fondo (app chiusa nel frattempo)
        com.fcaronte.aabrowser.direct.DirectAndroidAuto.endTemporaryLater(this)
        // Modalità diretta: se è accesa (server di sviluppo) il servizio riparte con l'app
        if (AppSettings.directMode.value && AppSettings.directDevServer.value) com.fcaronte.aabrowser.direct.DirectModeService.apply(this)
        if (AppSettings.directMode.value) {
            com.fcaronte.aabrowser.direct.DirectCertificate.ensureDownloaded(this)
            com.fcaronte.aabrowser.direct.DirectCertificate.autoRenewIfDue(this)
        }
        // Modalità diretta spenta: se CarWeb aveva disattivato Android Auto, lo riattiva (con Shizuku)
        else com.fcaronte.aabrowser.direct.DirectAndroidAuto.restoreIfNeeded(this)
        // Rimasto riattivato per una sessione diretta finita con l'app chiusa
        if (com.fcaronte.aabrowser.settings.AppSettings.directMode.value) com.fcaronte.aabrowser.direct.DirectAndroidAuto.takeBack(this)
    }

    /**
     * Nei primi secondi dopo l'avvio del processo (quando Android Auto apre la Main) registra ogni lavoro del thread principale che dura
     * più di 80 ms, con il nome di chi lo fa: se l'app sembra lenta al tocco, nel log condiviso (riga «StartupStall») si vede che cosa
     * teneva occupato il thread. Poi si spegne da solo: niente costo durante l'uso.
     */
    private fun watchStartupStalls() {
        val looper = Looper.getMainLooper()
        val started = SystemClock.uptimeMillis()
        var begin = 0L
        looper.setMessageLogging { line ->
            val now = SystemClock.uptimeMillis()
            if (line.startsWith(">>>>> Dispatching")) {
                begin = now
            } else if (line.startsWith("<<<<< Finished") && begin != 0L) {
                val took = now - begin
                if (took >= STALL_MS) {
                    // Solo nomi di classi del messaggio (Handler e callback): niente indirizzi né dati dell'utente
                    AppLog.w(TAG, "StartupStall ${took} ms at +${begin - started} ms: ${line.take(160)}")
                }
                begin = 0L
                if (now - started > WATCH_MS) looper.setMessageLogging(null)
            }
        }
    }

    companion object {
        private const val TAG = "CarApplication"
        private const val STALL_MS = 80L
        private const val WATCH_MS = 45_000L
    }
}
