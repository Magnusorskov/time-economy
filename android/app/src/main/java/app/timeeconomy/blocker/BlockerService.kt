package app.timeeconomy.blocker

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import app.timeeconomy.R
import app.timeeconomy.core.Block
import app.timeeconomy.core.Enforcer
import app.timeeconomy.core.Foreground
import app.timeeconomy.core.BROWSING_REWARD_ID
import app.timeeconomy.core.Gate
import app.timeeconomy.core.SessionKind
import app.timeeconomy.data.AppearanceRepository
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.data.ProtectionRepository
import app.timeeconomy.formatMinutes
import app.timeeconomy.service.SessionController
import dagger.hilt.android.AndroidEntryPoint
import java.time.Instant
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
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

    private val scope = MainScope()
    private lateinit var overlay: OverlayController
    private var ignored: Set<String> = emptySet()
    private var foreground: Foreground? = null
    private var lockedRewardId: String? = null
    private var earnActivityId: String? = null
    /** Class of the current Settings screen, e.g. "...UsageAccessSettingsActivity". */
    private var windowClass: String? = null

    override fun onServiceConnected() {
        overlay = OverlayController(this) { appearanceRepository.appearance.value }
        overlay.onAction = ::onOverlayAction
        val imes = getSystemService(InputMethodManager::class.java)?.enabledInputMethodList?.map { it.packageName }.orEmpty()
        ignored = setOf(packageName, "com.android.systemui") + imes
        scope.launch {
            combine(economyRepository.live.filterNotNull(), protectionRepository.protection) { _, _ -> }
                .collect { evaluate() }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        if (pkg in ignored) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                windowClass = event.className?.toString()
                foreground = read(pkg)
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                // Only browsers (the URL changes) and guarded screens need a closer look.
                if (pkg != foreground?.packageName || (pkg !in BROWSER_URL_IDS && pkg !in GUARDED_PACKAGES)) return
                foreground = read(pkg)
            }
            else -> return
        }
        evaluate()
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (::overlay.isInitialized) overlay.hide()
        scope.cancel()
        super.onDestroy()
    }

    private fun read(pkg: String): Foreground {
        val root = rootInActiveWindow
        val url = BROWSER_URL_IDS[pkg]?.let { ids ->
            ids.firstNotNullOfOrNull { id -> root?.findAccessibilityNodeInfosByViewId(id)?.firstOrNull()?.text?.toString() }
        }
        // Granting Usage access (for block suggestions) lists this app too, but can't switch blocking off.
        val usageAccessScreen = windowClass?.contains("UsageAccess", ignoreCase = true) == true
        val tamper = pkg in GUARDED_PACKAGES && !usageAccessScreen &&
            root?.findAccessibilityNodeInfosByText(getString(R.string.app_name))?.isNotEmpty() == true
        return Foreground(pkg, url, tamper)
    }

    private fun evaluate() {
        if (!::overlay.isInitialized) return
        val live = economyRepository.live.value ?: return
        val fg = foreground
        val block = fg?.let { Enforcer.decide(live.economy, live.snapshot, it, protectionRepository.protection.value) }
        if (block == null) {
            if (overlay.isShowing) overlay.hide()
            return
        }
        val config = live.economy.config
        val snap = live.snapshot
        // Earn-to-unlock suggests the activity used most recently, or the first one.
        val earn = snap.settlements.lastOrNull { it.session.kind == SessionKind.ACTIVITY }
            ?.let { config.activity(it.session.targetId) }?.takeIf { !it.archived }
            ?: config.activities.firstOrNull { !it.archived }
        earnActivityId = earn?.id
        val earnLabel = earn?.let { "Start a ${it.name} session to earn time" }

        val state = when (block) {
            Block.Tamper -> {
                lockedRewardId = null
                LockOverlayState(
                    LockOverlayState.Kind.TAMPER,
                    "Protected",
                    "Strict mode keeps the blocker switched on. If you really need to change it, use the emergency unlock in Time Economy.",
                )
            }
            is Block.LockedReward -> {
                lockedRewardId = block.reward.id
                // Blocked websites are all unlocked by one Browsing session.
                val name = if (block.reward.id == BROWSING_REWARD_ID) "This website" else block.reward.name
                when (val gate = block.gate) {
                    is Gate.Blackout -> LockOverlayState(
                        LockOverlayState.Kind.BEDTIME, "Bedtime", "$name is locked until ${time(gate.endsAt, live)}. Sleep well.",
                    )
                    is Gate.FocusCapReached -> LockOverlayState(
                        LockOverlayState.Kind.FOCUS_CAP, "Focus time",
                        "You've used this focus window's reward time. $name unlocks again at ${time(gate.windowEndsAt, live)}.",
                        earnLabel = earnLabel,
                    )
                    is Gate.Locked -> LockOverlayState(
                        LockOverlayState.Kind.LOCKED, "Not yet",
                        "$name unlocks after " + buildList {
                            if (!gate.unlock.workMet) add("${formatMinutes(gate.unlock.workLeftMillis)} more work")
                            if (!gate.unlock.productiveMet) add("${formatMinutes(gate.unlock.productiveLeftMillis)} more productive time")
                        }.joinToString(" and ") + " today.",
                        earnLabel = earnLabel,
                    )
                    Gate.ZeroBalance -> LockOverlayState(
                        LockOverlayState.Kind.ZERO_BALANCE, "Out of points",
                        "You don't have enough points for $name. Earn some to unlock it.",
                        earnLabel = earnLabel,
                    )
                    is Gate.NoSession -> LockOverlayState(
                        LockOverlayState.Kind.NO_SESSION, "$name is locked",
                        (if (block.reward.id == BROWSING_REWARD_ID) "Start Browsing to unlock all blocked websites." else "Start a session to use $name.") +
                            " You have ${formatMinutes(gate.spendableMillis)} available.",
                        earnLabel = earnLabel,
                        spendLabel = "Start ${block.reward.name} (${formatMinutes(gate.spendableMillis)})",
                    )
                    Gate.Open -> return
                }
            }
        }
        overlay.show(state)
    }

    private fun onOverlayAction(action: LockOverlayAction) {
        when (action) {
            LockOverlayAction.StartEarning -> {
                val id = earnActivityId ?: return
                scope.launch { sessionController.startActivity(id) }
                leave()
            }
            LockOverlayAction.StartReward -> {
                val id = lockedRewardId ?: return
                scope.launch { if (sessionController.startReward(id)) overlay.hide() }
            }
            LockOverlayAction.Close -> leave()
        }
    }

    /** Hide the lock and send the user to the home screen, away from the blocked app. */
    private fun leave() {
        foreground = null
        overlay.hide()
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    private fun time(instant: Instant, live: EconomyRepository.Live): String =
        instant.atZone(live.economy.zone).toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))

    companion object {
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

        /** Screens that could switch the blocker off: settings and the uninstaller. */
        val GUARDED_PACKAGES: Set<String> = setOf(
            "com.android.settings",
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
        )
    }
}
