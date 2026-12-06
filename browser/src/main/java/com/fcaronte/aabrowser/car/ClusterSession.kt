// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.car

import android.content.Intent
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import com.fcaronte.aabrowser.utils.DiagnosticLog

/**
 * Prova per il TODO "invia al cockpit" (06/12/2026): se e quando Android Auto richiama [CarServiceWide.onCreateSession]
 * con un `SessionInfo` di tipo cluster, dopo aver dichiarato `FEATURE_CLUSTER` nel manifest (costo zero sulle auto
 * senza cluster). Solo diagnostica, nessun contenuto vero: `NavigationTemplate` è l'unico template che la libreria
 * accetta sul cluster (letto da `SessionInfo.CLUSTER_SUPPORTED_TEMPLATES_*`, androidx.car.app 1.7.0), qui con la sola
 * scritta "CarWeb" nell'ActionStrip (obbligatoria: `NavigationTemplate.getActionStrip()` non accetta null).
 */
class ClusterSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen {
        DiagnosticLog.i(TAG, "cluster screen created")
        return ClusterScreen(carContext)
    }

    private companion object {
        const val TAG = "ClusterSession"
    }
}

private class ClusterScreen(carContext: CarContext) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        val strip = ActionStrip.Builder()
            .addAction(Action.Builder().setTitle("CarWeb").build())
            .build()
        return NavigationTemplate.Builder().setActionStrip(strip).build()
    }
}
