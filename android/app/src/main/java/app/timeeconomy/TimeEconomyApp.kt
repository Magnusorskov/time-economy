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

@HiltAndroidApp
class TimeEconomyApp : Application() {
    @Inject lateinit var configRepository: ConfigRepository
    @Inject lateinit var sessionRepository: SessionRepository
    @Inject lateinit var syncManager: SyncManager
    @Inject lateinit var appScope: CoroutineScope
    @Inject lateinit var garminBridge: GarminBridge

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
    }
}
