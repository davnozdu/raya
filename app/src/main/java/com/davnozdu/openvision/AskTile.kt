package com.davnozdu.openvision

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** «Спросить Раю» in the quick settings: the text of the app that is under them, without a button that is always on the screen. */
class AskTile : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        tile.state = Tile.STATE_INACTIVE
        tile.subtitle = if (ScreenReader.on) "О том, что на экране" else "Нужен доступ"
        tile.updateTile()
    }

    override fun onClick() { if (isLocked) unlockAndRun(::ask) else ask() }

    private fun ask() { if (ScreenReader.on) ScreenReader.call(shade = true) else allow() }

    /** Where Android lets the owner allow it. */
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun allow() {
        val page = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, page, PendingIntent.FLAG_IMMUTABLE))
        else @Suppress("DEPRECATION") startActivityAndCollapse(page)
    }
}
