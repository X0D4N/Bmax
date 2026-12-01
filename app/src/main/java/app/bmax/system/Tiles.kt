package app.bmax.system

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.bmax.ui.MainActivity

abstract class LaunchTile : TileService() {
    abstract fun target(): Intent

    override fun onStartListening() {
        qsTile?.apply { state = Tile.STATE_INACTIVE; updateTile() }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val intent = target().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION") startActivityAndCollapse(intent)
        }
    }
}

class VoiceTile : LaunchTile() {
    override fun target() = Intent(this, VoiceActivity::class.java)
}

class LensTile : LaunchTile() {
    override fun target() = Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, "lens")
}
