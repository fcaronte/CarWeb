// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.car

import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import com.fcaronte.aabrowser.cockpit.CockpitSource
import com.fcaronte.aabrowser.cockpit.CockpitWebHost
import com.fcaronte.aabrowser.utils.DiagnosticLog

/**
 * Sessione sul cluster (quadro strumenti) di Android Auto, se e quando l'auto lo offre (`FEATURE_CLUSTER`, vedi
 * [CarServiceWide.onCreateSession]). Prototipo "invia al cockpit" (06/12/2026): prende la superficie del cluster e vi
 * mostra la WebView di [CockpitWebHost] (il logo a riposo, o la pagina di [CockpitSource]). `NavigationTemplate` è
 * l'unico template che la libreria accetta sul cluster, con la sola scritta "CarWeb" nell'ActionStrip.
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

private class ClusterScreen(carContext: CarContext) : Screen(carContext), SurfaceCallback {
    private val host = CockpitWebHost(carContext)
    private val handler = Handler(Looper.getMainLooper())
    private val onSourceChanged: () -> Unit = { handler.post { host.showCurrent() } }
    private var counted = false

    init {
        CockpitSource.addListener(onSourceChanged)
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
        lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) {
                CockpitSource.removeListener(onSourceChanged)
                host.release()
                if (counted) {
                    counted = false
                    CockpitSource.screenRemoved()
                }
            }
        })
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        val surface = surfaceContainer.surface ?: return
        DiagnosticLog.i("ClusterSession", "surface ${surfaceContainer.width}x${surfaceContainer.height} dpi=${surfaceContainer.dpi}")
        host.attach(surface, surfaceContainer.width, surfaceContainer.height, surfaceContainer.dpi.takeIf { it > 0 } ?: 160)
        if (!counted) {
            counted = true
            CockpitSource.screenAdded()
        }
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        host.detach()
    }

    override fun onGetTemplate(): Template {
        val strip = ActionStrip.Builder()
            .addAction(Action.Builder().setTitle("CarWeb").build())
            .build()
        return NavigationTemplate.Builder().setActionStrip(strip).build()
    }
}
