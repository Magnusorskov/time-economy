package app.timeeconomy

import android.app.Application
import app.timeeconomy.data.ConfigRepository
import app.timeeconomy.data.SessionRepository
import app.timeeconomy.data.sync.SyncManager
import app.timeeconomy.service.Notifications
import app.timeeconomy.service.SessionService
import app.timeeconomy.watch.GarminBridge
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

@HiltAndroidApp
class TimeEconomyApp : Application() {
    @Inject lateinit var configRepository: ConfigRepository
    @Inject lateinit var sessionRepository: SessionRepository
    @Inject lateinit var syncManager: SyncManager
    @Inject lateinit var appScope: CoroutineScope
    @Inject lateinit var garminBridge: GarminBridge
    @Inject lateinit var appearanceRepository: app.timeeconomy.data.AppearanceRepository
    @Inject lateinit var deviceStatus: app.timeeconomy.blocker.DeviceStatus
    @Inject lateinit var workReminder: app.timeeconomy.data.WorkReminderRepository
    @Inject lateinit var economyRepository: app.timeeconomy.data.EconomyRepository
    @Inject lateinit var sessionController: app.timeeconomy.service.SessionController

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        appScope.launch {
            configRepository.seedIfEmpty()
            configRepository.moveSitesToBrowsing()
            // If a session was running when the process died, bring the timer back.
            if (sessionRepository.hasRunning()) SessionService.startIfNeeded(this@TimeEconomyApp)
        }
        syncManager.start()
        garminBridge.start()
        workReminder.schedule()
        checkBlockerAfterUpdate()
        // When a work break ends, the activity it paused carries on (or starts again).
        appScope.launch {
            economyRepository.live.collect {
                runCatching { sessionController.resumeAfterBreak() }
                    .onFailure { e -> android.util.Log.w("TimeEconomyApp", "Resume after break failed", e) }
            }
        }
        // The widget and tile show what's running and the balance: redraw them when sessions change.
        appScope.launch {
            // Includes the pause state and the look, so Pause and a new theme redraw them too.
            combine(
                // The whole list, not its size: a delete, an undo or a day off changes a session in place.
                sessionRepository.sessions,
                appearanceRepository.appearance,
            ) { s, a -> s to a }
                .distinctUntilChanged()
                .collect {
                    kotlinx.coroutines.delay(500) // let the economy catch up first
                    runCatching { app.timeeconomy.widget.TimeWidget.refresh(this@TimeEconomyApp) }
                    app.timeeconomy.widget.SessionTileService.refresh(this@TimeEconomyApp)
                }
        }
    }

    /**
     * After an update (the install time changed), check that Android restarted the blocker. It
     * sometimes leaves it switched on but not running, or switches it off altogether. Give it a
     * moment to bind first. Android starts the app after an update (MY_PACKAGE_REPLACED), so this
     * runs even before the app is opened.
     */
    private fun checkBlockerAfterUpdate() {
        val prefs = getSharedPreferences("app", MODE_PRIVATE)
        val installed = packageManager.getPackageInfo(packageName, 0).lastUpdateTime
        val last = prefs.getLong(KEY_LAST_UPDATE, -1)
        // Read before anything else can overwrite it.
        val wasOn = prefs.getBoolean(app.timeeconomy.blocker.DeviceStatus.KEY_BLOCKER_WAS_ON, false)
        if (last == installed) return
        prefs.edit().putLong(KEY_LAST_UPDATE, installed).apply()
        if (last == -1L) return
        appScope.launch {
            kotlinx.coroutines.delay(15_000)
            // Switched off for a banking pause meanwhile: that's on purpose, and the pause has its own reminder.
            if (app.timeeconomy.blocker.BankingPause.isPaused(this@TimeEconomyApp)) return@launch
            val (on, running) = deviceStatus.blocker()
            if ((wasOn && !on) || (on && !running)) {
                Notifications.blockerRestart(this@TimeEconomyApp, deviceStatus.blockerSettingsIntent())
            }
        }
    }

    private companion object {
        const val KEY_LAST_UPDATE = "lastUpdateTime"
    }
}
