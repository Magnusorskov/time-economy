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
    public var archived: Bool

    public init(id: String, name: String, earn: PointRate, work: Bool = false, archived: Bool = false) {
        self.id = id; self.name = name; self.earn = earn; self.work = work; self.archived = archived
    }

    /// Anything that earns points and isn't work.
    public var productive: Bool { !work && earn.milliPerMinute > 0 }

    private enum CodingKeys: String, CodingKey { case id, name, earn, work, archived }

    // Tolerates data saved before points existed (it is replaced on the next sync).
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decode(String.self, forKey: .name)
        earn = try c.decodeIfPresent(PointRate.self, forKey: .earn) ?? .one
        work = try c.decodeIfPresent(Bool.self, forKey: .work) ?? false
        archived = try c.decodeIfPresent(Bool.self, forKey: .archived) ?? false
    }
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

    public init(id: String, name: String, packages: Set<String> = [], domains: Set<String> = [],
                hardBlock: Bool = true, archived: Bool = false, cost: PointRate = .one) {
        self.id = id; self.name = name; self.packages = packages; self.domains = domains
        self.hardBlock = hardBlock; self.archived = archived; self.cost = cost
    }

    private enum CodingKeys: String, CodingKey { case id, name, packages, domains, hardBlock, archived, cost }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decode(String.self, forKey: .name)
        packages = try c.decodeIfPresent(Set<String>.self, forKey: .packages) ?? []
        domains = try c.decodeIfPresent(Set<String>.self, forKey: .domains) ?? []
        hardBlock = try c.decodeIfPresent(Bool.self, forKey: .hardBlock) ?? true
        archived = try c.decodeIfPresent(Bool.self, forKey: .archived) ?? false
        cost = try c.decodeIfPresent(PointRate.self, forKey: .cost) ?? .one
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
    public var workMinutesPerDay = 0
    public var workMinutesPerWeek = 0
    /// ISO weekdays 1 (Mon) ... 7 (Sun).
    public var workDays: Set<Int> = Set(1...5)
    public var productiveMinutesPerDay = 0
    /// Points expire each Monday 00:00.
    public var weeklyReset = false
    /// Prepaid rewards (rule 15): time is bought upfront and reward sessions only use bought time.
    /// Not stored or synced: the apps always turn it on.
    public var prepaid = false

    public init(workMinutesPerDay: Int = 0, workMinutesPerWeek: Int = 0, workDays: Set<Int> = Set(1...5),
                productiveMinutesPerDay: Int = 0, weeklyReset: Bool = false, prepaid: Bool = false) {
        self.workMinutesPerDay = workMinutesPerDay; self.workMinutesPerWeek = workMinutesPerWeek
        self.workDays = workDays; self.productiveMinutesPerDay = productiveMinutesPerDay; self.weeklyReset = weeklyReset
        self.prepaid = prepaid
    }

    private enum CodingKeys: String, CodingKey { case workMinutesPerDay, workMinutesPerWeek, workDays, productiveMinutesPerDay, weeklyReset }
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

public enum SessionKind: String, Codable, Sendable {
    case ACTIVITY, REWARD
    /// Buying `minutes` of a reward with points. Instant: end equals start.
    case PURCHASE
}

public struct Session: Codable, Hashable, Identifiable, Sendable {
    public var id: String
    public var kind: SessionKind
    public var targetId: String
    public var start: Millis
    public var end: Millis?
    /// Minutes bought, for purchases.
    public var minutes: Int = 0

    public init(id: String, kind: SessionKind, targetId: String, start: Millis, end: Millis? = nil, minutes: Int = 0) {
        self.id = id; self.kind = kind; self.targetId = targetId; self.start = start; self.end = end; self.minutes = minutes
    }

    private enum CodingKeys: String, CodingKey { case id, kind, targetId, start, end, minutes }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        kind = try c.decode(SessionKind.self, forKey: .kind)
        targetId = try c.decode(String.self, forKey: .targetId)
        start = try c.decode(Millis.self, forKey: .start)
        end = try c.decodeIfPresent(Millis.self, forKey: .end)
        minutes = try c.decodeIfPresent(Int.self, forKey: .minutes) ?? 0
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
