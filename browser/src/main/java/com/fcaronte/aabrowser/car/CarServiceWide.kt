package com.fcaronte.aabrowser.car

import androidx.car.app.CarAppService
import androidx.car.app.Session
import androidx.car.app.SessionInfo
import androidx.car.app.validation.HostValidator
import com.fcaronte.aabrowser.BuildConfig
import com.fcaronte.aabrowser.utils.DiagnosticLog

class CarServiceWide : CarAppService() {
    override fun createHostValidator(): HostValidator =
        if (BuildConfig.DEBUG) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            // Solo Android Auto e i sistemi auto Google (elenco ufficiale della libreria). Con "tutti gli host"
            // un'app qualsiasi del telefono poteva fingersi l'auto, ricevere le pagine disegnate dalla Wide
            // (anche quelle con l'utente loggato) e mandarle tocchi
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build()
        }

    override fun onCreateSession(): Session {
        return WideSession()
    }

    // TODO "invia al cockpit" (06/12/2026): con `FEATURE_CLUSTER` dichiarato nel manifest, Android Auto può
    // richiamare questa overload con un `SessionInfo` di tipo cluster SE e QUANDO l'auto offre quel display (mai
    // garantito, reattivo e non interrogabile prima). Vedi [ClusterSession] per il contenuto, solo diagnostico.
    override fun onCreateSession(sessionInfo: SessionInfo): Session {
        DiagnosticLog.i(TAG, "onCreateSession: $sessionInfo")
        return if (sessionInfo.displayType == SessionInfo.DISPLAY_TYPE_CLUSTER) {
            ClusterSession()
        } else {
            onCreateSession()
        }
    }

    private companion object {
        const val TAG = "CarServiceWide"
    }
}
