package app.timeeconomy.blocker

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick-settings tile "Banking pause": tap to pause blocking, tap again to switch it back on. */
class BankingTileService : TileService() {

    override fun onStartListening() = refresh()

    override fun onClick() {
        if (isLocked) unlockAndRun { open() } else open()
    }

    private fun open() {
        val intent = Intent(this, BankingPauseActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val paused = BankingPause.isPaused(this)
        tile.state = if (paused) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Banking pause"
        tile.subtitle = if (paused) "Tap to resume" else "Blocking on"
        tile.updateTile()
    }

    companion object {
        /** Asks Android to redraw the tile (it then calls onStartListening if it's showing). */
        fun refresh(context: Context) = runCatching {
            requestListeningState(context, ComponentName(context, BankingTileService::class.java))
        }
    }
}
