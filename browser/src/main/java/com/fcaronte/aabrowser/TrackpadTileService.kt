// SPDX-License-Identifier: GPL-3.0-or-later
package com.fcaronte.aabrowser

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.fcaronte.aabrowser.direct.openFromTile

/** «Trackpad» nei pannelli rapidi: apre [BtInputActivity] (il telefono fa da trackpad, mouse e tastiera Bluetooth). */
class TrackpadTileService : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        tile.state = Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        openFromTile(BtInputActivity::class.java)
    }
}
