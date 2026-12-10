package app.timeeconomy.blocker

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import app.timeeconomy.MainActivity
import app.timeeconomy.R
import app.timeeconomy.core.AppWindow
import app.timeeconomy.core.Block
import app.timeeconomy.core.FrontApp
import app.timeeconomy.core.Enforcer
import app.timeeconomy.core.Foreground
import app.timeeconomy.core.BROWSING_REWARD_ID
import app.timeeconomy.core.Gate
import app.timeeconomy.core.Meter
import app.timeeconomy.core.MeterAction
import app.timeeconomy.core.SessionKind
import app.timeeconomy.core.SiteTracker
import app.timeeconomy.core.PillSchedule
import app.timeeconomy.data.PillSettingsRepository
import app.timeeconomy.data.AppearanceRepository
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.data.EventLog
import app.timeeconomy.data.ProtectionRepository
import app.timeeconomy.formatMinutes
import app.timeeconomy.formatClock
import app.timeeconomy.formatPoints
import app.timeeconomy.formatRate
import app.timeeconomy.core.RewardMatcher
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import app.timeeconomy.service.SessionController
import dagger.hilt.android.AndroidEntryPoint
import java.time.Instant
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * Watches which app (and, in browsers, which website) is in front, and covers locked rewards
 * with a lock screen. In strict mode it also covers settings and uninstall screens that name
 * this app, so the blocker can't simply be switched off.
 */
@AndroidEntryPoint
class BlockerService : AccessibilityService() {

    @Inject lateinit var economyRepository: EconomyRepository
    @Inject lateinit var protectionRepository: ProtectionRepository
    @Inject lateinit var sessionController: SessionController
    @Inject lateinit var appearanceRepository: AppearanceRepository
    @Inject lateinit var eventLog: EventLog
    @Inject lateinit var pillSettings: PillSettingsRepository

    /** What's in front since when, for app usage stats: package, website host, start. */
    private var usage: Triple<String, String?, Long>? = null
    /**
     * The last block logged and when, so a lock that stays up (or flickers while a browser
     * redraws) is recorded once a minute at most.
     */
    private var loggedBlock: Pair<String, Long>? = null

    /** The reward metering last started, and when (see [meter]). */
    private var pendingStart: Pair<String, Long>? = null

    /** Records the time the previous app (or site) was in front, then starts timing [fg]. */
    private fun trackUsage(fg: Foreground?) {
        val host = fg?.url?.let(RewardMatcher::hostOf)
        val current = usage
        if (current != null && fg != null && current.first == fg.packageName && (fg.url == null || current.second == host)) return
        val now = System.currentTimeMillis()
        if (current != null) {
            val seconds = (now - current.third) / 1000
            if (seconds >= 3) {
                eventLog.log(EventLog.Type.APP_USAGE, current.first, mapOf("seconds" to seconds, "host" to current.second), current.third)
            }
        }
        usage = fg?.let { Triple(it.packageName, host, now) }
    }

    private val scope = MainScope()
    private lateinit var overlay: OverlayController
    private lateinit var bubble: TimerBubble
    private var ignored: Set<String> = emptySet()
    private var foreground: Foreground? = null
    /** The website the browser in front shows; it outlasts an address bar scrolled out of sight. */
    private val site = SiteTracker()
    private var lockedRewardId: String? = null
    /** When Close last sent the user away; the lock stays down meanwhile so Back can land. */
    private var leavingAt = 0L
    /** Class of the current Settings screen, e.g. "...UsageAccessSettingsActivity". */
    private var windowClass: String? = null

    override fun onServiceConnected() {
        running = true
        DeviceStatus(this).remember(true)
        overlay = OverlayController(this) { appearanceRepository.appearance.value }
        overlay.onAction = ::onOverlayAction
        overlay.prepare()
        bubble = TimerBubble(this)
        val imes = getSystemService(InputMethodManager::class.java)?.enabledInputMethodList?.map { it.packageName }.orEmpty()
        ignored = setOf(packageName, "com.android.systemui") + imes
        scope.launch {
            combine(economyRepository.live.filterNotNull(), protectionRepository.protection) { _, _ -> }
                .collect { evaluate() }
        }
        // Bought time only ticks while the reward is on screen, so a screen turning off pauses it.
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            foreground = null
            site.clear()
            trackUsage(null)
            val active = economyRepository.live.value?.snapshot?.active ?: return
            if (active.session.kind == SessionKind.REWARD) scope.launch { sessionController.stopReward(active.session.targetId) }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // Windows came or went (an app opening, Recents): catch a blocked app before its own event.
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            val app = appInFront() ?: return
            if (app != foreground?.packageName && isRewardApp(app)) {
                windowClass = null
                setForeground(app)
                trackUsage(foreground)
                evaluate()
            }
            return
        }
        val pkg = event.packageName?.toString() ?: return
        // A blocked app scrolled while it has no time: a gesture got in before the lock (or in
        // Recents, where its card can stay live). Send it away at once.
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            if (isRewardApp(pkg) && lockedNow(pkg) && sendHome.allow(System.currentTimeMillis())) {
                Log.d(TAG, "Scrolled while locked: $pkg, sent home")
                performGlobalAction(GLOBAL_ACTION_HOME)
                if (appInFront() == pkg && foreground?.packageName != pkg) { setForeground(pkg); evaluate() }
            }
            return
        }
        // Events from this app are its lock overlay, except when one of its own screens opens.
        if (pkg in ignored && pkg != packageName) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                // The event's package isn't always the app in front: some screens (Settings' App info)
                // send no event of their own, and the closing launcher's comes last. Use the app window.
                val app = appInFront()
                // This app counts when one of its own screens opens, not for its lock overlay.
                if (pkg == packageName && app != packageName && event.className != MainActivity::class.java.name) return
                val front = if (pkg == packageName) pkg else app ?: pkg
                // A reward app opening can send its event before its window is listed: look again
                // at once, so it can't be used before the lock is up.
                if (front != pkg && isRewardApp(pkg)) recheckFront(pkg)
                if (front in ignored && front != packageName) return
                windowClass = if (front == pkg) event.className?.toString() else null
                setForeground(front)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                // Only browsers (the URL changes), guarded screens and reward apps (scrolled before
                // their window event was seen, or still live in Recents) need a closer look.
                if (pkg !in BROWSER_URL_IDS && pkg !in GUARDED_PACKAGES && !isRewardApp(pkg)) return
                if (pkg != foreground?.packageName) {
                    // A screen that came to the front without a window event of its own (from recents).
                    if (appInFront() != pkg) return
                    windowClass = null
                    setForeground(pkg)
                } else {
                    // A reward app already in front: nothing on it to read again.
                    if (pkg !in BROWSER_URL_IDS && pkg !in GUARDED_PACKAGES) return
                    foreground = read(pkg)
                    // An address being typed reads as unknown; once Enter is pressed the page may
                    // not change again for a while, so look again shortly.
                    if (pkg in BROWSER_URL_IDS && foreground?.url == null) recheckBrowser(pkg)
                }
            }
            else -> return
        }
        trackUsage(foreground)
        evaluate()
    }

    /**
     * The app on top, ignoring overlays (the lock screen), the keyboard and system bars. A reward
     * app still on screen in Recents, split screen or a pop-up view counts (see [FrontApp]).
     */
    private fun appInFront(): String? = runCatching {
        val apps = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { w -> w.root?.packageName?.toString()?.let { AppWindow(it, w.isActive) } }
        FrontApp.pick(apps, ::isRewardApp) { it in BROWSER_URL_IDS }
    }.getOrNull()

    /** True when [pkg] would be locked if it were in front now (no time, or a locked day). */
    private fun lockedNow(pkg: String): Boolean {
        val live = economyRepository.live.value ?: return false
        if (protectionRepository.protection.value.emergencyUnlocked) return false
        val active = live.snapshot.active
        if (active != null && !active.expired(live.snapshot.now) && live.economy.config.reward(active.session.targetId)?.packages?.contains(pkg) == true) return false
        if (live.economy.config.rules.prepaid) {
            val reward = RewardMatcher(live.economy.config.rewards).forPackage(pkg) ?: return false
            if (live.economy.spendable(reward.id, live.snapshot) > 0) return false
        }
        return Enforcer.decide(live.economy, live.snapshot, Foreground(pkg), protectionRepository.protection.value) != null
    }

    /** True for an app whose use is blocked or metered (an app reward that blocks). */
    private fun isRewardApp(pkg: String): Boolean {
        val config = economyRepository.live.value?.economy?.config ?: return false
        return RewardMatcher(config.rewards).forPackage(pkg)?.hardBlock == true
    }

    /** Once per flick: its scroll events keep coming for a moment after it's sent home. */
    private val sendHome = app.timeeconomy.core.Debounce(1_000)

    private var frontRecheck: kotlinx.coroutines.Job? = null

    /** Looks again shortly whether [pkg] has come to the front, and blocks it at once if so. */
    private fun recheckFront(pkg: String) {
        frontRecheck?.cancel()
        frontRecheck = scope.launch {
            for (wait in listOf(50L, 150L, 300L, 600L)) {
                delay(wait)
                if (foreground?.packageName == pkg) return@launch
                if (appInFront() != pkg) continue
                windowClass = null
                setForeground(pkg)
                trackUsage(foreground)
                evaluate()
                return@launch
            }
        }
    }

    private fun setForeground(pkg: String) {
        if (pkg != foreground?.packageName) Log.d(TAG, "Front: $pkg")
        if (pkg !in GUARDED_PACKAGES) UsageAccessPass.revoke()
        // This app in front is a plain app (nothing to cover), so metering stops a running reward.
        foreground = if (pkg == packageName) Foreground(pkg).also { site.window(pkg) } else read(pkg)
        // Settings screens (App info, the accessibility list) often fill in after the window
        // appears: look again shortly.
        if (pkg in GUARDED_PACKAGES) {
            scope.launch {
                for (wait in listOf(300L, 1_000L)) {
                    delay(wait)
                    if (foreground?.packageName != pkg) return@launch
                    foreground = read(pkg)
                    evaluate()
                }
            }
        }
    }

    private var browserRecheck: kotlinx.coroutines.Job? = null

    private fun recheckBrowser(pkg: String) {
        browserRecheck?.cancel()
        browserRecheck = scope.launch {
            for (wait in listOf(300L, 700L, 1_000L, 2_000L)) {
                delay(wait)
                if (foreground?.packageName != pkg) return@launch
                val fg = read(pkg)
                foreground = fg
                trackUsage(fg)
                evaluate()
                if (fg.url != null) return@launch
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        running = false
        runCatching { unregisterReceiver(screenOff) }
        if (::overlay.isInitialized) overlay.destroy()
        if (::bubble.isInitialized) bubble.hide()
        scope.cancel()
        super.onDestroy()
    }

    private fun read(pkg: String): Foreground {
        // The active window can be this app's lock overlay (after it's tapped), which would hide
        // the browser's address bar: read the app's own window then.
        val root = rootInActiveWindow?.takeIf { it.packageName == pkg }
            ?: runCatching {
                windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root?.packageName == pkg }?.root
            }.getOrNull()
            ?: rootInActiveWindow
        // While the address bar is being typed in, its text is a draft, not the page: treat the
        // page as unknown (keep things as they are) instead of locking on half-typed addresses.
        val typing = runCatching { windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } }.getOrDefault(false)
        val bar = BROWSER_URL_IDS[pkg]?.let { ids ->
            ids.firstNotNullOfOrNull { id -> root?.findAccessibilityNodeInfosByViewId(id)?.firstOrNull() }
                ?.takeIf { !it.isFocused && !typing }
                ?.text?.toString()
        }
        // The site stays while this browser stays in front, also when the bar can't be read
        // (scrolled away, fullscreen video) or reads blank: only another site changes it.
        // Chrome's New Tab page has no address bar on phones: without this the last site would
        // stay, and a Browsing session go on after Back to the start page.
        val startPage = BROWSER_START_PAGE_IDS[pkg]?.any { id ->
            root?.findAccessibilityNodeInfosByViewId(id)?.isNotEmpty() == true
        } == true
        val url = if (pkg in BROWSER_URL_IDS) site.addressBar(pkg, bar, startPage) else null.also { site.window(pkg) }
        // Granting Usage access (for block suggestions) lists this app too, but can't switch blocking off.
        val usageAccessScreen = windowClass?.contains("UsageAccess", ignoreCase = true) == true || UsageAccessPass.isActive()
        val name = getString(R.string.app_name)
        // The active window can still be the previous one during a transition, so check every
        // window that belongs to the guarded app.
        val roots = listOfNotNull(root) + runCatching { windows.mapNotNull { it.root }.filter { it.packageName == pkg } }.getOrDefault(emptyList())
        val tamper = pkg in GUARDED_PACKAGES && !usageAccessScreen &&
            roots.any { mentions(it, name) }
        return Foreground(pkg, url, tamper)
    }

    /**
     * True when a node under [root] shows [text]. Walks the tree itself: Compose screens (like
     * Settings' App info) don't answer findAccessibilityNodeInfosByText.
     */
    private fun mentions(root: AccessibilityNodeInfo, text: String): Boolean {
        if (root.findAccessibilityNodeInfosByText(text)?.isNotEmpty() == true) return true
        val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(root) }
        var seen = 0
        while (queue.isNotEmpty() && seen < 2_000) {
            val node = queue.removeFirst()
            seen++
            if (node.text?.contains(text) == true || node.contentDescription?.contains(text) == true) return true
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
        return false
    }

    private fun evaluate() {
        if (!::overlay.isInitialized) return
        val live = economyRepository.live.value ?: return
        val fg = foreground
        updateBubble(live, fg)
        if (meter(live, fg)) return
        // A browser page that can't be read right now (address bar being typed in) keeps an
        // existing lock up rather than dropping it.
        if (fg != null && fg.packageName in BROWSER_URL_IDS && fg.url == null && overlay.isShowing) return
        val block = fg?.let { Enforcer.decide(live.economy, live.snapshot, it, protectionRepository.protection.value) }
            ?.takeIf { System.currentTimeMillis() - leavingAt > LEAVE_MILLIS }
        if (block == null) {
            if (overlay.isShowing) {
                Log.d(TAG, "Lock down: ${fg?.packageName} ${fg?.url?.let(RewardMatcher::hostOf) ?: ""}")
                overlay.hide()
            }
            return
        }
        val config = live.economy.config
        val snap = live.snapshot
        // "Earn time" opens the app on Today to pick an activity; not while one is running.
        val running = snap.active?.session?.takeIf { it.kind == SessionKind.ACTIVITY }?.let { config.activity(it.targetId) }
        val earnLabel = if (running != null) null else "Earn time"
        val startLastLabel = if (running != null) null else sessionController.lastActivity()?.let { "Start ${it.name}" }
        // A break on a locked day: bought time beyond it waits until the day unlocks.
        val breakOnLockedDay = snap.onBreak?.takeIf { snap.blackout == null && !snap.unlock.unlocked }

        val state = when (block) {
            Block.Tamper -> {
                lockedRewardId = null
                LockOverlayState(
                    LockOverlayState.Kind.TAMPER,
                    "Protected",
                    "Strict mode is on.",
                )
            }
            is Block.LockedReward -> {
                lockedRewardId = block.reward.id
                // Blocked websites are all unlocked by one Browsing session.
                val name = if (block.reward.id == BROWSING_REWARD_ID) {
                    fg?.url?.let(RewardMatcher::hostOf)?.removePrefix("www.") ?: "This website"
                } else {
                    block.reward.name
                }
                when (val gate = block.gate) {
                    is Gate.Blackout -> LockOverlayState(
                        LockOverlayState.Kind.BEDTIME, "Sleep", "Until ${time(gate.endsAt, live)}",
                    )
                    is Gate.FocusCapReached -> LockOverlayState(
                        LockOverlayState.Kind.FOCUS_CAP, "Break used up",
                        "Until ${time(gate.windowEndsAt, live)}",
                        earnLabel = earnLabel,
                        startLastLabel = startLastLabel,
                    )
                    is Gate.Locked -> LockOverlayState(
                        LockOverlayState.Kind.LOCKED, "Not yet",
                        buildList {
                            if (!gate.unlock.workMet) add("${formatMinutes(gate.unlock.workLeftMillis)} work")
                            if (!gate.unlock.productiveMet) add("${formatMinutes(gate.unlock.productiveLeftMillis)} productive")
                        }.joinToString(" · ") + " left",
                        earnLabel = earnLabel,
                        startLastLabel = startLastLabel,
                    )
                    Gate.ZeroBalance -> LockOverlayState(
                        LockOverlayState.Kind.ZERO_BALANCE, "Out of points",
                        running?.let { "${it.name} is running" } ?: "You have ${formatPoints(snap.points)}",
                        earnLabel = earnLabel,
                        startLastLabel = startLastLabel,
                    )
                    is Gate.NeedsPurchase -> LockOverlayState(
                        LockOverlayState.Kind.BUY, "$name is locked",
                        "You have ${formatPoints(snap.points)}",
                        earnLabel = earnLabel,
                        startLastLabel = startLastLabel,
                        buyMaxMinutes = (gate.buyableMillis / 60_000).toInt(),
                        buyMilliPerMinute = block.reward.cost.milliPerMinute,
                        breakLeftMinutes = breakOnLockedDay?.let { (java.time.Duration.between(snap.now, it.end).toMillis() / 60_000).toInt() },
                        breakEndsAt = breakOnLockedDay?.let { time(it.end, live) },
                    )
                    is Gate.NoSession -> LockOverlayState(
                        LockOverlayState.Kind.NO_SESSION, "$name is locked",
                        "${formatMinutes(gate.spendableMillis)} available",
                        earnLabel = earnLabel,
                        startLastLabel = startLastLabel,
                        spendLabel = "Start ${block.reward.name} (${formatMinutes(gate.spendableMillis)})",
                    )
                    Gate.Open -> return
                }
            }
        }
        val front = fg ?: return
        val host = front.url?.let(RewardMatcher::hostOf)
        val key = "${front.packageName}|$host|${state.kind}"
        val nowMillis = System.currentTimeMillis()
        val last = loggedBlock
        if (last == null || last.first != key || nowMillis - last.second > 60_000) {
            loggedBlock = key to nowMillis
            if (block is Block.LockedReward) {
                eventLog.log(EventLog.Type.BLOCKED, block.reward.id, mapOf("kind" to state.kind.name, "package" to front.packageName, "host" to host))
            } else {
                eventLog.log(EventLog.Type.TAMPER_BLOCKED, front.packageName, mapOf("screen" to windowClass))
            }
        }
        bubble.hide()
        if (!overlay.isShowing) Log.d(TAG, "Lock up: ${fg?.packageName} ${fg?.url?.let(RewardMatcher::hostOf) ?: ""}")
        overlay.show(state)
    }

    /** The reward session the pill is following, since when it's in front, and the time left last seen. */
    private var pillSession: String? = null
    private var pillSince = 0L
    private var pillLastLeft: Long? = null

    /**
     * The little time-left pill over a reward app while its time ticks (not over this app). It
     * flashes on a schedule (see [PillSchedule]) and vibrates softly at the 5- and 1-minute marks.
     */
    private fun updateBubble(live: EconomyRepository.Live, fg: Foreground?) {
        val active = live.snapshot.active
        val stopAt = active?.mustStopAt
        if (active == null || active.session.kind != SessionKind.REWARD || stopAt == null ||
            fg == null || fg.packageName == packageName || overlay.isShowing
        ) {
            bubble.hide()
            pillSession = null
            return
        }
        val now = System.currentTimeMillis()
        if (pillSession != active.session.id) {
            pillSession = active.session.id
            pillSince = now
            pillLastLeft = null
        }
        val settings = pillSettings.settings.value
        val left = (stopAt.toEpochMilli() - live.snapshot.now.toEpochMilli()).coerceAtLeast(0)
        // Events come many times a second; only a change in the time left can cross a mark.
        if (left != pillLastLeft) {
            if (PillSchedule.vibrate(pillLastLeft, left, settings)) Haptics.play(this, settings.vibration)
            pillLastLeft = left
        }
        if (!PillSchedule.visible(left, now - pillSince, settings)) {
            bubble.hide()
            return
        }
        val name = live.economy.config.reward(active.session.targetId)?.name ?: "Reward"
        bubble.show("$name · ${formatClock(left)} left", red = PillSchedule.red(left))
    }

    private fun onOverlayAction(action: LockOverlayAction) {
        eventLog.log(
            EventLog.Type.LOCK_ACTION, lockedRewardId,
            mapOf("action" to action.javaClass.simpleName, "minutes" to (action as? LockOverlayAction.Buy)?.minutes),
        )
        when (action) {
            LockOverlayAction.StartEarning -> {
                foreground = null
                site.clear()
                leavingAt = System.currentTimeMillis()
                overlay.hide()
                // A fresh task opens on Today.
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                )
            }
            LockOverlayAction.StartLast -> {
                val id = sessionController.lastActivity()?.id ?: return
                scope.launch {
                    sessionController.startActivity(id)
                    leave()
                }
            }
            LockOverlayAction.StartReward -> {
                val id = lockedRewardId ?: return
                scope.launch { if (sessionController.startReward(id)) overlay.hide() }
            }
            is LockOverlayAction.Buy -> {
                val id = lockedRewardId ?: return
                // Once bought, the next evaluation sees the time and starts metering.
                scope.launch { sessionController.buy(id, action.minutes) }
            }
            LockOverlayAction.Close -> leave()
        }
    }

    /**
     * Hide the lock and send the user to the home screen, away from the blocked app. In a browser,
     * first open a neutral page (in a tab this app reuses), so opening the browser again doesn't
     * land on the blocked site; Back alone can't leave a site that was the tab's first page.
     */
    private fun leave() {
        val browser = foreground?.packageName?.takeIf { it in BROWSER_URL_IDS }
        foreground = null
        site.clear()
        leavingAt = System.currentTimeMillis()
        overlay.hide()
        if (browser == null) {
            performGlobalAction(GLOBAL_ACTION_HOME)
            return
        }
        val opened = runCatching {
            startActivity(
                Intent(Intent.ACTION_VIEW, android.net.Uri.parse(LEAVE_PAGE))
                    .setPackage(browser)
                    .putExtra(android.provider.Browser.EXTRA_APPLICATION_ID, packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.isSuccess
        scope.launch {
            delay(150)
            if (!opened) performGlobalAction(GLOBAL_ACTION_BACK)
            delay(600)
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
    }

    /**
     * Prepaid metering: starts a reward session while its app (or, for Browsing, a blocked site)
     * is in front and there is time for it, and stops it when something else comes to the front.
     * Returns true when it just started a session, so the lock isn't flashed meanwhile.
     */
    private fun meter(live: EconomyRepository.Live, fg: Foreground?): Boolean {
        val economy = live.economy
        val snap = live.snapshot
        if (!economy.config.rules.prepaid || protectionRepository.protection.value.emergencyUnlocked) return false
        val target = fg?.let { rewardInFront(economy.config, it) }
        // In a browser whose address bar can't be read right now, keep things as they are.
        val unknown = fg != null && fg.packageName in BROWSER_URL_IDS && fg.url == null
        return when (val action = Meter.decide(economy, snap, target, unknown, sessionController.localRewardSessionId)) {
            MeterAction.None -> false
            is MeterAction.Stop -> {
                scope.launch { sessionController.stopReward(snap.active?.session?.targetId ?: return@launch) }
                false
            }
            is MeterAction.Start -> {
                if (overlay.isShowing) overlay.hide()
                // Screen events come in bursts; start once and wait for the live state to catch up.
                val now = System.currentTimeMillis()
                val last = pendingStart
                if (last == null || last.first != action.rewardId || now - last.second > 5_000) {
                    pendingStart = action.rewardId to now
                    scope.launch { sessionController.startReward(action.rewardId) }
                }
                true
            }
        }
    }

    /** The reward whose time is used by what's in front: an app's reward, or Browsing for a blocked site. */
    private fun rewardInFront(config: app.timeeconomy.core.Config, fg: Foreground): String? {
        val matcher = RewardMatcher(config.rewards)
        matcher.forPackage(fg.packageName)?.let { return it.id }
        val blocked = fg.url?.let { matcher.forUrl(it) } ?: return null
        if (!blocked.hardBlock) return null
        return config.reward(BROWSING_REWARD_ID)?.takeIf { !it.archived }?.id ?: blocked.id
    }

    private fun time(instant: Instant, live: EconomyRepository.Live): String =
        instant.atZone(live.economy.zone).toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))

    companion object {
        /** True while Android has this service connected (see [DeviceStatus]). */
        @Volatile var running = false
            private set

        /** How long the lock stays down after Close or Earn time, while the user is sent away. */
        private const val LEAVE_MILLIS = 1_500L
        private const val TAG = "Blocker"
        /** Page a browser is sent to when the lock is closed. */
        private const val LEAVE_PAGE = "https://www.google.com/"

        /** Address bar view ids of common browsers. */
        val BROWSER_URL_IDS: Map<String, List<String>> = mapOf(
            "com.android.chrome" to listOf("com.android.chrome:id/url_bar"),
            "com.chrome.beta" to listOf("com.chrome.beta:id/url_bar"),
            "com.brave.browser" to listOf("com.brave.browser:id/url_bar"),
            "com.microsoft.emmx" to listOf("com.microsoft.emmx:id/url_bar"),
            "com.opera.browser" to listOf("com.opera.browser:id/url_field"),
            "com.sec.android.app.sbrowser" to listOf("com.sec.android.app.sbrowser:id/location_bar_edit_text"),
            "org.mozilla.firefox" to listOf(
                "org.mozilla.firefox:id/mozac_browser_toolbar_url_view",
                "org.mozilla.firefox:id/url_bar_title",
            ),
            "com.duckduckgo.mobile.android" to listOf("com.duckduckgo.mobile.android:id/omnibarTextInput"),
        )

        /** Views only a browser's start page (New Tab page) has. */
        val BROWSER_START_PAGE_IDS: Map<String, List<String>> =
            listOf("com.android.chrome", "com.chrome.beta", "com.brave.browser", "com.microsoft.emmx")
                .associateWith { listOf("$it:id/ntp_content") }

        /** Screens that could switch the blocker off: settings and the uninstaller. */
        val GUARDED_PACKAGES: Set<String> = setOf(
            "com.android.settings",
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
        )
    }
}
