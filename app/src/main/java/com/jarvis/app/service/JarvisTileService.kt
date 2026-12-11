package com.jarvis.app.service

import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.jarvis.app.ui.AssistActivity

/** Quick Settings tile (spec 8.5.1): tapping it starts an on-demand voice session; tapping again ends it. */
class JarvisTileService : TileService() {

    override fun onStartListening() {
        qsTile?.apply {
            state = if (SessionBus.active.value) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        if (SessionBus.active.value) {
            SessionService.end(this)
            qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() }
            return
        }
        val intent = Intent(this, AssistActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(this, 7, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        startActivityAndCollapse(pi)
    }
}
