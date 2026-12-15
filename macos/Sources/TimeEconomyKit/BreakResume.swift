import CryptoKit
import Foundation

/// A work break pauses the running activity, and the activity carries on when the break ends
/// (port of android/core BreakResume).
///
/// The break remembers the paused session: its target is that session's id (`noTarget` when
/// nothing was running). When the break is over:
/// - the session is still paused: it resumes from the break's end, so the break isn't counted;
/// - a reward stopped it during the break: the same activity starts again at the break's end, as a
///   new session with an id made from the break's id, so two devices never both add one.
public enum BreakResume {
    /// Target of a break that paused nothing.
    public static let noTarget = "break"
    /// How long after a break's end a stopped activity is still started again.
    public static let restartWithin: Millis = 30 * 60_000
    /// How far back finished breaks are looked at.
    static let lookBack: Millis = 16 * 3_600_000

    public enum Action: Equatable {
        /// Resume the paused session at `at` (the break's end).
        case resume(breakId: String, sessionId: String, activityId: String, at: Millis)
        /// Start `activityId` again as session `sessionId` from `at` (the break's end).
        case restart(breakId: String, sessionId: String, activityId: String, at: Millis)

        public var activityId: String {
            switch self { case .resume(_, _, let a, _), .restart(_, _, let a, _): return a }
        }
        public var at: Millis {
            switch self { case .resume(_, _, _, let t), .restart(_, _, _, let t): return t }
        }
    }

    /// Id of the session that carries on after break `breakId`; the same as on the phone
    /// (Java's UUID.nameUUIDFromBytes: an MD5 name-based, version 3 UUID).
    public static func restartId(_ breakId: String) -> String {
        var bytes = Array(Insecure.MD5.hash(data: Data("time-economy-break-resume:\(breakId)".utf8)))
        bytes[6] = (bytes[6] & 0x0f) | 0x30
        bytes[8] = (bytes[8] & 0x3f) | 0x80
        let hex = bytes.map { String(format: "%02x", $0) }.joined()
        let parts = [hex.prefix(8), hex.dropFirst(8).prefix(4), hex.dropFirst(12).prefix(4), hex.dropFirst(16).prefix(4), hex.dropFirst(20)]
        return parts.map(String.init).joined(separator: "-")
    }

    /// What to do now for breaks that are over. `mayRestart` tells whether this device may start a
    /// stopped activity again for a break (false when the user stopped it on purpose).
    public static func due(_ sessions: [Session], now: Millis, mayRestart: (String) -> Bool = { _ in true }) -> Action? {
        let single: Set<SessionKind> = [.ACTIVITY, .REWARD]
        var byId: [String: Session] = [:]
        for s in sessions { byId[s.id] = s }
        let running = sessions.filter { $0.end == nil && !$0.deleted && single.contains($0.kind) }
        let ended = sessions
            .filter { $0.kind == .BREAK && !$0.deleted && $0.targetId != noTarget }
            .filter { b in b.end.map { $0 <= now && now - $0 < lookBack } ?? false }
            .sorted { ($0.end ?? 0) > ($1.end ?? 0) }
        for b in ended {
            guard let end = b.end, let paused = byId[b.targetId], !paused.deleted, paused.kind == .ACTIVITY else { continue }
            guard let pausedEnd = paused.end else {
                // Still paused by this break (not paused again by hand after it).
                guard let at = paused.pausedAt, at <= end, at >= b.start - 5_000 else { continue }
                return .resume(breakId: b.id, sessionId: paused.id, activityId: paused.targetId, at: end)
            }
            // Stopped during the break (a reward started): start it again, once.
            guard now - end < restartWithin, mayRestart(b.id) else { continue }
            let id = restartId(b.id)
            guard byId[id] == nil, running.isEmpty, pausedEnd <= end else { continue }
            // Something else ran on after the break: the user moved on.
            let slack = end + 5_000
            if sessions.contains(where: { !$0.deleted && single.contains($0.kind) && $0.id != paused.id && ($0.end ?? 0) > slack }) { continue }
            return .restart(breakId: b.id, sessionId: id, activityId: paused.targetId, at: end)
        }
        return nil
    }
}
