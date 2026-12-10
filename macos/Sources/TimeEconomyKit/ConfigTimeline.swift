import Foundation

// Mirrors android/core/src/main/kotlin/app/timeeconomy/core/ConfigTimeline.kt.

/// One settings item as it was from `ItemChange.since` on.
public enum ConfigItem: Codable, Hashable, Sendable {
    case activity(Activity)
    case reward(Reward)
    case grant(DailyGrant)
    case window(ScheduleWindow)
    case rules(Rules)
}

/// A change to one settings item, from the history all devices share (supabase config_history).
/// `kind` is the synced table (activities, rewards, grants, windows, rules) and `item` is nil when
/// the item was deleted.
public struct ItemChange: Codable, Hashable, Sendable {
    public var kind: String
    public var itemId: String
    public var since: Millis
    public var item: ConfigItem?

    public init(kind: String, itemId: String, since: Millis, item: ConfigItem?) {
        self.kind = kind; self.itemId = itemId; self.since = since; self.item = item
    }

    /// Identifies the history row (its primary key on the server, less the user).
    public var key: String { "\(kind)|\(itemId)|\(since)" }
}

/// Builds the settings history from the shared item changes, so every device settles finished
/// sessions with the same settings and shows the same balance.
public enum ConfigTimeline {
    public static let activities = "activities"
    public static let rewards = "rewards"
    public static let grants = "grants"
    public static let windows = "windows"
    public static let rules = "rules"

    /// The config versions the `changes` describe. At each moment an item is as its latest change
    /// up to then says; before its first change it is as that first change says (it may have been
    /// made before the history started). `current` gives the setting the history doesn't carry
    /// (prepaid) and the rules when no rules change is known.
    public static func versions(_ changes: [ItemChange], current: Config) -> [ConfigVersion] {
        if changes.isEmpty { return [] }
        let byItem = Dictionary(grouping: changes) { "\($0.kind)|\($0.itemId)" }.values
            .map { $0.sorted { $0.since < $1.since } }
        func at(_ t: Millis?) -> Config {
            let items = byItem.compactMap { list -> ConfigItem? in
                guard let t else { return list.first?.item }
                return (list.last { $0.since <= t } ?? list.first)?.item
            }
            var c = Config()
            for item in items {
                switch item {
                case .activity(let a): c.activities.append(a)
                case .reward(let r): c.rewards.append(r)
                case .grant(let g): c.grants.append(g)
                case .window(let w): c.windows.append(w)
                case .rules(let r): c.rules = r
                }
            }
            if !items.contains(where: { if case .rules = $0 { return true } else { return false } }) { c.rules = current.rules }
            c.rules.prepaid = current.rules.prepaid
            c.activities.sort { $0.id < $1.id }
            c.rewards.sort { $0.id < $1.id }
            c.grants.sort { $0.id < $1.id }
            c.windows.sort { $0.id < $1.id }
            return c
        }
        var out = [ConfigVersion(since: 0, config: at(nil))]
        for t in Set(changes.map(\.since)).sorted() {
            let c = at(t)
            if c != out.last!.config { out.append(ConfigVersion(since: t, config: c)) }
        }
        return out
    }

    /// The item changes in a device's own `history`, for uploading it to the shared history once.
    /// Only items that changed between two versions are included, so a version recorded when a
    /// change arrived from another device adds nothing new. With `includeFirst` false the first
    /// version (which covers the past) is left out, so only one device's view of the past is used.
    public static func changes(of history: [ConfigVersion], includeFirst: Bool) -> [ItemChange] {
        var out: [ItemChange] = []
        var before: [String: (kind: String, id: String, item: ConfigItem)] = [:]
        for (i, v) in history.sorted(by: { $0.since < $1.since }).enumerated() {
            let now = items(of: v.config)
            if i > 0 || includeFirst {
                for (key, e) in now.sorted(by: { $0.key < $1.key }) where before[key]?.item != e.item {
                    out.append(ItemChange(kind: e.kind, itemId: e.id, since: v.since, item: e.item))
                }
                // Grants and windows can be deleted; activities and rewards are only archived.
                for (key, e) in before.sorted(by: { $0.key < $1.key }) where now[key] == nil && (e.kind == grants || e.kind == windows) {
                    out.append(ItemChange(kind: e.kind, itemId: e.id, since: v.since, item: nil))
                }
            }
            before = now
        }
        return out
    }

    private static func items(of c: Config) -> [String: (kind: String, id: String, item: ConfigItem)] {
        var m: [String: (kind: String, id: String, item: ConfigItem)] = [:]
        func put(_ kind: String, _ id: String, _ item: ConfigItem) { m["\(kind)|\(id)"] = (kind, id, item) }
        for var a in c.activities { a.style = Style(); put(activities, a.id, .activity(a)) }
        for var r in c.rewards { r.style = Style(); put(rewards, r.id, .reward(r)) }
        for g in c.grants { put(grants, g.id, .grant(g)) }
        for w in c.windows { put(windows, w.id, .window(w)) }
        var r = c.rules
        r.prepaid = false
        put(rules, "", .rules(r))
        return m
    }
}
