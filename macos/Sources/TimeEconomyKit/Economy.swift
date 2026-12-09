import Foundation

// A port of android/core (Economy.kt, Windows.kt, Enforcer gates). Both must agree on every
// balance; see spec/economy-rules.md. Keep changes in step with the Kotlin version.

public enum StopReason: String, Codable, Sendable { case BALANCE_EXHAUSTED, FOCUS_CAP_REACHED, BLACKOUT }

public struct GrantKey: Hashable, Sendable { public var grantId: String; public var day: Day }
public struct FocusKey: Hashable, Sendable { public var focusId: String; public var occurrenceStart: Millis }

public struct LedgerState: Hashable, Sendable {
    public var poolMillis: Millis = 0
    public var grantUsed: [GrantKey: Millis] = [:]
    public var focusUsed: [FocusKey: Millis] = [:]
    public init() {}
}

public struct Settlement: Hashable, Sendable {
    public var session: Session
    public var day: Day
    public var effectiveEnd: Millis
    public var stopReason: StopReason?
    public var earnedMillis: Millis = 0
    public var grantSpend: [String: Millis] = [:]
    public var poolSpend: Millis = 0

    public var durationMillis: Millis { effectiveEnd - session.start }
    public var spentMillis: Millis { grantSpend.values.reduce(0, +) + poolSpend }
}

public struct ActiveStatus: Sendable {
    public var session: Session
    public var soFar: Settlement
    /// Rewards only: when the session must stop, and why.
    public var mustStopAt: Millis?
    public var mustStopReason: StopReason?

    public static let warningLead: Millis = 5 * minuteMillis
    public var warnAt: Millis? { mustStopAt.map { $0 - Self.warningLead } }
    public func expired(_ now: Millis) -> Bool { mustStopAt.map { now >= $0 } ?? false }
}

public struct FocusStatus: Sendable {
    public var focus: ScheduleWindow
    public var occurrence: Interval
    public var remainingMillis: Millis
}

public struct Snapshot: Sendable {
    public var now: Millis
    public var today: Day
    public var state: LedgerState
    public var settlements: [Settlement]
    public var active: ActiveStatus?
    public var blackout: Interval?
    public var focus: [FocusStatus]
    public var poolMillis: Millis { state.poolMillis }
}

public enum Gate: Hashable, Sendable {
    case open
    case blackout(endsAt: Millis)
    case focusCapReached(windowEndsAt: Millis)
    case zeroBalance
    case noSession(spendableMillis: Millis)
}

public struct Economy: Sendable {
    public let config: Config
    public let timeZone: TimeZone
    private let calendar: Calendar

    public static let horizon: Millis = 48 * 60 * minuteMillis

    public init(config: Config, timeZone: TimeZone = .current) {
        self.config = config
        self.timeZone = timeZone
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        self.calendar = cal
    }

    // ---- time helpers ----------------------------------------------------------------------

    public func dayOf(_ t: Millis) -> Day {
        let c = calendar.dateComponents([.year, .month, .day], from: t.date)
        return Day(year: c.year!, month: c.month!, day: c.day!)
    }

    private func startOfDay(_ d: Day) -> Date {
        calendar.date(from: DateComponents(year: d.year, month: d.month, day: d.day))!
    }

    private func addDays(_ d: Day, _ n: Int) -> Day {
        let date = calendar.date(byAdding: .day, value: n, to: startOfDay(d))!
        let c = calendar.dateComponents([.year, .month, .day], from: date)
        return Day(year: c.year!, month: c.month!, day: c.day!)
    }

    /// ISO weekday 1 (Mon) ... 7 (Sun).
    private func isoWeekday(_ d: Day) -> Int {
        let weekday = calendar.component(.weekday, from: startOfDay(d)) // 1 = Sunday
        return (weekday + 5) % 7 + 1
    }

    private func at(_ d: Day, minute: Int) -> Millis {
        let date = calendar.date(from: DateComponents(year: d.year, month: d.month, day: d.day,
                                                      hour: minute / 60, minute: minute % 60))!
        return Millis((date.timeIntervalSince1970 * 1000).rounded())
    }

    func occurrence(_ w: TimeWindow, on d: Day) -> Interval? {
        guard w.days.contains(isoWeekday(d)) else { return nil }
        let start = at(d, minute: w.startMinute)
        let end = at(w.overnight ? addDays(d, 1) : d, minute: w.endMinute)
        return Interval(start: start, end: end)
    }

    func occurrences(_ w: TimeWindow, from: Millis, to: Millis) -> [Interval] {
        var out: [Interval] = []
        var d = addDays(dayOf(from), -1)
        let last = dayOf(to)
        while d <= last {
            if let occ = occurrence(w, on: d), occ.start < to, occ.end > from { out.append(occ) }
            d = addDays(d, 1)
        }
        return out
    }

    func containing(_ w: TimeWindow, _ t: Millis) -> Interval? {
        occurrences(w, from: t, to: t + 1).first { $0.contains(t) }
    }

    public func blackoutAt(_ t: Millis) -> Interval? {
        config.blackouts.compactMap { containing($0.window, t) }.max { $0.end < $1.end }
    }

    private func nextBoundary(after t: Millis, limit: Millis) -> Millis {
        var next = limit
        for w in config.windows {
            for occ in occurrences(w.window, from: t, to: limit) {
                if occ.start > t && occ.start < next { next = occ.start }
                if occ.end > t && occ.end < next { next = occ.end }
            }
        }
        return next
    }

    // ---- merge -------------------------------------------------------------------------------

    /// One entry per id (a stopped copy wins, earliest stop wins), sorted, single-active applied.
    public func normalize(_ sessions: [Session]) -> [Session] {
        let unique: [Session] = Dictionary(grouping: sessions, by: { $0.id }).values.map { copies in
            copies.filter { $0.end != nil }.min { $0.end! < $1.end! } ?? copies[0]
        }
        let sorted = unique.sorted { ($0.start, $0.id) < ($1.start, $1.id) }
        return sorted.enumerated().map { i, s in
            guard i + 1 < sorted.count else { return s }
            let next = sorted[i + 1]
            var s = s
            if s.end == nil || s.end! > next.start { s.end = next.start }
            return s
        }
    }

    // ---- snapshot ----------------------------------------------------------------------------

    public func snapshot(_ sessions: [Session], now: Millis) -> Snapshot {
        let normalized = normalize(sessions).filter { $0.start <= now }
        var state = LedgerState()
        var settlements: [Settlement] = []
        var active: ActiveStatus?

        for s in normalized {
            if let end = s.end {
                let (settlement, after) = settle(s, requestedEnd: end, state: state)
                settlements.append(settlement)
                state = after
            } else {
                let (projected, _) = settle(s, requestedEnd: now + Self.horizon, state: state)
                let (soFar, after) = settle(s, requestedEnd: now, state: state)
                let isReward = s.kind == .REWARD
                active = ActiveStatus(session: s, soFar: soFar,
                                      mustStopAt: isReward ? projected.effectiveEnd : nil,
                                      mustStopReason: isReward ? projected.stopReason : nil)
                state = after
            }
        }

        let focus: [FocusStatus] = config.focusWindows.compactMap { f in
            containing(f.window, now).map { FocusStatus(focus: f, occurrence: $0, remainingMillis: focusRemaining(f, $0, state)) }
        }
        return Snapshot(now: now, today: dayOf(now), state: state, settlements: settlements,
                        active: active, blackout: blackoutAt(now), focus: focus)
    }

    public func eligibleGrants(_ rewardId: String) -> [DailyGrant] {
        config.grants.filter { $0.rewardIds.contains(rewardId) }
            .sorted { ($0.rewardIds.count, $0.id) < ($1.rewardIds.count, $1.id) }
    }

    public func grantRemaining(_ grantId: String, _ snap: Snapshot) -> Millis {
        guard let g = config.grants.first(where: { $0.id == grantId }) else { return 0 }
        return grantRemaining(g, snap.today, snap.state)
    }

    public func spendable(_ rewardId: String, _ snap: Snapshot) -> Millis {
        if snap.blackout != nil { return 0 }
        let grants = eligibleGrants(rewardId).reduce(Millis(0)) { $0 + grantRemaining($1, snap.today, snap.state) }
        let balance = grants + snap.state.poolMillis
        let cap = snap.focus.map(\.remainingMillis).min() ?? .max
        return max(0, min(balance, cap))
    }

    public func canStartReward(_ rewardId: String, _ snap: Snapshot) -> Bool { spendable(rewardId, snap) > 0 }

    public func gate(_ rewardId: String, _ snap: Snapshot) -> Gate {
        if let r = config.reward(rewardId), !r.hardBlock { return .open }
        if let a = snap.active, a.session.kind == .REWARD, a.session.targetId == rewardId, !a.expired(snap.now) { return .open }
        if let b = snap.blackout { return .blackout(endsAt: b.end) }
        let s = spendable(rewardId, snap)
        if s > 0 { return .noSession(spendableMillis: s) }
        if let f = snap.focus.filter({ $0.remainingMillis <= 0 }).max(by: { $0.occurrence.end < $1.occurrence.end }) {
            return .focusCapReached(windowEndsAt: f.occurrence.end)
        }
        return .zeroBalance
    }

    // ---- settlement --------------------------------------------------------------------------

    public func settle(_ session: Session, requestedEnd: Millis, state: LedgerState) -> (Settlement, LedgerState) {
        let end = max(requestedEnd, session.start)
        let day = dayOf(session.start)
        switch session.kind {
        case .ACTIVITY:
            let earned = config.activity(session.targetId)?.rate.earned(end - session.start) ?? 0
            var next = state
            next.poolMillis += earned
            return (Settlement(session: session, day: day, effectiveEnd: end, stopReason: nil, earnedMillis: earned), next)
        case .REWARD:
            return settleReward(session, requestedEnd: end, day: day, state: state)
        }
    }

    private func settleReward(_ session: Session, requestedEnd: Millis, day: Day, state: LedgerState) -> (Settlement, LedgerState) {
        let grants = eligibleGrants(session.targetId)
        var balance = grants.reduce(Millis(0)) { $0 + grantRemaining($1, day, state) } + state.poolMillis
        var focusUsed = state.focusUsed
        var t = session.start
        var reason: StopReason?

        while t < requestedEnd {
            if blackoutAt(t) != nil { reason = .BLACKOUT; break }
            if balance <= 0 { reason = .BALANCE_EXHAUSTED; break }

            let inFocus: [(ScheduleWindow, Interval)] = config.focusWindows.compactMap { f in containing(f.window, t).map { (f, $0) } }
            let capLeft = inFocus.map { f, occ in
                Millis(f.capMinutes) * minuteMillis - (focusUsed[FocusKey(focusId: f.id, occurrenceStart: occ.start)] ?? 0)
            }.min() ?? .max
            if capLeft <= 0 { reason = .FOCUS_CAP_REACHED; break }

            let boundary = nextBoundary(after: t, limit: requestedEnd)
            let segment = boundary - t
            let step = min(segment, balance, capLeft)

            balance -= step
            for (f, occ) in inFocus {
                let key = FocusKey(focusId: f.id, occurrenceStart: occ.start)
                focusUsed[key, default: 0] += step
            }
            t += step
            if step < segment {
                reason = balance <= 0 ? .BALANCE_EXHAUSTED : .FOCUS_CAP_REACHED
                break
            }
        }

        var toCharge = t - session.start
        var grantUsed = state.grantUsed
        var grantSpend: [String: Millis] = [:]
        for g in grants where toCharge > 0 {
            let take = min(toCharge, grantRemaining(g, day, state))
            if take > 0 {
                grantSpend[g.id] = take
                grantUsed[GrantKey(grantId: g.id, day: day), default: 0] += take
                toCharge -= take
            }
        }
        var next = LedgerState()
        next.poolMillis = state.poolMillis - toCharge
        next.grantUsed = grantUsed
        next.focusUsed = focusUsed
        let settlement = Settlement(session: session, day: day, effectiveEnd: t, stopReason: reason,
                                    grantSpend: grantSpend, poolSpend: toCharge)
        return (settlement, next)
    }

    private func grantRemaining(_ g: DailyGrant, _ day: Day, _ state: LedgerState) -> Millis {
        max(0, Millis(g.minutesPerDay) * minuteMillis - (state.grantUsed[GrantKey(grantId: g.id, day: day)] ?? 0))
    }

    private func focusRemaining(_ f: ScheduleWindow, _ occ: Interval, _ state: LedgerState) -> Millis {
        max(0, Millis(f.capMinutes) * minuteMillis - (state.focusUsed[FocusKey(focusId: f.id, occurrenceStart: occ.start)] ?? 0))
    }
}

/// Maps a browser host to the reward that owns it.
public enum DomainMatcher {
    public static func host(of url: String) -> String? {
        var s = url.trimmingCharacters(in: .whitespaces).lowercased()
        if s.isEmpty || s.contains(" ") { return nil }
        if let r = s.range(of: "://") { s = String(s[r.upperBound...]) }
        for sep in ["/", "?", "#"] { if let r = s.range(of: sep) { s = String(s[..<r.lowerBound]) } }
        if let r = s.range(of: "@", options: .backwards) { s = String(s[r.upperBound...]) }
        if let r = s.range(of: ":") { s = String(s[..<r.lowerBound]) }
        if s.hasPrefix("www.") { s.removeFirst(4) }
        return s.isEmpty ? nil : s
    }

    public static func matches(host: String, domain: String) -> Bool {
        var d = domain.trimmingCharacters(in: .whitespaces).lowercased()
        if d.hasPrefix("www.") { d.removeFirst(4) }
        return host == d || host.hasSuffix("." + d)
    }
}
