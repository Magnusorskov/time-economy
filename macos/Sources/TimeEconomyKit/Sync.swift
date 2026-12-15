import Foundation

public struct SupabaseConfig: Sendable {
    public var url: URL
    public var key: String

    /// Publishable values, the same ones the Android app ships with. Row-level security protects the data.
    public static let `default` = SupabaseConfig(
        url: URL(string: "https://xcfxtqlylotgoehlaglg.supabase.co")!,
        key: "sb_publishable_4QnZTJ6jC_k1fdUMH5iJIQ_4wtIVRkm"
    )
}

public struct SupabaseError: LocalizedError, Sendable {
    public var status: Int
    public var message: String
    public var errorDescription: String? { message }
}

/// Email/password auth with token refresh, plus PostgREST reads and upserts.
public actor SupabaseClient {
    private let config: SupabaseConfig
    private let defaults = UserDefaults.standard
    private let session = URLSession(configuration: .ephemeral)

    public init(config: SupabaseConfig = .default) { self.config = config }

    public nonisolated var signedInEmail: String? { UserDefaults.standard.string(forKey: "sb.email") }

    /// The signed-in user's id, for tables keyed by user (rules). Refreshed with every token.
    public func userId() async throws -> String {
        if let id = defaults.string(forKey: "sb.user") { return id }
        _ = try await accessToken()
        if let id = defaults.string(forKey: "sb.user") { return id }
        // Older sign-ins didn't store the id: force a refresh, whose answer includes the user.
        defaults.set(0, forKey: "sb.expires")
        _ = try await accessToken()
        guard let id = defaults.string(forKey: "sb.user") else { throw SupabaseError(status: 401, message: "Sign in again") }
        return id
    }

    public func signIn(email: String, password: String) async throws {
        try await auth(path: "auth/v1/token", query: [URLQueryItem(name: "grant_type", value: "password")],
                       body: ["email": email, "password": password])
    }

    public func signUp(email: String, password: String) async throws {
        try await auth(path: "auth/v1/signup", query: [], body: ["email": email, "password": password])
    }

    /// Sets a new password for the signed-in account (no email needed: the session proves who it is).
    public func changePassword(_ password: String) async throws {
        var req = URLRequest(url: config.url.appendingPathComponent("auth/v1/user"))
        req.httpMethod = "PUT"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try JSONSerialization.data(withJSONObject: ["password": password])
        try await authorize(&req)
        _ = try await raw(req)
    }

    public func signOut() {
        for key in ["sb.access", "sb.refresh", "sb.expires", "sb.email", "sb.user"] { defaults.removeObject(forKey: key) }
    }

    private func auth(path: String, query: [URLQueryItem], body: [String: String]) async throws {
        var comps = URLComponents(url: config.url.appendingPathComponent(path), resolvingAgainstBaseURL: false)!
        if !query.isEmpty { comps.queryItems = query }
        var req = URLRequest(url: comps.url!)
        req.httpMethod = "POST"
        req.setValue(config.key, forHTTPHeaderField: "apikey")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try JSONSerialization.data(withJSONObject: body)
        let obj = try await json(req) as? [String: Any] ?? [:]
        guard obj["access_token"] != nil else {
            throw SupabaseError(status: 400, message: "Check your email to confirm the account, then sign in.")
        }
        saveTokens(obj)
    }

    /// A valid access token for the Realtime socket (refreshed when it's about to expire).
    public func realtimeToken() async throws -> String { try await accessToken() }

    public nonisolated var realtimeURL: URL {
        var comps = URLComponents(url: config.url.appendingPathComponent("realtime/v1/websocket"), resolvingAgainstBaseURL: false)!
        comps.scheme = "wss"
        comps.queryItems = [URLQueryItem(name: "apikey", value: config.key), URLQueryItem(name: "vsn", value: "1.0.0")]
        return comps.url!
    }

    private func saveTokens(_ obj: [String: Any]) {
        defaults.set(obj["access_token"] as? String, forKey: "sb.access")
        defaults.set(obj["refresh_token"] as? String, forKey: "sb.refresh")
        let expiresIn = (obj["expires_in"] as? NSNumber)?.doubleValue ?? 3600
        defaults.set(Date().timeIntervalSince1970 + expiresIn, forKey: "sb.expires")
        if let user = obj["user"] as? [String: Any] {
            if let email = user["email"] as? String { defaults.set(email, forKey: "sb.email") }
            if let id = user["id"] as? String { defaults.set(id, forKey: "sb.user") }
        }
    }

    private func accessToken() async throws -> String {
        guard let token = defaults.string(forKey: "sb.access") else { throw SupabaseError(status: 401, message: "Not signed in") }
        if Date().timeIntervalSince1970 < defaults.double(forKey: "sb.expires") - 60 { return token }
        guard let refresh = defaults.string(forKey: "sb.refresh") else { throw SupabaseError(status: 401, message: "Not signed in") }
        do {
            try await auth(path: "auth/v1/token", query: [URLQueryItem(name: "grant_type", value: "refresh_token")],
                           body: ["refresh_token": refresh])
        } catch let e as SupabaseError where (400..<500).contains(e.status) {
            signOut()
            throw SupabaseError(status: 401, message: "Signed out, please sign in again")
        }
        return defaults.string(forKey: "sb.access")!
    }

    /// Rows of `table` changed at or after `since`, oldest first.
    public func changed(_ table: String, since: String?) async throws -> [[String: Any]] {
        var comps = URLComponents(url: config.url.appendingPathComponent("rest/v1/\(table)"), resolvingAgainstBaseURL: false)!
        var items = [URLQueryItem(name: "select", value: "*"), URLQueryItem(name: "order", value: "updated_at.asc")]
        if let since { items.append(URLQueryItem(name: "updated_at", value: "gte.\(since)")) }
        comps.queryItems = items
        // '+' in timestamps must be escaped or PostgREST reads it as a space.
        comps.percentEncodedQuery = comps.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        var req = URLRequest(url: comps.url!)
        try await authorize(&req)
        return try await json(req) as? [[String: Any]] ?? []
    }

    /// Inserts rows, leaving any that are already there (same primary key) as they are.
    public func insertNew(_ table: String, _ rows: [[String: Any]]) async throws {
        guard !rows.isEmpty else { return }
        var req = URLRequest(url: config.url.appendingPathComponent("rest/v1/\(table)"))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("resolution=ignore-duplicates,return=minimal", forHTTPHeaderField: "Prefer")
        req.httpBody = try JSONSerialization.data(withJSONObject: rows)
        try await authorize(&req)
        _ = try await raw(req)
    }

    public func upsert(_ table: String, _ rows: [[String: Any]]) async throws {
        guard !rows.isEmpty else { return }
        var req = URLRequest(url: config.url.appendingPathComponent("rest/v1/\(table)"))
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("resolution=merge-duplicates,return=minimal", forHTTPHeaderField: "Prefer")
        req.httpBody = try JSONSerialization.data(withJSONObject: rows)
        try await authorize(&req)
        _ = try await raw(req)
    }

    private func authorize(_ req: inout URLRequest) async throws {
        req.setValue(config.key, forHTTPHeaderField: "apikey")
        req.setValue("Bearer \(try await accessToken())", forHTTPHeaderField: "Authorization")
    }

    private func json(_ req: URLRequest) async throws -> Any {
        let data = try await raw(req)
        return data.isEmpty ? [:] : try JSONSerialization.jsonObject(with: data)
    }

    private func raw(_ req: URLRequest) async throws -> Data {
        let (data, response) = try await session.data(for: req)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else {
            let obj = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
            let message = (obj?["msg"] ?? obj?["message"] ?? obj?["error_description"]) as? String ?? "HTTP \(status)"
            throw SupabaseError(status: status, message: message)
        }
        return data
    }
}

/// Push the outbox, then pull server changes. Same rules as the Android SyncManager.
@MainActor
public final class SyncEngine: ObservableObject {
    @Published public private(set) var running = false
    @Published public private(set) var lastError: String?
    @Published public private(set) var email: String?

    public let client: SupabaseClient
    private let store: Store
    private var again = false
    private var realtime: RealtimeListener?

    /// Live updates: changes on other devices arrive within a second or two. The poll stays as the backup.
    public func startRealtime() {
        guard realtime == nil else { return }
        let listener = RealtimeListener(client: client) { [weak self] in
            Task { @MainActor in await self?.syncNow() }
        }
        realtime = listener
        listener.start()
    }

    /// Reconnects the live connection at once, e.g. after the Mac wakes from sleep.
    public func reconnectRealtime() { realtime?.reconnect() }

    public init(store: Store, client: SupabaseClient = SupabaseClient()) {
        self.store = store
        self.client = client
        self.email = client.signedInEmail
    }

    public func signIn(email: String, password: String, create: Bool) async throws {
        if create { try await client.signUp(email: email, password: password) }
        else { try await client.signIn(email: email, password: password) }
        self.email = client.signedInEmail
        store.update { Self.forgetPulled(&$0) }
        realtime?.reconnect()
        await syncNow()
    }

    public func changePassword(_ password: String) async throws {
        try await client.changePassword(password)
    }

    public func signOut() async {
        await client.signOut()
        email = nil
        store.update { Self.forgetPulled(&$0) }
    }

    public func syncNow() async {
        guard email != nil else { return }
        // A sync asked for while one runs (e.g. a live update mid-pull) runs right after it.
        guard !running else { again = true; return }
        running = true
        defer {
            running = false
            if again { again = false; Task { await syncNow() } }
        }
        do {
            try await push()
            try await pull()
            await syncSharedHistory()
            store.moveSitesToBrowsing()
            store.update { $0.lastSyncedAt = .now() }
            lastError = nil
        } catch {
            lastError = error.localizedDescription
            email = client.signedInEmail
        }
    }

    private func push() async throws {
        let d = store.data
        let dirty = d.dirtyConfigIds
        try await client.upsert("activities", d.config.activities.filter { dirty.contains($0.id) }.map(Self.json))
        try await client.upsert("rewards", d.config.rewards.filter { dirty.contains($0.id) }.map(Self.json))
        let deletedGrants = d.deletedGrants ?? []
        let grants = d.config.grants.filter { dirty.contains($0.id) }.map { Self.json($0, deleted: false) }
            + deletedGrants.map { Self.json($0, deleted: true) }
        try await client.upsert("grants", grants)
        let deletedWindows = d.deletedWindows ?? []
        let windows = d.config.windows.filter { dirty.contains($0.id) }.map { Self.json($0, deleted: false) }
            + deletedWindows.map { Self.json($0, deleted: true) }
        try await client.upsert("windows", windows)
        let rules = d.config.rules
        let rulesDirty = d.rulesDirty == true
        if rulesDirty {
            try await client.upsert("rules", [Self.json(rules, userId: try await client.userId())])
        }
        let sessions = d.sessions.filter { d.unsyncedSessionIds.contains($0.id) }
        try await client.upsert("sessions", sessions.map(Self.json))
        // A failed event push (e.g. no events table yet) mustn't stop the rest of sync; retried next time.
        let events = Array((d.pendingEvents ?? []).prefix(1000))
        let pushedEvents: Set<String>
        do {
            try await client.upsert("events", events.map(Self.json))
            pushedEvents = Set(events.map(\.id))
        } catch {
            NSLog("TimeEconomy: couldn't push events: \(error)")
            pushedEvents = []
        }

        // A session stopped, paused or resumed while being pushed still needs pushing.
        let pushedSessions = Dictionary(uniqueKeysWithValues: sessions.map { ($0.id, $0) })
        store.update { s in
            s.dirtyConfigIds.subtract(dirty)
            let grantIds = Set(deletedGrants.map(\.id)), windowIds = Set(deletedWindows.map(\.id))
            s.deletedGrants?.removeAll { grantIds.contains($0.id) }
            s.deletedWindows?.removeAll { windowIds.contains($0.id) }
            if rulesDirty && s.config.rules == rules { s.rulesDirty = nil }
            s.pendingEvents?.removeAll { pushedEvents.contains($0.id) }
            for (id, pushed) in pushedSessions where s.sessions.first(where: { $0.id == id }).map({
                $0.end == pushed.end && $0.pausedMillis == pushed.pausedMillis && $0.pausedAt == pushed.pausedAt
            }) == true {
                s.unsyncedSessionIds.remove(id)
            }
        }
    }

    private func pull() async throws {
        try await pullTable("activities") { row in Self.activity(row).map { self.store.applyRemote(activity: $0) } }
        try await pullTable("rewards") { row in Self.reward(row).map { self.store.applyRemote(reward: $0) } }
        try await pullTable("grants") { row in
            Self.grant(row).map { self.store.applyRemote(grant: $0, deleted: row["deleted"] as? Bool ?? false) }
        }
        try await pullTable("windows") { row in
            Self.window(row).map { self.store.applyRemote(window: $0, deleted: row["deleted"] as? Bool ?? false) }
        }
        try await pullTable("rules") { row in self.store.applyRemote(rules: Self.rules(row)) }
        try await pullTable("sessions") { row in Self.session(row).map { self.store.applyRemote(session: $0) } }
        store.commitRemote()
        // The phone's password hash and work start times (rule 23). One row; a missing table
        // (migration not run yet) mustn't stop sync.
        do {
            if let row = try await client.changed("shared_settings", since: nil).last {
                let shared = SharedSettings(passwordHash: row["password_hash"] as? String,
                                            workStarts: SharedSettings.parseStarts(row["work_starts"] as? String ?? ""))
                if store.data.sharedSettings != shared { store.update { $0.sharedSettings = shared } }
            }
        } catch {
            NSLog("TimeEconomy: couldn't pull shared settings: \(error)")
        }
    }

    /// Pull cursors and the shared settings history, forgotten when the account changes.
    private static func forgetPulled(_ d: inout StoredData) {
        d.cursors = [:]
        d.sharedHistory = nil
        d.sharedHistoryUploadedFor = nil
    }

    // ---- shared settings history (supabase config_history) ------------------------------------

    /// Uploads this Mac's own history once, then pulls new rows. Never fails sync: until the table
    /// exists the Mac keeps using its own history.
    private func syncSharedHistory() async {
        do {
            let userId = try await client.userId()
            if store.data.sharedHistoryUploadedFor != userId {
                // The phone made most edits, so it supplies the first version (the past); the Mac
                // only adds changes it made later. The primary key makes a second upload harmless.
                let rows = ConfigTimeline.changes(of: store.data.configHistory ?? [], includeFirst: false)
                    .compactMap { Self.historyRow($0, userId: userId) }
                for start in stride(from: 0, to: rows.count, by: 500) {
                    try await client.insertNew("config_history", Array(rows[start..<min(start + 500, rows.count)]))
                }
                store.update { $0.sharedHistoryUploadedFor = userId }
            }
            // PostgREST returns at most 1000 rows at a time.
            for _ in 0..<50 {
                let rows = try await client.changed("config_history", since: store.data.cursors["config_history"])
                let changes = rows.compactMap(Self.change)
                let cursor = rows.last?["updated_at"] as? String
                store.update { d in
                    var byKey = Dictionary((d.sharedHistory ?? []).map { ($0.key, $0) }, uniquingKeysWith: { $1 })
                    for c in changes { byKey[c.key] = c }
                    d.sharedHistory = byKey.values.sorted { ($0.since, $0.key) < ($1.since, $1.key) }
                    if let cursor { d.cursors["config_history"] = cursor }
                }
                if rows.count < 1000 { break }
            }
        } catch {
            NSLog("TimeEconomy: couldn't sync the settings history; using this Mac's own: \(error)")
        }
    }

    /// A history row as an item change; nil when it can't be read.
    static func change(_ row: [String: Any]) -> ItemChange? {
        guard let kind = row["kind"] as? String, let itemId = row["item_id"] as? String,
              let since = (row["since_at"] as? String).flatMap(parse), let data = row["data"] as? [String: Any] else { return nil }
        if data["deleted"] as? Bool == true { return ItemChange(kind: kind, itemId: itemId, since: since, item: nil) }
        let item: ConfigItem?
        switch kind {
        case ConfigTimeline.activities: item = activity(data).map(ConfigItem.activity)
        case ConfigTimeline.rewards: item = reward(data).map(ConfigItem.reward)
        case ConfigTimeline.grants: item = grant(data).map(ConfigItem.grant)
        case ConfigTimeline.windows: item = window(data).map(ConfigItem.window)
        case ConfigTimeline.rules: item = .rules(rules(data))
        default: return nil
        }
        guard let item else { return nil }
        return ItemChange(kind: kind, itemId: itemId, since: since, item: item)
    }

    /// An item change as a history row, its data in the item table's own columns.
    static func historyRow(_ c: ItemChange, userId: String) -> [String: Any]? {
        var data: [String: Any]
        switch c.item {
        case nil: data = ["id": c.itemId, "deleted": true]
        case .activity(let a): data = json(a)
        case .reward(let r): data = json(r)
        case .grant(let g): data = json(g, deleted: false)
        case .window(let w): data = json(w, deleted: false)
        case .rules(let r): data = json(r, userId: userId); data["user_id"] = nil
        }
        return ["kind": c.kind, "item_id": c.kind == ConfigTimeline.rules ? userId : c.itemId,
                "since_at": iso(c.since), "data": data]
    }

    private func pullTable(_ table: String, apply: ([String: Any]) -> Void) async throws {
        let rows = try await client.changed(table, since: store.data.cursors[table])
        for row in rows { apply(row) }
        if let last = rows.last?["updated_at"] as? String {
            store.update { $0.cursors[table] = last }
        }
    }

    // ---- JSON mapping (column names match supabase/migrations) -------------------------------

    private static let isoFormatter: ISO8601DateFormatter = {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return f
    }()

    static func iso(_ m: Millis) -> String { isoFormatter.string(from: m.date) }

    /// Parses Postgres timestamps such as "2026-12-09T13:46:20.123456+00:00".
    /// Pure, so it is nonisolated: callable off the main actor (and from tests).
    nonisolated static func parse(_ s: String) -> Millis? {
        // ISO8601DateFormatter only reliably handles millisecond fractions, so trim microseconds.
        let trimmed = s.replacingOccurrences(of: #"\.(\d{3})\d+"#, with: ".$1", options: .regularExpression)
        let fractional = ISO8601DateFormatter()
        fractional.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        let plain = ISO8601DateFormatter()
        guard let date = fractional.date(from: trimmed) ?? plain.date(from: trimmed) else { return nil }
        return Millis((date.timeIntervalSince1970 * 1000).rounded())
    }

    static func json(_ a: Activity) -> [String: Any] {
        ["id": a.id, "name": a.name, "earn_milli": a.earn.milliPerMinute, "work": a.work, "archived": a.archived,
         "counts_productive": a.countsProductive, "position": a.style.position,
         "icon": a.style.icon.map { $0 as Any } ?? NSNull(), "color": a.style.color.map { $0 as Any } ?? NSNull()]
    }

    static func json(_ r: Reward) -> [String: Any] {
        ["id": r.id, "name": r.name, "packages": Array(r.packages), "domains": Array(r.domains),
         "hard_block": r.hardBlock, "archived": r.archived, "cost_milli": r.cost.milliPerMinute, "position": r.style.position,
         "icon": r.style.icon.map { $0 as Any } ?? NSNull(), "color": r.style.color.map { $0 as Any } ?? NSNull()]
    }

    static func json(_ r: Rules, userId: String) -> [String: Any] {
        ["user_id": userId, "work_minutes": (1...7).map { r.workMinutes[$0] ?? 0 },
         "work_minutes_b": (1...7).map { r.workMinutesB[$0] ?? 0 },
         "week_a_monday": r.weekAMonday.map { $0.description as Any } ?? NSNull(),
         "productive_minutes_per_day": r.productiveMinutesPerDay, "weekly_reset": r.weeklyReset,
         "break_minutes": r.breakMinutes]
    }

    static func json(_ g: DailyGrant, deleted: Bool) -> [String: Any] {
        ["id": g.id, "name": g.name, "minutes_per_day": g.minutesPerDay, "reward_ids": Array(g.rewardIds), "deleted": deleted]
    }

    static func json(_ w: ScheduleWindow, deleted: Bool) -> [String: Any] {
        ["id": w.id, "type": w.type.rawValue, "start_minute": w.window.startMinute, "end_minute": w.window.endMinute,
         "days": Array(w.window.days), "cap_minutes": w.capMinutes, "deleted": deleted]
    }

    /// target_id is a uuid column. A break's target is the id of the activity session it paused (so
    /// every device can resume it), or "break" locally when it paused nothing, which Postgres
    /// rejected, failing the whole sessions push: on the server that is the nil UUID.
    static let breakRemoteTargetId = "00000000-0000-0000-0000-000000000000"
    static let breakTargetId = "break"

    static func remoteTargetId(_ s: Session) -> String {
        guard s.kind == .BREAK else { return s.targetId }
        return UUID(uuidString: s.targetId) != nil ? s.targetId : breakRemoteTargetId
    }

    static func localBreakTargetId(_ remote: String) -> String {
        remote == breakRemoteTargetId ? breakTargetId : remote.lowercased()
    }

    static func json(_ s: Session) -> [String: Any] {
        ["id": s.id, "kind": s.kind.rawValue, "target_id": remoteTargetId(s), "start_at": iso(s.start),
         "end_at": s.end.map { iso($0) as Any } ?? NSNull(), "minutes": s.minutes, "deleted": s.deleted,
         "paused_ms": s.pausedMillis, "paused_at": s.pausedAt.map { iso($0) as Any } ?? NSNull(),
         "device": Host.current().localizedName ?? "Mac"]
    }

    static func json(_ e: AppEvent) -> [String: Any] {
        ["id": e.id, "at": iso(e.at), "type": e.type, "subject": e.subject.map { $0 as Any } ?? NSNull(),
         "detail": e.detail, "device": Host.current().localizedName ?? "Mac"]
    }

    static func activity(_ o: [String: Any]) -> Activity? {
        guard let id = o["id"] as? String, let name = o["name"] as? String else { return nil }
        return Activity(id: id, name: name, earn: PointRate(o["earn_milli"] as? Int ?? 1000),
                        work: o["work"] as? Bool ?? false, archived: o["archived"] as? Bool ?? false,
                        countsProductive: o["counts_productive"] as? Bool ?? true, style: style(o))
    }

    static func reward(_ o: [String: Any]) -> Reward? {
        guard let id = o["id"] as? String, let name = o["name"] as? String else { return nil }
        return Reward(id: id, name: name, packages: Set(o["packages"] as? [String] ?? []),
                      domains: Set(o["domains"] as? [String] ?? []), hardBlock: o["hard_block"] as? Bool ?? true,
                      archived: o["archived"] as? Bool ?? false, cost: PointRate(o["cost_milli"] as? Int ?? 1000), style: style(o))
    }

    static func style(_ o: [String: Any]) -> Style {
        Style(position: o["position"] as? Int ?? 0, icon: o["icon"] as? String,
              color: (o["color"] as? NSNumber).map { $0.int64Value })
    }

    static func rules(_ o: [String: Any]) -> Rules {
        func byDay(_ key: String) -> [Int: Int]? {
            guard let list = o[key] as? [Int], list.count == 7 else { return nil }
            return Dictionary(uniqueKeysWithValues: list.enumerated().filter { $0.element > 0 }.map { ($0.offset + 1, $0.element) })
        }
        // Rows written before per-day hours only have the old columns.
        let legacy: [Int: Int] = {
            let perDay = o["work_minutes_per_day"] as? Int ?? 0
            return perDay > 0 ? Rules.sameEveryDay(perDay, days: Set(o["work_days"] as? [Int] ?? Array(1...5))) : [:]
        }()
        let anchor = (o["week_a_monday"] as? String).flatMap { s -> Day? in
            let p = s.prefix(10).split(separator: "-").compactMap { Int($0) }
            return p.count == 3 ? Day(year: p[0], month: p[1], day: p[2]) : nil
        }
        return Rules(workMinutes: byDay("work_minutes") ?? legacy, weekAMonday: anchor, workMinutesB: byDay("work_minutes_b") ?? [:],
                     productiveMinutesPerDay: o["productive_minutes_per_day"] as? Int ?? 0,
                     weeklyReset: o["weekly_reset"] as? Bool ?? false,
                     breakMinutes: o["break_minutes"] as? Int ?? 30)
    }

    static func grant(_ o: [String: Any]) -> DailyGrant? {
        guard let id = o["id"] as? String, let name = o["name"] as? String, let m = o["minutes_per_day"] as? Int else { return nil }
        return DailyGrant(id: id, name: name, minutesPerDay: m, rewardIds: Set(o["reward_ids"] as? [String] ?? []))
    }

    static func window(_ o: [String: Any]) -> ScheduleWindow? {
        guard let id = o["id"] as? String, let type = (o["type"] as? String).flatMap(WindowType.init(rawValue:)),
              let start = o["start_minute"] as? Int, let end = o["end_minute"] as? Int else { return nil }
        return ScheduleWindow(id: id, type: type,
                              window: TimeWindow(startMinute: start, endMinute: end, days: Set(o["days"] as? [Int] ?? [])),
                              capMinutes: o["cap_minutes"] as? Int ?? 0)
    }

    static func session(_ o: [String: Any]) -> Session? {
        guard let id = o["id"] as? String, let kind = (o["kind"] as? String).flatMap(SessionKind.init(rawValue:)),
              let target = o["target_id"] as? String, let start = (o["start_at"] as? String).flatMap(parse) else { return nil }
        return Session(id: id.lowercased(), kind: kind, targetId: kind == .BREAK ? localBreakTargetId(target) : target.lowercased(), start: start,
                       end: (o["end_at"] as? String).flatMap(parse), minutes: o["minutes"] as? Int ?? 0,
                       deleted: o["deleted"] as? Bool ?? false,
                       pausedMillis: (o["paused_ms"] as? NSNumber)?.int64Value ?? 0,
                       pausedAt: (o["paused_at"] as? String).flatMap(parse))
    }
}
