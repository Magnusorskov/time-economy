import Foundation

/// Milliseconds since the Unix epoch. Used instead of `Date` so rule math is exact.
public typealias Millis = Int64

public extension Millis {
    static func now() -> Millis { Millis((Date().timeIntervalSince1970 * 1000).rounded()) }
    var date: Date { Date(timeIntervalSince1970: TimeInterval(self) / 1000) }
}

public let minuteMillis: Millis = 60_000

/// Points per minute, in thousandths (1500 = 1.5 pt/min). Ledger amounts are milli-points.
public struct PointRate: Codable, Hashable, Sendable {
    public var milliPerMinute: Int

    public init(_ milliPerMinute: Int) { self.milliPerMinute = milliPerMinute }

    public static let one = PointRate(1000)

    /// Milli-points earned or spent over `millis` (rounded down).
    public func points(for millis: Millis) -> Millis { millis * Millis(milliPerMinute) / minuteMillis }

    /// Time `milliPoints` buys at this rate (rounded down). Free rates never run out.
    public func millis(for milliPoints: Millis) -> Millis {
        milliPerMinute == 0 ? .max : max(0, milliPoints) * minuteMillis / Millis(milliPerMinute)
    }
}

public struct Activity: Codable, Hashable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var earn: PointRate
    /// Work counts toward the work target instead of productive time.
    public var work: Bool
    /// Deleted in the apps: hidden, but past sessions still count.
    public var archived: Bool
    /// Whether time on it counts toward the daily productive minutes (work never does).
    public var countsProductive: Bool = true
    public var style = Style()

    public init(id: String, name: String, earn: PointRate, work: Bool = false, archived: Bool = false,
                countsProductive: Bool = true, style: Style = Style()) {
        self.id = id; self.name = name; self.earn = earn; self.work = work; self.archived = archived
        self.countsProductive = countsProductive; self.style = style
    }

    /// Earns points, isn't work, and is marked as productive.
    public var productive: Bool { !work && countsProductive && earn.milliPerMinute > 0 }

    private enum CodingKeys: String, CodingKey { case id, name, earn, work, archived, countsProductive, style }

    // Tolerates data saved before points existed (it is replaced on the next sync).
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decode(String.self, forKey: .name)
        earn = try c.decodeIfPresent(PointRate.self, forKey: .earn) ?? .one
        work = try c.decodeIfPresent(Bool.self, forKey: .work) ?? false
        archived = try c.decodeIfPresent(Bool.self, forKey: .archived) ?? false
        countsProductive = try c.decodeIfPresent(Bool.self, forKey: .countsProductive) ?? true
        style = try c.decodeIfPresent(Style.self, forKey: .style) ?? Style()
    }
}

/// How an activity or reward looks in the apps: list order, icon key and colour (ARGB).
public struct Style: Codable, Hashable, Sendable {
    public var position: Int = 0
    public var icon: String?
    public var color: Int64?
    public init(position: Int = 0, icon: String? = nil, color: Int64? = nil) { self.position = position; self.icon = icon; self.color = color }
}

public struct Reward: Codable, Hashable, Identifiable, Sendable {
    public var id: String
    public var name: String
    /// Android package names (kept so the Mac doesn't drop them when syncing).
    public var packages: Set<String>
    /// Web domains, e.g. "youtube.com" (subdomains match too). Blocked on the Mac in M5.
    public var domains: Set<String>
    public var hardBlock: Bool
    public var archived: Bool
    /// Points per minute while a session runs (after any grant minutes).
    public var cost: PointRate
    public var style = Style()

    public init(id: String, name: String, packages: Set<String> = [], domains: Set<String> = [],
                hardBlock: Bool = true, archived: Bool = false, cost: PointRate = .one, style: Style = Style()) {
        self.id = id; self.name = name; self.packages = packages; self.domains = domains
        self.hardBlock = hardBlock; self.archived = archived; self.cost = cost; self.style = style
    }

    /// No app or website to watch (e.g. Reading): its sessions are started and stopped by hand
    /// and keep running whatever is in front.
    public var isManual: Bool { packages.isEmpty && domains.isEmpty && id != browsingRewardId }

    private enum CodingKeys: String, CodingKey { case id, name, packages, domains, hardBlock, archived, cost, style }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decode(String.self, forKey: .name)
        packages = try c.decodeIfPresent(Set<String>.self, forKey: .packages) ?? []
        domains = try c.decodeIfPresent(Set<String>.self, forKey: .domains) ?? []
        hardBlock = try c.decodeIfPresent(Bool.self, forKey: .hardBlock) ?? true
        archived = try c.decodeIfPresent(Bool.self, forKey: .archived) ?? false
        cost = try c.decodeIfPresent(PointRate.self, forKey: .cost) ?? .one
        style = try c.decodeIfPresent(Style.self, forKey: .style) ?? Style()
    }
}

public struct DailyGrant: Codable, Hashable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var minutesPerDay: Int
    public var rewardIds: Set<String>

    public init(id: String, name: String, minutesPerDay: Int, rewardIds: Set<String>) {
        self.id = id; self.name = name; self.minutesPerDay = minutesPerDay; self.rewardIds = rewardIds
    }
}

/// A recurring daily window. If `endMinute <= startMinute` it runs overnight.
/// `days` are ISO weekdays (1 = Monday ... 7 = Sunday) the window *starts* on.
public struct TimeWindow: Codable, Hashable, Sendable {
    public var startMinute: Int
    public var endMinute: Int
    public var days: Set<Int>

    public init(startMinute: Int, endMinute: Int, days: Set<Int> = Set(1...7)) {
        self.startMinute = startMinute; self.endMinute = endMinute; self.days = days
    }

    public var overnight: Bool { endMinute <= startMinute }
}

public enum WindowType: String, Codable, Sendable { case BLACKOUT, FOCUS }

/// A blackout (no rewards at all) or a focus window (rewards capped at `capMinutes`).
public struct ScheduleWindow: Codable, Hashable, Identifiable, Sendable {
    public var id: String
    public var type: WindowType
    public var window: TimeWindow
    public var capMinutes: Int

    public init(id: String, type: WindowType, window: TimeWindow, capMinutes: Int = 0) {
        self.id = id; self.type = type; self.window = window; self.capMinutes = capMinutes
    }
}

/// Daily unlock requirements and the weekly reset (spec rules 11 and 12). Defaults require nothing.
public struct Rules: Codable, Hashable, Sendable {
    /// Work minutes needed per ISO weekday, 1 (Mon) ... 7 (Sun); missing or 0 = none.
    /// Work beyond a day's need counts toward later days of the same week (rule 12).
    public var workMinutes: [Int: Int] = [:]
    /// Alternating weeks: when set, the week starting this Monday is an A week (uses `workMinutes`)
    /// and every other week is a B week (uses `workMinutesB`). Nil = every week is the same.
    public var weekAMonday: Day?
    public var workMinutesB: [Int: Int] = [:]
    public var productiveMinutesPerDay = 0
    /// Points expire each Monday 00:00.
    public var weeklyReset = false
    /// Prepaid rewards (rule 15): time is bought upfront and reward sessions only use bought time.
    /// Not stored or synced: the apps always turn it on.
    public var prepaid = false
    /// Length of the work break started with a button, in minutes (0 = none).
    public var breakMinutes = 0

    public init(workMinutes: [Int: Int] = [:], weekAMonday: Day? = nil, workMinutesB: [Int: Int] = [:],
                productiveMinutesPerDay: Int = 0, weeklyReset: Bool = false, prepaid: Bool = false, breakMinutes: Int = 0) {
        self.workMinutes = workMinutes; self.weekAMonday = weekAMonday; self.workMinutesB = workMinutesB
        self.productiveMinutesPerDay = productiveMinutesPerDay; self.weeklyReset = weeklyReset
        self.prepaid = prepaid; self.breakMinutes = breakMinutes
    }

    /// The same work minutes on each of `days` (Mon-Fri by default).
    public static func sameEveryDay(_ minutes: Int, days: Set<Int> = Set(1...5)) -> [Int: Int] {
        Dictionary(uniqueKeysWithValues: days.map { ($0, minutes) })
    }

    /// A week's total: the sum of its days.
    public func workMinutesInWeek(weekB: Bool) -> Int { (weekB ? workMinutesB : workMinutes).values.reduce(0) { $0 + max(0, $1) } }

    private enum CodingKeys: String, CodingKey {
        case workMinutes, weekAMonday, workMinutesB, productiveMinutesPerDay, weeklyReset, breakMinutes
        // Before per-day hours (older data files).
        case workMinutesPerDay, workDays
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        if let byDay = try c.decodeIfPresent([Int: Int].self, forKey: .workMinutes) {
            workMinutes = byDay
        } else {
            let perDay = try c.decodeIfPresent(Int.self, forKey: .workMinutesPerDay) ?? 0
            let days = try c.decodeIfPresent(Set<Int>.self, forKey: .workDays) ?? Set(1...5)
            workMinutes = perDay > 0 ? Self.sameEveryDay(perDay, days: days) : [:]
        }
        weekAMonday = try c.decodeIfPresent(Day.self, forKey: .weekAMonday)
        workMinutesB = try c.decodeIfPresent([Int: Int].self, forKey: .workMinutesB) ?? [:]
        productiveMinutesPerDay = try c.decodeIfPresent(Int.self, forKey: .productiveMinutesPerDay) ?? 0
        weeklyReset = try c.decodeIfPresent(Bool.self, forKey: .weeklyReset) ?? false
        breakMinutes = try c.decodeIfPresent(Int.self, forKey: .breakMinutes) ?? 0
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(workMinutes, forKey: .workMinutes)
        try c.encodeIfPresent(weekAMonday, forKey: .weekAMonday)
        try c.encode(workMinutesB, forKey: .workMinutesB)
        try c.encode(productiveMinutesPerDay, forKey: .productiveMinutesPerDay)
        try c.encode(weeklyReset, forKey: .weeklyReset)
        try c.encode(breakMinutes, forKey: .breakMinutes)
    }
}

public struct Config: Codable, Hashable, Sendable {
    public var rules = Rules()
    public var activities: [Activity] = []
    public var rewards: [Reward] = []
    public var grants: [DailyGrant] = []
    public var windows: [ScheduleWindow] = []

    public init(rules: Rules = Rules(), activities: [Activity] = [], rewards: [Reward] = [], grants: [DailyGrant] = [],
                windows: [ScheduleWindow] = []) {
        self.rules = rules; self.activities = activities; self.rewards = rewards; self.grants = grants; self.windows = windows
    }

    /// This config plus the activities and rewards of `current` it doesn't have. Each device records
    /// config versions when it sees a change, so a version saved before an activity synced to this
    /// device lacks it, though the other device already earned with it. Using today's definition for
    /// such items keeps every device's balance the same.
    public func withItems(from current: Config) -> Config {
        let acts = Set(activities.map(\.id)), rews = Set(rewards.map(\.id))
        let missingActs = current.activities.filter { !acts.contains($0.id) }
        let missingRews = current.rewards.filter { !rews.contains($0.id) }
        if missingActs.isEmpty && missingRews.isEmpty { return self }
        var c = self
        c.activities += missingActs
        c.rewards += missingRews
        return c
    }

    private enum CodingKeys: String, CodingKey { case rules, activities, rewards, grants, windows }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        rules = try c.decodeIfPresent(Rules.self, forKey: .rules) ?? Rules()
        activities = try c.decodeIfPresent([Activity].self, forKey: .activities) ?? []
        rewards = try c.decodeIfPresent([Reward].self, forKey: .rewards) ?? []
        grants = try c.decodeIfPresent([DailyGrant].self, forKey: .grants) ?? []
        windows = try c.decodeIfPresent([ScheduleWindow].self, forKey: .windows) ?? []
    }

    public var blackouts: [ScheduleWindow] { windows.filter { $0.type == .BLACKOUT } }
    public var focusWindows: [ScheduleWindow] { windows.filter { $0.type == .FOCUS } }
    public func activity(_ id: String) -> Activity? { activities.first { $0.id == id } }
    public func reward(_ id: String) -> Reward? { rewards.first { $0.id == id } }
}

extension Config {
    /// Websites belong only to Browsing: one blocked-sites list. The rewards to save so that sites
    /// on other rewards (older setups) move to Browsing, or none when already so. Sites of archived
    /// or not-blocked rewards weren't blocked, so they're dropped rather than moved.
    public func sitesMovedToBrowsing() -> [Reward] {
        guard let browsing = reward(browsingRewardId) else { return [] }
        let others = rewards.filter { $0.id != browsingRewardId && !$0.domains.isEmpty }
        var updated = browsing
        for r in others where r.hardBlock && !r.archived { updated.domains.formUnion(r.domains) }
        if !updated.domains.isEmpty { updated.hardBlock = true }
        return (updated != browsing ? [updated] : []) + others.map { var r = $0; r.domains = []; return r }
    }
}

public enum SessionKind: String, Codable, Sendable {
    case ACTIVITY, REWARD
    /// Buying `minutes` of a reward with points. Instant: end equals start.
    case PURCHASE
    /// A work break the user started (rule 20): rewards may be used from start to end even before
    /// the day is unlocked. Its end is set when it starts; ending early moves it earlier.
    case BREAK
    /// Days off (rule 22): no work is needed on the days from start (local midnight of the first
    /// day) until end (local midnight after the last day). targetId says why: `DayOff.sick` or
    /// `DayOff.holiday`. Taken on the phone behind the emergency password; can be deleted.
    case DAY_OFF
    /// Work done while the timer wasn't running, added afterwards (rule 23): targetId is the Work
    /// activity, from start to end, today and in the past. Counts as work time like a Work session
    /// but earns no points. Added on the phone behind the emergency password; can be deleted.
    case LOGGED_WORK
}

/// Why a `.DAY_OFF` was taken (its target id). Fixed UUIDs, since target_id is a uuid column on
/// the server (the same values as the phone's DayOff).
public enum DayOff {
    public static let sick = "f6f48160-0285-386a-a7d7-c3fba5422e6b"
    public static let holiday = "a1a82b20-ba24-3955-a18c-97f83febeda3"
}

public struct Session: Codable, Hashable, Identifiable, Sendable {
    public var id: String
    public var kind: SessionKind
    public var targetId: String
    public var start: Millis
    public var end: Millis?
    /// Minutes bought, for purchases.
    public var minutes: Int = 0
    /// Deleted by the user: ignored everywhere (rule 18).
    public var deleted: Bool = false
    /// Activities: paused time from earlier pauses that have been resumed.
    public var pausedMillis: Millis = 0
    /// Activities: when the current pause began; nil while not paused.
    public var pausedAt: Millis?

    public init(id: String, kind: SessionKind, targetId: String, start: Millis, end: Millis? = nil, minutes: Int = 0, deleted: Bool = false,
                pausedMillis: Millis = 0, pausedAt: Millis? = nil) {
        self.id = id; self.kind = kind; self.targetId = targetId; self.start = start; self.end = end; self.minutes = minutes
        self.deleted = deleted; self.pausedMillis = pausedMillis; self.pausedAt = pausedAt
    }

    /// True while a running session is paused.
    public var paused: Bool { pausedAt != nil && end == nil }

    /// Paused time between `start` and `t`.
    public func pausedBy(_ t: Millis) -> Millis {
        let current = pausedAt.map { max(0, t - $0) } ?? 0
        return min(max(pausedMillis + current, 0), max(0, t - start))
    }

    /// Time actually running between `start` and `t` (pauses left out).
    public func activeMillis(_ t: Millis) -> Millis { max(0, t - start) - pausedBy(t) }

    /// Pause states only move forward: paused time only grows, and a pause comes after the resume
    /// before it. So two copies merge by keeping the later pause state; between two open pauses
    /// the earlier one wins (it counts less time). Same as Session.withPauseOf on the phone.
    public func withPause(of other: Session) -> Session {
        let mine = (pausedMillis, pausedAt != nil ? 1 : 0), theirs = (other.pausedMillis, other.pausedAt != nil ? 1 : 0)
        var later = self
        if theirs > mine {
            later = other
        } else if mine == theirs, let a = pausedAt, let b = other.pausedAt, b < a {
            later = other
        }
        var merged = self
        merged.pausedMillis = later.pausedMillis
        merged.pausedAt = later.pausedAt
        return merged
    }

    private enum CodingKeys: String, CodingKey { case id, kind, targetId, start, end, minutes, deleted, pausedMillis, pausedAt }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        kind = try c.decode(SessionKind.self, forKey: .kind)
        targetId = try c.decode(String.self, forKey: .targetId)
        start = try c.decode(Millis.self, forKey: .start)
        end = try c.decodeIfPresent(Millis.self, forKey: .end)
        minutes = try c.decodeIfPresent(Int.self, forKey: .minutes) ?? 0
        deleted = try c.decodeIfPresent(Bool.self, forKey: .deleted) ?? false
        pausedMillis = try c.decodeIfPresent(Millis.self, forKey: .pausedMillis) ?? 0
        pausedAt = try c.decodeIfPresent(Millis.self, forKey: .pausedAt)
    }
}

/// [start, end)
public struct Interval: Hashable, Sendable {
    public var start: Millis
    public var end: Millis
    public func contains(_ t: Millis) -> Bool { t >= start && t < end }
}

/// A local calendar day.
public struct Day: Hashable, Comparable, Codable, Sendable, CustomStringConvertible {
    public var year: Int, month: Int, day: Int
    public init(year: Int, month: Int, day: Int) { self.year = year; self.month = month; self.day = day }
    public static func < (a: Day, b: Day) -> Bool { (a.year, a.month, a.day) < (b.year, b.month, b.day) }
    public var description: String { String(format: "%04d-%02d-%02d", year, month, day) }
}
