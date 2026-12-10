package app.timeeconomy.core

import java.time.Instant

/** One settings item as it was from [ItemChange.since] on. */
sealed interface ConfigItem {
    data class ActivityItem(val activity: Activity) : ConfigItem
    data class RewardItem(val reward: Reward) : ConfigItem
    data class GrantItem(val grant: DailyGrant) : ConfigItem
    data class BlackoutItem(val window: BlackoutWindow) : ConfigItem
    data class FocusItem(val window: FocusWindow) : ConfigItem
    data class RulesItem(val rules: Rules) : ConfigItem
}

/**
 * A change to one settings item, from the history all devices share. [kind] is the synced table
 * (activities, rewards, grants, windows, rules) and [item] is null when the item was deleted.
 */
data class ItemChange(val kind: String, val itemId: String, val since: Instant, val item: ConfigItem?)

/**
 * Builds the settings history from the shared item changes, so every device settles finished
 * sessions with the same settings and shows the same balance.
 */
object ConfigTimeline {
    const val ACTIVITIES = "activities"
    const val REWARDS = "rewards"
    const val GRANTS = "grants"
    const val WINDOWS = "windows"
    const val RULES = "rules"

    /**
     * The config versions the [changes] describe. At each moment an item is as its latest change
     * up to then says; before its first change it is as that first change says (it may have been
     * made before the history started). [current] gives the setting the history doesn't carry
     * (prepaid) and the rules when no rules change is known.
     */
    fun versions(changes: List<ItemChange>, current: Config): List<ConfigVersion> {
        if (changes.isEmpty()) return emptyList()
        val byItem = changes.groupBy { it.kind to it.itemId }.values.map { list -> list.sortedBy { it.since } }
        fun at(t: Instant?): Config {
            val items = byItem.mapNotNull { list -> (t?.let { list.lastOrNull { c -> !c.since.isAfter(it) } } ?: list.first()).item }
            val rules = items.filterIsInstance<ConfigItem.RulesItem>().firstOrNull()?.rules ?: current.rules
            return Config(
                rules = rules.copy(prepaid = current.rules.prepaid),
                activities = items.filterIsInstance<ConfigItem.ActivityItem>().map { it.activity }.sortedBy { it.id },
                rewards = items.filterIsInstance<ConfigItem.RewardItem>().map { it.reward }.sortedBy { it.id },
                grants = items.filterIsInstance<ConfigItem.GrantItem>().map { it.grant }.sortedBy { it.id },
                blackouts = items.filterIsInstance<ConfigItem.BlackoutItem>().map { it.window }.sortedBy { it.id },
                focusWindows = items.filterIsInstance<ConfigItem.FocusItem>().map { it.window }.sortedBy { it.id },
            )
        }
        val out = mutableListOf(ConfigVersion(Instant.EPOCH, at(null)))
        for (t in changes.map { it.since }.distinct().sorted()) {
            val c = at(t)
            if (c != out.last().config) out += ConfigVersion(t, c)
        }
        return out
    }

    /**
     * The item changes in a device's own [history], for uploading it to the shared history once.
     * Only items that changed between two versions are included, so a version recorded when a
     * change arrived from another device adds nothing new. With [includeFirst] false the first
     * version (which covers the past) is left out, so only one device's view of the past is used.
     */
    fun changesOf(history: List<ConfigVersion>, includeFirst: Boolean): List<ItemChange> {
        val out = mutableListOf<ItemChange>()
        var before = emptyMap<Pair<String, String>, ConfigItem>()
        history.sortedBy { it.since }.forEachIndexed { i, v ->
            val now = itemsOf(v.config)
            if (i > 0 || includeFirst) {
                for ((key, item) in now) if (before[key] != item) out += ItemChange(key.first, key.second, v.since, item)
                // Grants and windows can be deleted; activities and rewards are only archived.
                for (key in before.keys - now.keys) if (key.first == GRANTS || key.first == WINDOWS) out += ItemChange(key.first, key.second, v.since, null)
            }
            before = now
        }
        return out
    }

    private fun itemsOf(c: Config): Map<Pair<String, String>, ConfigItem> = buildMap {
        c.activities.forEach { put(ACTIVITIES to it.id, ConfigItem.ActivityItem(it.copy(style = Style()))) }
        c.rewards.forEach { put(REWARDS to it.id, ConfigItem.RewardItem(it.copy(style = Style()))) }
        c.grants.forEach { put(GRANTS to it.id, ConfigItem.GrantItem(it)) }
        c.blackouts.forEach { put(WINDOWS to it.id, ConfigItem.BlackoutItem(it)) }
        c.focusWindows.forEach { put(WINDOWS to it.id, ConfigItem.FocusItem(it)) }
        put(RULES to "", ConfigItem.RulesItem(c.rules))
    }
}
