import Foundation

/// What metering should do right now (rule 15). Mirrors android/core Meter.kt.
public enum MeterAction: Equatable, Sendable {
    case none
    /// Stop this reward session: its app or site left the front.
    case stop(sessionId: String)
    /// Start a reward session (ending whatever runs).
    case start(rewardId: String)
}

public enum Meter {
    /// - Parameters:
    ///   - inFront: the reward whose time is used by what's in front, or nil.
    ///   - unknown: a browser is in front but its address can't be read: keep things as they are.
    ///   - startedHere: the last reward session this device started; only that one is stopped here.
    public static func decide(_ economy: Economy, _ snap: Snapshot, inFront: String?, unknown: Bool, startedHere: String?) -> MeterAction {
        guard economy.config.rules.prepaid, !unknown else { return .none }
        let active = snap.active.flatMap { $0.session.kind == .REWARD && !$0.expired(snap.now) ? $0 : nil }
        if let a = active, a.session.targetId == inFront { return .none }
        // A manual reward (no app or site, e.g. Reading) runs until stopped by hand.
        let manual = active.flatMap { economy.config.reward($0.session.targetId) }?.isManual == true
        let stopOwn: MeterAction = active.map { !manual && $0.session.id == startedHere ? .stop(sessionId: $0.session.id) : .none } ?? .none
        guard let target = inFront, economy.spendable(target, snap) > 0 else { return stopOwn }
        return .start(rewardId: target)
    }
}

/// Hours typed as "6:18" or "6.3". Mirrors android/core Hours.
public enum Hours {
    /// Minutes, 0 for blank, nil when it can't be read or is over 24 h.
    public static func parse(_ text: String) -> Int? {
        let t = text.trimmingCharacters(in: .whitespaces)
        if t.isEmpty { return 0 }
        let parts = t.split(separator: ":", omittingEmptySubsequences: false)
        if parts.count == 2 {
            guard let h = Int(parts[0]), let m = Int(parts[1]), (0...24).contains(h), (0..<60).contains(m), h * 60 + m <= 24 * 60 else { return nil }
            return h * 60 + m
        }
        guard parts.count == 1, let h = Double(t.replacingOccurrences(of: ",", with: ".")), h >= 0, h <= 24 else { return nil }
        return Int((h * 60).rounded())
    }

    /// 378 -> "6:18"; 0 -> "".
    public static func format(_ minutes: Int) -> String {
        minutes <= 0 ? "" : String(format: "%d:%02d", minutes / 60, minutes % 60)
    }
}
