// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser.direct

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * «Collega auto» nei pannelli rapidi: per avviare il collegamento prima di entrare in auto, quando Android Auto arriverebbe
 * prima del Bluetooth (primo collegamento di un adattatore, 12/12/2026). Apre [DirectConnectActivity], come il tasto rapido.
 */
class ConnectTileService : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        tile.state = if (DirectState.active.value) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        com.fcaronte.aabrowser.utils.DiagnosticLog.i("DirectMode", "quick tile: connect")
        openFromTile(DirectConnectActivity::class.java)
    }
}

/** Apre una schermata da un riquadro dei pannelli rapidi, chiudendo il pannello. */
@SuppressLint("StartActivityAndCollapseDeprecated") // La forma nuova c'è solo da Android 14
internal fun TileService.openFromTile(screen: Class<*>) {
    val open = Intent(this, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (Build.VERSION.SDK_INT >= 34) {
        startActivityAndCollapse(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    } else {
        @Suppress("DEPRECATION")
        startActivityAndCollapse(open)
    }
}
