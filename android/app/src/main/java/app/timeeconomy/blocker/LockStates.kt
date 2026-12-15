package app.timeeconomy.blocker

import app.timeeconomy.core.BROWSING_REWARD_ID
import app.timeeconomy.core.Block
import app.timeeconomy.core.Foreground
import app.timeeconomy.core.Gate
import app.timeeconomy.core.RewardMatcher
import app.timeeconomy.core.SessionKind
import app.timeeconomy.data.EconomyRepository
import app.timeeconomy.formatMinutes
import app.timeeconomy.formatPoints
import app.timeeconomy.service.SessionController
import java.time.Instant
import java.time.format.DateTimeFormatter

/** What the lock screen says for a [Block]: shared by the blocker and the banking-pause fallback. */
object LockStates {

    /** Null when nothing should cover the screen after all ([Gate.Open]). */
    fun build(block: Block, fg: Foreground?, live: EconomyRepository.Live, sessionController: SessionController): LockOverlayState? {
        val config = live.economy.config
        val snap = live.snapshot
        // "Earn time" opens the app on Today to pick an activity; not while one is running.
        val running = snap.active?.session?.takeIf { it.kind == SessionKind.ACTIVITY }?.let { config.activity(it.targetId) }
        val earnLabel = if (running != null) null else "Earn time"
        val startLastLabel = if (running != null) null else sessionController.lastActivity()?.let { "Start ${it.name}" }
        // A break on a locked day: bought time beyond it waits until the day unlocks.
        val breakOnLockedDay = snap.onBreak?.takeIf { snap.blackout == null && !snap.unlock.unlocked }
        return when (block) {
            Block.Tamper -> {
                LockOverlayState(
                    LockOverlayState.Kind.TAMPER,
                    "Protected",
                    "Strict mode is on.",
                )
            }
            is Block.LockedReward -> {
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
                    Gate.Open -> null
                }
            }
        }
    }

    /** Browsers while blocking is paused for banking: websites can't be checked, so they wait. */
    fun paused(): LockOverlayState = LockOverlayState(
        LockOverlayState.Kind.PAUSED,
        "Blocking is paused",
        "Browsers stay locked until blocking is back on.",
        resumeLabel = "Turn blocking back on",
    )

    private fun time(instant: Instant, live: EconomyRepository.Live): String =
        instant.atZone(live.economy.zone).toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))
}
