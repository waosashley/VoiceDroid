package io.github.waosashley.voicedroid.system

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.waosashley.voicedroid.data.Store

/** Quick Settings tile: turn the voice on and off from inside any app. */
class QuickTile : TileService() {
    override fun onStartListening() = show()
    override fun onClick() {
        val s = Store.get(this)
        s.turn(!s.enabled)
        show()
    }

    private fun show() {
        val s = Store.get(this)
        val tile = qsTile ?: return
        tile.state = if (s.enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = s.current.name
        tile.updateTile()
    }
}
