package app.timeeconomy.widget

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.service.SessionController
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Quick-settings tile: shows what's running; tap to stop it, or to start the last activity. */
@AndroidEntryPoint
class SessionTileService : TileService() {
    @Inject lateinit var economy: EconomyRepository
    @Inject lateinit var controller: SessionController

    private val scope = MainScope()

    override fun onStartListening() = refresh()

    override fun onClick() {
        val info = widgetInfo(economy.live.value, controller)
        scope.launch {
            when {
                info.running != null -> controller.stop()
                info.startLabel != null -> controller.lastActivity()?.let { controller.startActivity(it.id) }
            }
            TimeWidget.refresh(applicationContext)
            // The economy recomputes from the new session a moment later.
            kotlinx.coroutines.delay(300)
            refresh()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val info = widgetInfo(economy.live.value, controller)
        when {
            info.running != null -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = info.runningName ?: "Running"
                tile.subtitle = "Tap to stop"
            }
            info.startLabel != null -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = info.startLabel
                tile.subtitle = info.points
            }
            else -> {
                tile.state = Tile.STATE_UNAVAILABLE
                tile.label = "Time Economy"
                tile.subtitle = info.points
            }
        }
        tile.updateTile()
    }

    companion object {
        /** Asks Android to redraw the tile (it then calls onStartListening if it's showing). */
        fun refresh(context: android.content.Context) = runCatching {
            requestListeningState(context, android.content.ComponentName(context, SessionTileService::class.java))
        }
    }
}
