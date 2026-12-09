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

    public init() {}
}

/// Local state for the Mac app: config, sessions and the sync outbox, persisted to disk.
@MainActor
public final class Store: ObservableObject {
    @Published public private(set) var data: StoredData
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

    public var economy: Economy { Economy(config: data.config) }

    public func snapshot(now: Millis = .now()) -> Snapshot { economy.snapshot(data.sessions, now: now) }

    /// Mutate and persist.
    public func update(_ change: (inout StoredData) -> Void) {
        var copy = data
        change(&copy)
        data = copy
        save()
    }

    private func save() {
        do {
            let raw = try JSONEncoder().encode(data)
            try raw.write(to: url, options: .atomic)
        } catch {
            NSLog("TimeEconomy: failed to save: \(error)")
        }
    }

    // ---- sessions --------------------------------------------------------------------------

    public var running: Session? { data.sessions.last { $0.end == nil } }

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

    public func stopRunning(at time: Millis = .now()) {
        update { Self.stopRunning(&$0, at: time) }
    }

    public func stop(_ id: String, at time: Millis) {
        update { d in
            guard let i = d.sessions.firstIndex(where: { $0.id == id && $0.end == nil }) else { return }
            d.sessions[i].end = max(time, d.sessions[i].start)
            d.unsyncedSessionIds.insert(id)
        }
    }

    private static func stopRunning(_ d: inout StoredData, at time: Millis) {
        for i in d.sessions.indices where d.sessions[i].end == nil {
            d.sessions[i].end = max(time, d.sessions[i].start)
            d.unsyncedSessionIds.insert(d.sessions[i].id)
        }
    }

    // ---- sync bookkeeping (used by SyncEngine) -------------------------------------------------

    /// Merge a server session: earliest stop wins; a running copy never reopens a stopped one.
    func applyRemote(session remote: Session) {
        if let i = data.sessions.firstIndex(where: { $0.id == remote.id }) {
            let local = data.sessions[i]
            let ends = [local.end, remote.end].compactMap { $0 }
            data.sessions[i].end = ends.min()
            let localNewer = local.end != nil && (remote.end == nil || local.end! < remote.end!)
            if !localNewer { data.unsyncedSessionIds.remove(remote.id) }
        } else {
            data.sessions.append(remote)
            data.sessions.sort { ($0.start, $0.id) < ($1.start, $1.id) }
        }
    }

    func applyRemote(activity: Activity) {
        guard !data.dirtyConfigIds.contains(activity.id) else { return }
        upsert(&data.config.activities, activity)
    }

    func applyRemote(reward: Reward) {
        guard !data.dirtyConfigIds.contains(reward.id) else { return }
        upsert(&data.config.rewards, reward)
    }

    func applyRemote(grant: DailyGrant, deleted: Bool) {
        guard !data.dirtyConfigIds.contains(grant.id) else { return }
        data.config.grants.removeAll { $0.id == grant.id }
        if !deleted { data.config.grants.append(grant) }
    }

    func applyRemote(window: ScheduleWindow, deleted: Bool) {
        guard !data.dirtyConfigIds.contains(window.id) else { return }
        data.config.windows.removeAll { $0.id == window.id }
        if !deleted { data.config.windows.append(window) }
    }

    /// Rules are edited on the phone only, so the server copy always wins here.
    func applyRemote(rules: Rules) { data.config.rules = rules }

    func commitRemote() { save() }

    private func upsert<T: Identifiable>(_ list: inout [T], _ item: T) where T.ID == String {
        if let i = list.firstIndex(where: { $0.id == item.id }) { list[i] = item } else { list.append(item) }
    }
}
