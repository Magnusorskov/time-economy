import Foundation

/// Live updates from Supabase Realtime: a websocket that hears about every change to the synced
/// tables (row-level security limits it to the signed-in user) and calls `onChange`, which runs
/// the normal incremental pull. Reconnects with backoff; the 30-second poll stays as the backup.
public final class RealtimeListener: @unchecked Sendable {
    private let client: SupabaseClient
    private let onChange: @Sendable () -> Void
    private var loop: Task<Void, Never>?
    private var current: URLSessionWebSocketTask?
    private let lock = NSLock()
    private static let tables = ["activities", "rewards", "grants", "windows", "rules", "sessions"]
    private static let topic = "realtime:sync"

    public init(client: SupabaseClient, onChange: @escaping @Sendable () -> Void) {
        self.client = client
        self.onChange = onChange
    }

    public func start() {
        guard loop == nil else { return }
        loop = Task.detached { [weak self] in
            var backoff: UInt64 = 1
            while !Task.isCancelled {
                guard let self else { return }
                let joined = client.signedInEmail != nil ? await self.session() : false
                backoff = joined ? 1 : min(backoff * 2, 60)
                try? await Task.sleep(nanoseconds: backoff * 1_000_000_000)
            }
        }
    }

    /// Drops the connection so it reconnects at once, e.g. after the Mac wakes or signs in.
    public func reconnect() {
        let task = lock.withLock { current }
        task?.cancel(with: .goingAway, reason: nil)
    }

    /// One connection, until it closes or fails. Returns whether it joined.
    private func session() async -> Bool {
        guard var token = try? await client.realtimeToken() else { return false }
        let url = client.realtimeURL
        let task = URLSession.shared.webSocketTask(with: url)
        lock.withLock { current = task }
        task.resume()
        let refs = Counter()
        func next() -> String { refs.next() }
        func send(_ obj: [String: Any]) async throws {
            let data = try JSONSerialization.data(withJSONObject: obj)
            try await task.send(.string(String(decoding: data, as: UTF8.self)))
        }
        let joinedBox = Flag()
        defer { task.cancel(with: .normalClosure, reason: nil) }
        do {
            try await send([
                "topic": Self.topic, "event": "phx_join", "ref": next(), "join_ref": "1",
                "payload": [
                    "config": ["postgres_changes": Self.tables.map { ["event": "*", "schema": "public", "table": $0] }],
                    "access_token": token,
                ] as [String: Any],
            ])
            // Heartbeats (and a fresh token when it's refreshed) alongside reading.
            let heartbeat = Task {
                while !Task.isCancelled {
                    try await Task.sleep(nanoseconds: 25_000_000_000)
                    if client.signedInEmail == nil { task.cancel(with: .normalClosure, reason: nil); return }
                    try await send(["topic": "phoenix", "event": "heartbeat", "payload": [:] as [String: Any], "ref": next()])
                    let fresh = try await client.realtimeToken()
                    if fresh != token {
                        token = fresh
                        try await send(["topic": Self.topic, "event": "access_token", "ref": next(), "payload": ["access_token": fresh]])
                    }
                }
            }
            defer { heartbeat.cancel() }
            while true {
                let message = try await task.receive()
                guard case .string(let text) = message,
                      let obj = (try? JSONSerialization.jsonObject(with: Data(text.utf8))) as? [String: Any] else { continue }
                switch obj["event"] as? String {
                case "postgres_changes":
                    onChange()
                case "phx_reply" where obj["topic"] as? String == Self.topic:
                    let status = (obj["payload"] as? [String: Any])?["status"] as? String
                    if status == "ok", !joinedBox.value {
                        joinedBox.value = true
                        NSLog("TimeEconomy: realtime joined")
                        onChange() // catch up on anything missed while disconnected
                    } else if status != "ok" {
                        NSLog("TimeEconomy: realtime refused: \(text)")
                        return joinedBox.value
                    }
                case "phx_error", "phx_close":
                    return joinedBox.value
                default:
                    break
                }
            }
        } catch {
            NSLog("TimeEconomy: realtime dropped: \(error.localizedDescription)")
            return joinedBox.value
        }
    }

    private final class Flag: @unchecked Sendable { var value = false }

    /// Message refs, shared by the reader and the heartbeat.
    private final class Counter: @unchecked Sendable {
        private let lock = NSLock()
        private var n = 0
        func next() -> String { lock.withLock { n += 1; return String(n) } }
    }
}
