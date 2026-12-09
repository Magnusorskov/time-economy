package app.timeeconomy.core

/** What the blocker should cover the screen with, if anything. */
sealed interface Block {
    /** A reward's app or website that is locked for [gate]'s reason. */
    data class LockedReward(val reward: Reward, val gate: Gate) : Block

    /** A settings or uninstall screen that could switch the blocker off. */
    data object Tamper : Block
}

/** What is in front of the user right now. */
data class Foreground(
    val packageName: String,
    /** Address bar text when the foreground app is a supported browser. */
    val url: String? = null,
    /** True when the screen is a settings/uninstall page that names this app. */
    val tamperScreen: Boolean = false,
)

data class Protection(
    /** Strict mode guards the blocker's own settings. Off until the user turns it on. */
    val strict: Boolean = false,
    /** An emergency unlock is active: nothing is blocked. */
    val emergencyUnlocked: Boolean = false,
)

object Enforcer {
    fun decide(economy: Economy, snapshot: Snapshot, foreground: Foreground, protection: Protection): Block? {
        if (protection.emergencyUnlocked) return null
        if (foreground.tamperScreen && protection.strict) return Block.Tamper

        val matcher = RewardMatcher(economy.config.rewards)
        val app = matcher.forPackage(foreground.packageName)
        if (app != null) {
            if (!app.hardBlock) return null
            val gate = economy.gate(app.id, snapshot)
            return if (gate == Gate.Open) null else Block.LockedReward(app, gate)
        }

        // A website: blocked sites are unlocked all at once by a Browsing session, not per site.
        val site = foreground.url?.let { matcher.forUrl(it) } ?: return null
        if (!site.hardBlock) return null
        val browsing = economy.config.reward(BROWSING_REWARD_ID)?.takeIf { !it.archived }
            ?: return economy.gate(site.id, snapshot).let { if (it == Gate.Open) null else Block.LockedReward(site, it) }
        val gate = economy.sessionGate(browsing.id, snapshot)
        return if (gate == Gate.Open) null else Block.LockedReward(browsing, gate)
    }
}
