package app.timeeconomy.blocker

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import android.view.WindowManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import app.timeeconomy.MainActivity
import app.timeeconomy.core.Block
import app.timeeconomy.core.Enforcer
import app.timeeconomy.core.Foreground
import app.timeeconomy.core.Meter
import app.timeeconomy.core.MeterAction
import app.timeeconomy.core.RewardMatcher
import app.timeeconomy.core.SessionKind
import app.timeeconomy.data.AppearanceRepository
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.data.EventLog
import app.timeeconomy.data.ProtectionRepository
import app.timeeconomy.service.Notifications
import app.timeeconomy.service.SessionController
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * App blocking while the blocker is paused for banking (see [BankingPause]). Without the
 * accessibility service it can't read screens, so it asks Usage access twice a second which app
 * is in front and covers locked rewards with the same lock screen, drawn as an ordinary overlay.
 * Websites can't be seen, so browsers stay locked. Its notification is the reminder to switch
 * blocking back on.
 */
@AndroidEntryPoint
class PausedBlockerService : LifecycleService() {

    @Inject lateinit var economyRepository: EconomyRepository
    @Inject lateinit var protectionRepository: ProtectionRepository
    @Inject lateinit var sessionController: SessionController
    @Inject lateinit var appearanceRepository: AppearanceRepository
    @Inject lateinit var eventLog: EventLog

    private lateinit var overlay: OverlayController
    private var loop: Job? = null

    /** The activity in front (package, class), from the newest "resumed" usage event. */
    private var front: Pair<String, String?>? = null
    private var frontAt = 0L
    private var queriedTo = 0L
    private var lockedRewardId: String? = null
    /** Keeps the lock down while it sends the user away (see [app.timeeconomy.core.LeaveHold]). */
    private val leaveHold = app.timeeconomy.core.LeaveHold(LEAVE_MIN_MILLIS, LEAVE_MILLIS)
    private var pendingStart: Pair<String, Long>? = null
    /** How many reminders the notification has made (one now, then every [REMIND_MILLIS]). */
    private var reminders = 0

    override fun onCreate() {
        super.onCreate()
        overlay = OverlayController(this, { appearanceRepository.appearance.value }, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        overlay.onAction = ::onAction
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val since = BankingPause.since(this) ?: System.currentTimeMillis()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, Notifications.ID_BANKING_PAUSE, Notifications.bankingPause(this, since, alert = false), type)
        if (!BankingPause.isPaused(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (loop == null) loop = lifecycleScope.launch { run(since) }
        return START_STICKY
    }

    private suspend fun run(since: Long) {
        // Android switches the blocker off a moment after the pause starts: until it has been seen
        // off, "running" is that, not the user switching it back on.
        val watch = app.timeeconomy.core.ResumeWatch()
        while (lifecycleScope.isActive) {
            if (!BankingPause.isPaused(this)) break
            // Switched back on while this was asleep: the blocker takes over.
            if (watch.resumed(BlockerService.running)) {
                BankingPause.end(this)
                break
            }
            poll()
            evaluate()
            remind(since)
            delay(POLL_MILLIS)
        }
        overlay.hide()
        stopSelf()
    }

    /** Re-posts the notification with sound every [REMIND_MILLIS], so a forgotten pause gets noticed. */
    private fun remind(since: Long) {
        val due = ((System.currentTimeMillis() - since) / REMIND_MILLIS).toInt()
        if (due <= reminders) return
        reminders = due
        runCatching {
            getSystemService(android.app.NotificationManager::class.java)
                .notify(Notifications.ID_BANKING_PAUSE, Notifications.bankingPause(this, since, alert = true))
        }
    }

    /** Reads the usage events since the last look and keeps the newest app that came to the front. */
    private fun poll() {
        val usm = getSystemService(UsageStatsManager::class.java) ?: return
        val now = System.currentTimeMillis()
        // Events can be written a moment late: overlap the previous look a little.
        val from = if (queriedTo == 0L) now - LOOK_BACK_MILLIS else queriedTo - OVERLAP_MILLIS
        val events = runCatching { usm.queryEvents(from, now) }.getOrNull() ?: return
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType != UsageEvents.Event.ACTIVITY_RESUMED || e.timeStamp < frontAt) continue
            if (front?.first != e.packageName) Log.d(TAG, "Front: ${e.packageName} ${e.className}")
            front = e.packageName to e.className
            frontAt = e.timeStamp
        }
        queriedTo = now
    }

    private fun evaluate() {
        val live = economyRepository.live.value ?: return
        val (pkg, cls) = front ?: return hide()
        val protection = protectionRepository.protection.value
        val now = System.currentTimeMillis()
        leaveHold.seen(pkg, now)
        if (protection.emergencyUnlocked || pkg == packageName || leaveHold.active(now)) return hide()
        if (meter(live, pkg)) return
        val config = live.economy.config
        val state = when {
            pkg in BlockerService.BROWSER_URL_IDS && config.rewards.any { !it.archived && it.hardBlock && it.domains.isNotEmpty() } -> {
                lockedRewardId = null
                LockStates.paused()
            }
            protection.strict && isTamperScreen(pkg, cls) -> {
                lockedRewardId = null
                LockStates.build(Block.Tamper, null, live, sessionController)
            }
            else -> {
                val block = Enforcer.decide(live.economy, live.snapshot, Foreground(pkg), protection) ?: return hide()
                lockedRewardId = (block as? Block.LockedReward)?.reward?.id
                LockStates.build(block, Foreground(pkg), live, sessionController)
            }
        } ?: return hide()
        if (!overlay.isShowing) {
            Log.d(TAG, "Lock up: $pkg")
            eventLog.log(EventLog.Type.BLOCKED, lockedRewardId, mapOf("kind" to state.kind.name, "package" to pkg, "paused" to true))
        }
        overlay.show(state)
    }

    /**
     * Screens that could undo the blocker while it's paused, as far as their class names tell:
     * the uninstaller, device admin (which guards uninstalling) and App info (force stop).
     */
    private fun isTamperScreen(pkg: String, cls: String?): Boolean {
        if (pkg !in BlockerService.GUARDED_PACKAGES) return false
        if (pkg != "com.android.settings") return true
        return cls != null && TAMPER_CLASSES.containsMatchIn(cls)
    }

    /** Prepaid metering by app, as in the blocker; true when it just started a reward session. */
    private fun meter(live: EconomyRepository.Live, pkg: String): Boolean {
        val economy = live.economy
        val snap = live.snapshot
        if (!economy.config.rules.prepaid) return false
        val target = RewardMatcher(economy.config.rewards).forPackage(pkg)?.id
        return when (val action = Meter.decide(economy, snap, target, false, sessionController.localRewardSessionId)) {
            MeterAction.None -> false
            is MeterAction.Stop -> {
                lifecycleScope.launch { sessionController.stopReward(snap.active?.session?.targetId ?: return@launch) }
                false
            }
            is MeterAction.Start -> {
                hide()
                val now = System.currentTimeMillis()
                val last = pendingStart
                if (last == null || last.first != action.rewardId || now - last.second > 5_000) {
                    pendingStart = action.rewardId to now
                    lifecycleScope.launch { sessionController.startReward(action.rewardId) }
                }
                true
            }
        }
    }

    private fun hide() {
        if (overlay.isShowing) Log.d(TAG, "Lock down")
        overlay.hide()
    }

    private fun onAction(action: LockOverlayAction) {
        eventLog.log(
            EventLog.Type.LOCK_ACTION, lockedRewardId,
            mapOf("action" to action.javaClass.simpleName, "minutes" to (action as? LockOverlayAction.Buy)?.minutes, "paused" to true),
        )
        when (action) {
            // Activities are started while the lock is still up: an app showing a window may open one.
            LockOverlayAction.StartEarning -> leaveTo(
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            )
            LockOverlayAction.StartLast -> {
                val id = sessionController.lastActivity()?.id ?: return
                lifecycleScope.launch {
                    sessionController.startActivity(id)
                    leaveTo(home())
                }
            }
            LockOverlayAction.StartReward -> {
                val id = lockedRewardId ?: return
                lifecycleScope.launch { if (sessionController.startReward(id)) hide() }
            }
            is LockOverlayAction.Buy -> {
                val id = lockedRewardId ?: return
                lifecycleScope.launch { sessionController.buy(id, action.minutes) }
            }
            LockOverlayAction.Close -> leaveTo(home())
            LockOverlayAction.ResumeBlocking -> leaveTo(DeviceStatus(this).blockerSettingsIntent())
        }
    }

    private fun home() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun leaveTo(intent: Intent) {
        leaveHold.start(front?.first, System.currentTimeMillis())
        runCatching { startActivity(intent) }
        hide()
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Bought time only ticks while the reward is on screen.
            val active = economyRepository.live.value?.snapshot?.active ?: return
            if (active.session.kind == SessionKind.REWARD) lifecycleScope.launch { sessionController.stopReward(active.session.targetId) }
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenOff) }
        overlay.destroy()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PausedBlocker"
        private const val POLL_MILLIS = 500L
        private const val LOOK_BACK_MILLIS = 60 * 60_000L
        private const val OVERLAP_MILLIS = 2_000L
        private const val LEAVE_MILLIS = 1_500L
        private const val LEAVE_MIN_MILLIS = 300L
        private const val REMIND_MILLIS = 15 * 60_000L
        private val TAMPER_CLASSES = Regex("DeviceAdmin|InstalledAppDetails|AppInfo|ApplicationDetails", RegexOption.IGNORE_CASE)

        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, PausedBlockerService::class.java)) }
                .onFailure { Log.w(TAG, "Could not start the paused blocker", it) }
        }
    }
}
