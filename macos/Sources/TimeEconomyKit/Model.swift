import Foundation

/// Milliseconds since the Unix epoch. Used instead of `Date` so rule math is exact.
public typealias Millis = Int64

public extension Millis {
    static func now() -> Millis { Millis((Date().timeIntervalSince1970 * 1000).rounded()) }
    var date: Date { Date(timeIntervalSince1970: TimeInterval(self) / 1000) }
}

public let minuteMillis: Millis = 60_000

/// Earn rate: `activityMinutes` of activity earns `rewardMinutes` of reward time (e.g. 3:1).
public struct Rate: Codable, Hashable, Sendable {
    public var activityMinutes: Int
    public var rewardMinutes: Int

    public init(_ activityMinutes: Int, _ rewardMinutes: Int) {
        self.activityMinutes = activityMinutes
        self.rewardMinutes = rewardMinutes
    }

    public func earned(_ activityMillis: Millis) -> Millis {
        activityMillis * Millis(rewardMinutes) / Millis(activityMinutes)
    }
}

public struct Activity: Codable, Hashable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var rate: Rate
    public var archived: Bool

    public init(id: String, name: String, rate: Rate, archived: Bool = false) {
        self.id = id; self.name = name; self.rate = rate; self.archived = archived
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

    public init(id: String, name: String, packages: Set<String> = [], domains: Set<String> = [],
                hardBlock: Bool = true, archived: Bool = false) {
        self.id = id; self.name = name; self.packages = packages; self.domains = domains
        self.hardBlock = hardBlock; self.archived = archived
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

public struct Config: Codable, Hashable, Sendable {
    public var activities: [Activity] = []
    public var rewards: [Reward] = []
    public var grants: [DailyGrant] = []
    public var windows: [ScheduleWindow] = []

    public init(activities: [Activity] = [], rewards: [Reward] = [], grants: [DailyGrant] = [], windows: [ScheduleWindow] = []) {
        self.activities = activities; self.rewards = rewards; self.grants = grants; self.windows = windows
    }

    public var blackouts: [ScheduleWindow] { windows.filter { $0.type == .BLACKOUT } }
    public var focusWindows: [ScheduleWindow] { windows.filter { $0.type == .FOCUS } }
    public func activity(_ id: String) -> Activity? { activities.first { $0.id == id } }
    public func reward(_ id: String) -> Reward? { rewards.first { $0.id == id } }
}

public enum SessionKind: String, Codable, Sendable { case ACTIVITY, REWARD }

public struct Session: Codable, Hashable, Identifiable, Sendable {
    public var id: String
    public var kind: SessionKind
    public var targetId: String
    public var start: Millis
    public var end: Millis?

    public init(id: String, kind: SessionKind, targetId: String, start: Millis, end: Millis? = nil) {
        self.id = id; self.kind = kind; self.targetId = targetId; self.start = start; self.end = end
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
