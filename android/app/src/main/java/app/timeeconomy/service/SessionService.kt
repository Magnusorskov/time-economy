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
 * a live notification, the 5-minute warning, and the automatic stop when time runs out or a
 * blackout begins. Elapsed time is always computed from the stored start time, so killing
 * the process or rebooting never loses time.
 */
@AndroidEntryPoint
class SessionService : LifecycleService() {

    @Inject lateinit var economyRepository: EconomyRepository
    @Inject lateinit var sessionRepository: SessionRepository

    private var observing = false
    private var lastNotification: Pair<String, String>? = null
    private var warnedSessionId: String? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        goForeground("Time Economy", "Starting…")

        if (intent?.action == ACTION_STOP) {
            lifecycleScope.launch { sessionRepository.stopRunning() }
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
            val elapsed = Duration.between(session.start, snap.now).toMillis()
            update(name, "${formatClock(elapsed)} · +${formatPoints(active.soFar.earnedPoints)} · ${formatPoints(snap.points)}")
            return
        }

        val name = config.reward(session.targetId)?.name ?: "Reward"
        val mustStopAt = active.mustStopAt ?: return
        if (active.expired(snap.now)) {
            sessionRepository.stop(session.id, mustStopAt)
            Notifications.alert(this, "$name stopped", stopMessage(active.mustStopReason))
            return
        }
        val left = Duration.between(snap.now, mustStopAt).toMillis()
        update(name, "${formatClock(left)} left")

        val warnAt = active.warnAt
        if (warnAt != null && !snap.now.isBefore(warnAt) && warnedSessionId != session.id) {
            warnedSessionId = session.id
            val why = if (active.mustStopReason == StopReason.BLACKOUT) "Bedtime starts" else "Time runs out"
            Notifications.alert(this, "5 minutes left on $name", "$why in 5 minutes.")
        }
    }

    private fun stopMessage(reason: StopReason?) = when (reason) {
        StopReason.BLACKOUT -> "Bedtime has started. Rewards are locked until the blackout ends."
        StopReason.FOCUS_CAP_REACHED -> "You've used this focus window's reward cap."
        StopReason.LOCKED -> "The work break is over. Rewards unlock once today's work and productive time are done."
        else -> "You're out of points. Start an activity to earn more."
    }

    /** Only touch the notification when its text changes, to stay under Android's update rate limit. */
    private fun update(title: String, text: String) {
        if (lastNotification == title to text) return
        lastNotification = title to text
        goForeground(title, text)
    }

    private fun goForeground(title: String, text: String) {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, Notifications.ID_SESSION, Notifications.session(this, title, text), type)
    }

    companion object {
        const val ACTION_STOP = "app.timeeconomy.STOP"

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
