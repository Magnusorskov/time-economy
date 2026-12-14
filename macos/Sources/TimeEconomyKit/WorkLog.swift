import CommonCrypto
import Foundation

/// What the Mac gets from the phone to add forgotten work with the same limits (supabase
/// shared_settings): the emergency password's hash and each weekday's work start time.
public struct SharedSettings: Codable, Hashable, Sendable {
    /// PBKDF2-SHA256 hash, "iterations:salt:hash" in base64 (as the phone's PasswordHasher writes it).
    public var passwordHash: String?
    /// Workday start per ISO weekday (1 = Monday), in minutes since midnight.
    public var workStarts: [Int: Int] = [:]

    public init(passwordHash: String? = nil, workStarts: [Int: Int] = [:]) {
        self.passwordHash = passwordHash
        self.workStarts = workStarts
    }

    /// Parses "1=480,2=450" (ISO weekday = minutes since midnight).
    public static func parseStarts(_ text: String) -> [Int: Int] {
        var out: [Int: Int] = [:]
        for entry in text.split(separator: ",") {
            let parts = entry.split(separator: "=")
            guard parts.count == 2, let d = Int(parts[0]), (1...7).contains(d), let m = Int(parts[1]) else { continue }
            out[d] = m
        }
        return out
    }
}

/// Checks the phone's emergency password (same format as android/core PasswordHasher).
public enum PasswordHasher {
    public static func verify(_ password: String, _ stored: String) -> Bool {
        let parts = stored.split(separator: ":").map(String.init)
        guard parts.count == 3, let iterations = UInt32(parts[0]),
              let salt = Data(base64Encoded: parts[1]), let expected = Data(base64Encoded: parts[2]) else { return false }
        var derived = [UInt8](repeating: 0, count: expected.count)
        let pw = Array(password.utf8)
        let status = salt.withUnsafeBytes { saltBytes in
            pw.withUnsafeBufferPointer { pwBytes in
                pwBytes.baseAddress!.withMemoryRebound(to: Int8.self, capacity: pw.count) { pwPtr in
                    CCKeyDerivationPBKDF(CCPBKDFAlgorithm(kCCPBKDF2), pwPtr, pw.count,
                                         saltBytes.bindMemory(to: UInt8.self).baseAddress, salt.count,
                                         CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256), iterations,
                                         &derived, derived.count)
                }
            }
        }
        guard status == kCCSuccess else { return false }
        // Constant-time compare.
        return zip(derived, expected).reduce(UInt8(0)) { $0 | ($1.0 ^ $1.1) } == 0 && derived.count == expected.count
    }
}

/// Adding work done while the timer wasn't running (rule 23). Mirrors android/core WorkLog.
public enum WorkLog {
    public enum Problem: Equatable, Sendable {
        case tooShort, tooEarly, inFuture, overlaps, noWork
    }

    /// Earliest allowed start today: the workday start (minutes since midnight) or local midnight.
    public static func earliest(now: Millis, timeZone: TimeZone = .current, startMinuteOfDay: Int?) -> Millis {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        let midnight = cal.startOfDay(for: now.date)
        let start = startMinuteOfDay.flatMap { cal.date(byAdding: .minute, value: $0, to: midnight) } ?? midnight
        return Millis((start.timeIntervalSince1970 * 1000).rounded())
    }

    /// ISO weekday (1 = Monday) of `now`.
    public static func isoWeekday(_ now: Millis, timeZone: TimeZone = .current) -> Int {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        let w = cal.component(.weekday, from: now.date) // 1 = Sunday
        return w == 1 ? 7 : w - 1
    }

    public static func check(start: Millis, end: Millis, now: Millis, timeZone: TimeZone = .current,
                             startMinuteOfDay: Int?, config: Config, sessions: [Session]) -> Problem? {
        if !config.activities.contains(where: { $0.work }) { return .noWork }
        if end > now { return .inFuture }
        if start < earliest(now: now, timeZone: timeZone, startMinuteOfDay: startMinuteOfDay) { return .tooEarly }
        if end - start < 60_000 { return .tooShort }
        let kinds: Set<SessionKind> = [.ACTIVITY, .REWARD, .BREAK, .LOGGED_WORK]
        let taken = Economy(config: config, timeZone: timeZone).normalize(sessions).filter { kinds.contains($0.kind) }
        // A running session covers everything up to now.
        if taken.contains(where: { $0.start < end && ($0.end ?? now) > start }) { return .overlaps }
        return nil
    }

    public static func session(id: String, config: Config, start: Millis, end: Millis) -> Session? {
        guard let work = config.activities.first(where: { $0.work && !$0.archived }) ?? config.activities.first(where: { $0.work })
        else { return nil }
        return Session(id: id, kind: .LOGGED_WORK, targetId: work.id, start: start, end: end)
    }
}
