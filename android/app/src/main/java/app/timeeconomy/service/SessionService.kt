package app.timeeconomy.service

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import app.timeeconomy.core.SessionKind
import app.timeeconomy.core.StopReason
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.data.SessionRepository
import app.timeeconomy.formatClock
import app.timeeconomy.formatPoints
import app.timeeconomy.formatMinutes
import dagger.hilt.android.AndroidEntryPoint
import java.time.Duration
import javax.inject.Inject
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * Keeps the running session visible and enforced while the app is in the background:
 * a live notification and the automatic stop when time runs out or a
 * blackout begins. Elapsed time is always computed from the stored start time, so killing
 * the process or rebooting never loses time.
 */
@AndroidEntryPoint
class SessionService : LifecycleService() {

    @Inject lateinit var economyRepository: EconomyRepository
    @Inject lateinit var sessionRepository: SessionRepository
    @Inject lateinit var sessionController: SessionController

    private var observing = false
    private var lastNotification: Triple<String, String, Boolean?>? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        // Keep the current text if the service is already showing a session.
        val (title, text, paused) = lastNotification ?: Triple("Time Economy", "Starting…", null)
        goForeground(title, text, paused)

        when (intent?.action) {
            ACTION_STOP -> lifecycleScope.launch { sessionRepository.stopRunning() }
            ACTION_PAUSE -> lifecycleScope.launch { sessionRepository.pause() }
            ACTION_RESUME -> lifecycleScope.launch { sessionRepository.resume() }
        }
        if (!observing) {
            observing = true
            lifecycleScope.launch { economyRepository.live.filterNotNull().collect { onTick(it) } }
        }
        return START_STICKY
    }

    private suspend fun onTick(live: EconomyRepository.Live) {
        val snap = live.snapshot
        val active = snap.active
        if (active == null) {
            // The live state can lag a just-started session by a tick; trust the database.
            if (sessionRepository.hasRunning()) return
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        val config = live.economy.config
        val session = active.session

        if (session.kind == SessionKind.ACTIVITY) {
            val name = config.activity(session.targetId)?.name ?: "Activity"
            // Running time only: a pause freezes the clock.
            val elapsed = active.soFar.durationMillis
            val state = if (session.paused) "Paused · " else ""
            update(name, "$state${formatClock(elapsed)} · +${formatPoints(active.soFar.earnedPoints)} · ${formatPoints(snap.points)} total", session.paused)
            return
        }

        val name = config.reward(session.targetId)?.name ?: "Reward"
        val mustStopAt = active.mustStopAt ?: return
        // Only the device that started a reward stops it: another device's balance can differ a
        // little, and stopping its session would restart it there every few seconds.
        if (active.expired(snap.now)) {
            if (session.id == sessionController.localRewardSessionId) {
                sessionRepository.stop(session.id, mustStopAt)
                Notifications.alert(this, "$name stopped", stopMessage(active.mustStopReason))
            }
            return
        }
        val left = Duration.between(snap.now, mustStopAt).toMillis()
        update(name, "${formatClock(left)} left")
        // The time-left pill (BlockerService) marks 5 and 1 minutes left.
    }

    private fun stopMessage(reason: StopReason?) = when (reason) {
        StopReason.BLACKOUT -> "Sleep"
        StopReason.FOCUS_CAP_REACHED -> "Break used up"
        StopReason.LOCKED -> "Break over"
        else -> "Time's up"
    }

    /** Only touch the notification when its text changes, to stay under Android's update rate limit. */
    private fun update(title: String, text: String, paused: Boolean? = null) {
        if (lastNotification == Triple(title, text, paused)) return
        lastNotification = Triple(title, text, paused)
        goForeground(title, text, paused)
    }

    private fun goForeground(title: String, text: String, paused: Boolean?) {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, Notifications.ID_SESSION, Notifications.session(this, title, text, paused), type)
    }

    companion object {
        const val ACTION_STOP = "app.timeeconomy.STOP"
        const val ACTION_PAUSE = "app.timeeconomy.PAUSE"
        const val ACTION_RESUME = "app.timeeconomy.RESUME"

        /** Starts the service; it stops itself straight away when no session is running. */
        fun startIfNeeded(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, SessionService::class.java))
            } catch (e: IllegalStateException) {
                // Background start not allowed right now; the UI starts it when opened.
                Log.w("SessionService", "Could not start timer service", e)
            }
        }
    }
}
