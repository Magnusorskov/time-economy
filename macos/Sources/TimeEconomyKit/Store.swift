import Foundation

/// Everything the Mac keeps on disk. Small enough to rewrite as one JSON file on each change.
public struct StoredData: Codable, Sendable {
    public var config = Config()
    public var sessions: [Session] = []
    /// Config rows (any table) changed here and not yet pushed.
    public var dirtyConfigIds: Set<String> = []
    /// Sessions created or stopped here and not yet pushed.
    public var unsyncedSessionIds: Set<String> = []
    /// Pull cursor (last `updated_at` seen) per table.
    public var cursors: [String: String] = [:]
    public var lastSyncedAt: Millis?
    // Added for editing on the Mac; optional so older data files still load.
    /// Grants and windows deleted here, kept until the deletion is pushed.
    public var deletedGrants: [DailyGrant]?
    public var deletedWindows: [ScheduleWindow]?
    /// Rules changed here and not yet pushed.
    public var rulesDirty: Bool?
    /// Events for stats, kept until pushed (optional so older data files still load).
    public var pendingEvents: [AppEvent]?
    /// Each version of the settings, kept on this device only (rule 16: edits never rewrite the past).
    public var configHistory: [ConfigVersion]?
    /// The settings history all devices share (supabase config_history), once pulled.
    public var sharedHistory: [ItemChange]?
    /// The account this Mac's own history was uploaded to the shared history for.
    public var sharedHistoryUploadedFor: String?
    /// The phone's emergency password hash and work start times (rule 23), once pulled.
    public var sharedSettings: SharedSettings?
    /// The last work break started on this Mac (see `resumeAfterBreak`).
    public var localBreakId: String?

    public init() {}
}

/// Something that happened, for stats (same `events` table and types as the phone's EventLog).
public struct AppEvent: Codable, Hashable, Sendable {
    public var id: String
    public var at: Millis
    public var type: String
    public var subject: String?
    public var detail: [String: String]

    public init(type: String, subject: String? = nil, detail: [String: String] = [:], at: Millis = .now()) {
        self.id = UUID().uuidString.lowercased(); self.at = at; self.type = type; self.subject = subject; self.detail = detail
    }

    public enum Kind {
        /// A blocked site was in front while locked. subject: host.
        public static let blocked = "BLOCKED"
        /// Time with an app in front. subject: bundle id; detail: seconds, host (browsers).
        public static let appUsage = "APP_USAGE"
        public static let rulesChanged = "RULES_CHANGED"
        /// Website blocking helper installed.
        public static let protection = "PROTECTION"
    }
}

/// Local state for the Mac app: config, sessions and the sync outbox, persisted to disk.
@MainActor
public final class Store: ObservableObject {
    @Published public private(set) var data: StoredData { didSet { sharedVersions = nil } }
    private let url: URL

    public init(url: URL = Store.defaultURL) {
        self.url = url
        if let raw = try? Data(contentsOf: url), let decoded = try? JSONDecoder().decode(StoredData.self, from: raw) {
            data = decoded
        } else {
            data = StoredData()
        }
    }

    public nonisolated static var defaultURL: URL {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("TimeEconomy", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir.appendingPathComponent("data.json")
    }

    /// Rewards are always prepaid on the Mac too (rule 15): minutes are bought, then used.
    public var economy: Economy {
        var config = data.config
        config.rules.prepaid = true
        // The history all devices share once it has been pulled (so every device shows the same
        // balance), else this Mac's own.
        if sharedVersions == nil { sharedVersions = ConfigTimeline.versions(data.sharedHistory ?? [], current: data.config) }
        let shared = sharedVersions ?? []
        let history = (shared.isEmpty ? data.configHistory ?? [] : shared).map { v -> ConfigVersion in
            var v = v
            v.config.rules.prepaid = true
            return v
        }
        return Economy(config: config, history: history)
    }

    public func snapshot(now: Millis = .now()) -> Snapshot { economy.snapshot(data.sessions, now: now) }

    /// The shared history as config versions, worked out again after each change.
    private var sharedVersions: [ConfigVersion]?

    /// Mutate and persist.
    public func update(_ change: (inout StoredData) -> Void) {
        var copy = data
        change(&copy)
        data = copy
        save()
    }

    private func save() {
        recordConfigVersion()
        do {
            let raw = try JSONEncoder().encode(data)
            try raw.write(to: url, options: .atomic)
        } catch {
            NSLog("TimeEconomy: failed to save: \(error)")
        }
    }

    /// Keeps a copy of the settings each time they change. The first copy covers all of the past.
    private func recordConfigVersion() {
        var history = data.configHistory ?? []
        guard history.last?.config != data.config else { return }
        history.append(ConfigVersion(since: history.isEmpty ? 0 : .now(), config: data.config))
        data.configHistory = history
    }

    // ---- sessions --------------------------------------------------------------------------

    public var running: Session? { data.sessions.last { $0.end == nil && !$0.deleted } }

    /// Starts a session, stopping whatever is running (single active session).
    @discardableResult
    public func start(_ kind: SessionKind, _ targetId: String, now: Millis = .now()) -> Session? {
        if kind == .REWARD, !economy.canStartReward(targetId, snapshot(now: now)) { return nil }
        let session = Session(id: UUID().uuidString.lowercased(), kind: kind, targetId: targetId, start: now)
        update { d in
            Self.stopRunning(&d, at: now)
            d.sessions.append(session)
            d.unsyncedSessionIds.insert(session.id)
        }
        return session
    }

    /// Buys minutes of a reward with points. The core caps it at what's allowed at that moment.
    @discardableResult
    public func buy(_ rewardId: String, minutes: Int, now: Millis = .now()) -> Bool {
        guard minutes > 0, economy.buyable(rewardId, snapshot(now: now)) > 0 else { return false }
        let session = Session(id: UUID().uuidString.lowercased(), kind: .PURCHASE, targetId: rewardId,
                              start: now, end: now, minutes: minutes)
        update { d in
            d.sessions.append(session)
            d.unsyncedSessionIds.insert(session.id)
        }
        return true
    }

    /// Stops whatever runs because the user said so: a break that paused it won't start it again.
    /// (Only this Mac needs to know, so the break isn't pushed for it.)
    public func stopRunning(at time: Millis = .now()) {
        update { d in
            for r in d.sessions where r.end == nil && !r.deleted {
                for i in d.sessions.indices where d.sessions[i].kind == .BREAK && d.sessions[i].targetId == r.id {
                    d.sessions[i].targetId = BreakResume.noTarget
                }
            }
            Self.stopRunning(&d, at: time)
        }
    }

    /// Pauses the running activity: it stops earning, and its clock freezes until resumed.
    public func pause(now: Millis = .now()) {
        update { d in
            guard let i = d.sessions.lastIndex(where: { $0.end == nil && $0.kind == .ACTIVITY && !$0.deleted && $0.pausedAt == nil }) else { return }
            d.sessions[i].pausedAt = max(now, d.sessions[i].start)
            d.unsyncedSessionIds.insert(d.sessions[i].id)
        }
    }

    /// Resumes the paused activity: the clock carries on from where it was.
    public func resume(now: Millis = .now()) {
        update { d in
            guard let i = d.sessions.lastIndex(where: { $0.end == nil && !$0.deleted && $0.pausedAt != nil }),
                  let at = d.sessions[i].pausedAt else { return }
            // At least 1 ms, so the pause state always moves forward.
            d.sessions[i].pausedMillis += max(1, now - at)
            d.sessions[i].pausedAt = nil
            d.unsyncedSessionIds.insert(d.sessions[i].id)
        }
    }

    /// Where a session stopped at `time` ends: a paused one ends where its pause began.
    private static func endFor(_ s: Session, at time: Millis) -> Millis {
        max(min(time, s.pausedAt ?? time), s.start)
    }

    public func stop(_ id: String, at time: Millis) {
        update { d in
            guard let i = d.sessions.firstIndex(where: { $0.id == id && $0.end == nil }) else { return }
            d.sessions[i].end = Self.endFor(d.sessions[i], at: time)
            d.unsyncedSessionIds.insert(id)
            Self.dropShortActivities(&d)
        }
    }

    /// Starts the daily work break (rule 20): rewards open for `minutes` even while the day is
    /// locked. A running activity pauses for it and carries on when it ends (`resumeAfterBreak`),
    /// like on the phone. Nil when it isn't allowed now.
    @discardableResult
    public func startBreak(now: Millis = .now()) -> Session? {
        let minutes = data.config.rules.breakMinutes
        let snap = snapshot(now: now)
        guard minutes > 0, snap.onBreak == nil, !snap.breakTakenToday else { return nil }
        let running = data.sessions.last { $0.end == nil && $0.kind == .ACTIVITY && !$0.deleted && $0.pausedAt == nil }
        let session = Session(id: UUID().uuidString.lowercased(), kind: .BREAK, targetId: running?.id ?? BreakResume.noTarget,
                              start: now, end: now + Millis(minutes) * 60_000)
        update { d in
            if let running, let i = d.sessions.firstIndex(where: { $0.id == running.id }) {
                d.sessions[i].pausedAt = max(now, d.sessions[i].start)
                d.unsyncedSessionIds.insert(running.id)
            }
            d.sessions.append(session)
            d.unsyncedSessionIds.insert(session.id)
            d.localBreakId = session.id
        }
        return session
    }

    /// Once a break is over, carries on with the activity it paused: resumes it, or starts it again
    /// when a reward stopped it during the break (only if the break started on this Mac, so a stop
    /// on purpose here is respected). Returns what it did.
    @discardableResult
    public func resumeAfterBreak(now: Millis = .now()) -> BreakResume.Action? {
        let local = data.localBreakId
        guard let action = BreakResume.due(data.sessions, now: now, mayRestart: { $0 == local }) else { return nil }
        switch action {
        case let .resume(_, sessionId, _, at):
            update { d in
                guard let i = d.sessions.firstIndex(where: { $0.id == sessionId && $0.end == nil }),
                      let pausedAt = d.sessions[i].pausedAt else { return }
                d.sessions[i].pausedMillis += max(1, max(at, pausedAt) - pausedAt)
                d.sessions[i].pausedAt = nil
                d.unsyncedSessionIds.insert(sessionId)
            }
        case let .restart(_, sessionId, activityId, at):
            update { d in
                d.sessions.append(Session(id: sessionId, kind: .ACTIVITY, targetId: activityId, start: min(at, now)))
                d.unsyncedSessionIds.insert(sessionId)
            }
        }
        return action
    }

    /// Ends the running break early.
    public func endBreak(now: Millis = .now()) {
        update { d in
            for i in d.sessions.indices where d.sessions[i].kind == .BREAK && !d.sessions[i].deleted
                && d.sessions[i].start <= now && (d.sessions[i].end ?? now) > now {
                d.sessions[i].end = now
                d.unsyncedSessionIds.insert(d.sessions[i].id)
            }
        }
    }

    /// Today's workday start (minutes since midnight) as set on the phone, or nil.
    public func todayStartMinute(now: Millis = .now()) -> Int? {
        data.sharedSettings?.workStarts[WorkLog.isoWeekday(now)]
    }

    /// Adds today's work from `start` to `end` that ran without the timer (rule 23), after checking
    /// the phone's emergency password. Returns what's wrong instead when it can't be added.
    /// `notShared`: the phone hasn't shared its password and start times yet, so nothing is added.
    public enum LogWorkResult: Equatable { case added, wrongPassword, notShared, problem(WorkLog.Problem) }

    public func logWork(start: Millis, end: Millis, password: String, now: Millis = .now()) -> LogWorkResult {
        guard let shared = data.sharedSettings else { return .notShared }
        if let hash = shared.passwordHash, !PasswordHasher.verify(password, hash) {
            log(AppEvent(type: "PROTECTION", detail: ["action": "LOG_WORK_WRONG_PASSWORD"]))
            return .wrongPassword
        }
        if let p = WorkLog.check(start: start, end: end, now: now, startMinuteOfDay: todayStartMinute(now: now),
                                 config: data.config, sessions: data.sessions) { return .problem(p) }
        guard let session = WorkLog.session(id: UUID().uuidString.lowercased(), config: data.config, start: start, end: end)
        else { return .problem(.noWork) }
        update { d in
            d.sessions.append(session)
            d.unsyncedSessionIds.insert(session.id)
        }
        log(AppEvent(type: "PROTECTION", detail: ["action": "LOG_WORK"]))
        return .added
    }

    /// Deletes a session (rule 18). It syncs, so other devices drop it too.
    public func delete(_ id: String) {
        update { d in
            guard let i = d.sessions.firstIndex(where: { $0.id == id }) else { return }
            d.sessions[i].deleted = true
            d.unsyncedSessionIds.insert(id)
        }
    }

    /// Activity sessions under a minute aren't kept (they'd earn nothing).
    private static func dropShortActivities(_ d: inout StoredData) {
        for i in d.sessions.indices where d.sessions[i].kind == .ACTIVITY && !d.sessions[i].deleted {
            if let end = d.sessions[i].end, d.sessions[i].activeMillis(end) < 60_000 {
                d.sessions[i].deleted = true
                d.unsyncedSessionIds.insert(d.sessions[i].id)
            }
        }
    }

    private static func stopRunning(_ d: inout StoredData, at time: Millis) {
        for i in d.sessions.indices where d.sessions[i].end == nil {
            d.sessions[i].end = endFor(d.sessions[i], at: time)
            d.unsyncedSessionIds.insert(d.sessions[i].id)
        }
        dropShortActivities(&d)
    }

    // ---- editing (pushed by the next sync) ------------------------------------------------------

    public func save(activity: Activity) {
        update { Self.upsert(&$0.config.activities, activity); $0.dirtyConfigIds.insert(activity.id) }
    }

    public func save(reward: Reward) {
        update { Self.upsert(&$0.config.rewards, reward); $0.dirtyConfigIds.insert(reward.id) }
    }

    /// Websites belong only to Browsing; moves any left on other rewards (older setups or synced in).
    public func moveSitesToBrowsing() {
        for r in data.config.sitesMovedToBrowsing() { save(reward: r) }
    }

    public func save(grant: DailyGrant) {
        update { Self.upsert(&$0.config.grants, grant); $0.dirtyConfigIds.insert(grant.id) }
    }

    public func save(window: ScheduleWindow) {
        update { Self.upsert(&$0.config.windows, window); $0.dirtyConfigIds.insert(window.id) }
    }

    public func save(rules: Rules) {
        update { $0.config.rules = rules; $0.rulesDirty = true }
        log(AppEvent(type: AppEvent.Kind.rulesChanged, detail: [
            "workMinutes": (1...7).map { String(rules.workMinutes[$0] ?? 0) }.joined(separator: ","),
            "workMinutesB": (1...7).map { String(rules.workMinutesB[$0] ?? 0) }.joined(separator: ","),
            "weekAMonday": rules.weekAMonday?.description ?? "",
            "productiveMinutesPerDay": String(rules.productiveMinutesPerDay),
            "weeklyReset": String(rules.weeklyReset),
        ]))
    }

    /// Queues an event for the next sync (the oldest are dropped past 20,000 unsynced).
    public func log(_ event: AppEvent) {
        update { d in
            var list = d.pendingEvents ?? []
            list.append(event)
            if list.count > 20_000 { list.removeFirst(list.count - 20_000) }
            d.pendingEvents = list
        }
    }

    public func deleteGrant(_ id: String) {
        update { d in
            guard let g = d.config.grants.first(where: { $0.id == id }) else { return }
            d.config.grants.removeAll { $0.id == id }
            d.dirtyConfigIds.remove(id)
            d.deletedGrants = (d.deletedGrants ?? []) + [g]
        }
    }

    public func deleteWindow(_ id: String) {
        update { d in
            guard let w = d.config.windows.first(where: { $0.id == id }) else { return }
            d.config.windows.removeAll { $0.id == id }
            d.dirtyConfigIds.remove(id)
            d.deletedWindows = (d.deletedWindows ?? []) + [w]
        }
    }

    // ---- sync bookkeeping (used by SyncEngine) -------------------------------------------------

    /// Merge a server session: earliest stop wins; a running copy never reopens a stopped one.
    func applyRemote(session remote: Session) {
        if let i = data.sessions.firstIndex(where: { $0.id == remote.id }) {
            let local = data.sessions[i]
            let ends = [local.end, remote.end].compactMap { $0 }
            data.sessions[i].end = ends.min()
            data.sessions[i].deleted = local.deleted || remote.deleted
            // Pause states only move forward; the later one wins.
            let pause = local.withPause(of: remote)
            data.sessions[i].pausedMillis = pause.pausedMillis
            data.sessions[i].pausedAt = pause.pausedAt
            let localNewer = (local.end != nil && (remote.end == nil || local.end! < remote.end!)) || (local.deleted && !remote.deleted)
                || pause.pausedMillis != remote.pausedMillis || pause.pausedAt != remote.pausedAt
            if !localNewer { data.unsyncedSessionIds.remove(remote.id) }
        } else {
            data.sessions.append(remote)
            data.sessions.sort { ($0.start, $0.id) < ($1.start, $1.id) }
        }
    }

    func applyRemote(activity: Activity) {
        guard !data.dirtyConfigIds.contains(activity.id) else { return }
        Self.upsert(&data.config.activities, activity)
    }

    func applyRemote(reward: Reward) {
        guard !data.dirtyConfigIds.contains(reward.id) else { return }
        Self.upsert(&data.config.rewards, reward)
    }

    func applyRemote(grant: DailyGrant, deleted: Bool) {
        guard !data.dirtyConfigIds.contains(grant.id), !(data.deletedGrants ?? []).contains(where: { $0.id == grant.id }) else { return }
        data.config.grants.removeAll { $0.id == grant.id }
        if !deleted { data.config.grants.append(grant) }
    }

    func applyRemote(window: ScheduleWindow, deleted: Bool) {
        guard !data.dirtyConfigIds.contains(window.id), !(data.deletedWindows ?? []).contains(where: { $0.id == window.id }) else { return }
        data.config.windows.removeAll { $0.id == window.id }
        if !deleted { data.config.windows.append(window) }
    }

    func applyRemote(rules: Rules) {
        guard data.rulesDirty != true else { return }
        data.config.rules = rules
    }

    func commitRemote() { save() }

    private static func upsert<T: Identifiable>(_ list: inout [T], _ item: T) where T.ID == String {
        if let i = list.firstIndex(where: { $0.id == item.id }) { list[i] = item } else { list.append(item) }
    }
}
