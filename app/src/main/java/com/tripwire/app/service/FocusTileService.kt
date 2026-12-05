package com.tripwire.app.service

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.tripwire.app.MainActivity

/** Opens the preset picker so a tap on the tile cannot start an irreversible block. */
class FocusTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun(::openPresets) else openPresets()
    }

    @Suppress("DEPRECATION") // The Intent overload is required through API 33.
    private fun openPresets() {
        val intent = Intent(this, MainActivity::class.java)
            .setAction(MainActivity.ACTION_FOCUS_PRESETS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            val pending = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
            startActivityAndCollapse(pending)
        } else {
            startActivityAndCollapse(intent)
        }
    }
}
