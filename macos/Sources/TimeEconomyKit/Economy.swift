import Foundation

// A port of android/core (Economy.kt, Windows.kt, Enforcer gates). Both must agree on every
// balance; see spec/economy-rules.md. Keep changes in step with the Kotlin version.

public enum StopReason: String, Codable, Sendable { case BALANCE_EXHAUSTED, FOCUS_CAP_REACHED, BLACKOUT, LOCKED }

public struct GrantKey: Hashable, Sendable { public var grantId: String; public var day: Day }
public struct FocusKey: Hashable, Sendable { public var focusId: String; public var occurrenceStart: Millis }

public struct LedgerState: Hashable, Sendable {
    /// Balance in milli-points.
    public var points: Millis = 0
    /// Monday of the week `points` belong to (weekly reset).
    public var pointsWeek: Day?
    public var grantUsed: [GrantKey: Millis] = [:]
    public var focusUsed: [FocusKey: Millis] = [:]
    public var workByDay: [Day: Millis] = [:]
    public var productiveByDay: [Day: Millis] = [:]
    /// Prepaid time bought and not used yet, per reward id.
    public var credit: [String: Millis] = [:]
    public init() {}
}

public struct Settlement: Hashable, Sendable {
    public var session: Session
    public var day: Day
    public var effectiveEnd: Millis
    public var stopReason: StopReason?
    /// Milli-points earned.
    public var earnedPoints: Millis = 0
    /// Time paid by each grant.
    public var grantSpend: [String: Millis] = [:]
    /// Time paid with points.
    public var pointsTimeMillis: Millis = 0
    /// Milli-points spent.
    public var spentPoints: Millis = 0
    /// Prepaid time added by a purchase.
    public var purchasedMillis: Millis = 0

    /// Time the session ran, pauses left out.
    public var durationMillis: Millis { session.activeMillis(effectiveEnd) }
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

public struct UnlockStatus: Hashable, Sendable {
    /// Work logged today.
    public var workMillis: Millis
    /// Work still needed today: today's hours minus extra work from earlier days this week.
    public var workNeededMillis: Millis
    /// Today's hours as set in the rules.
    public var dayTargetMillis: Millis
    public var productiveMillis: Millis
    public var productiveNeededMillis: Millis
    /// Why today is a day off (`DayOff`), or nil on a normal day (rule 22).
    public var dayOff: String? = nil

    public var workDay: Bool { dayTargetMillis > 0 }
    /// Today's work is already covered by extra work earlier in the week.
    public var coveredByEarlierWork: Bool { workDay && workNeededMillis <= 0 }
    public var workMet: Bool { workMillis >= workNeededMillis }
    public var productiveMet: Bool { productiveMillis >= productiveNeededMillis }
    public var unlocked: Bool { workMet && productiveMet }
    public var workLeftMillis: Millis { workMet ? 0 : workNeededMillis - workMillis }
    public var productiveLeftMillis: Millis { max(0, productiveNeededMillis - productiveMillis) }
}

public struct Snapshot: Sendable {
    public var now: Millis
    public var today: Day
    public var state: LedgerState
    public var settlements: [Settlement]
    public var active: ActiveStatus?
    public var blackout: Interval?
    public var focus: [FocusStatus]
    public var unlock: UnlockStatus
    /// The work break running now, if any (rule 20).
    public var onBreak: Interval? = nil
    /// Whether a work break was already taken today.
    public var breakTakenToday = false
    /// Every work break in the log, so questions about this snapshot see them.
    public var breaks: [Interval] = []
    /// Every day off in the log and why (`DayOff`), past and planned (rule 22).
    public var daysOff: [Day: String] = [:]
    /// Balance in milli-points.
    public var points: Millis { state.points }
    /// Bought time left for a reward (prepaid).
    public func credit(_ rewardId: String) -> Millis { state.credit[rewardId] ?? 0 }
}

public enum Gate: Hashable, Sendable {
    case open
    case blackout(endsAt: Millis)
    case focusCapReached(windowEndsAt: Millis)
    case locked(UnlockStatus)
    case zeroBalance
    case noSession(spendableMillis: Millis)
    /// Prepaid: no bought time left, but this much can be bought now.
    case needsPurchase(buyableMillis: Millis)
}

/// The settings as they were from `since` until the next version (rule 16).
public struct ConfigVersion: Codable, Hashable, Sendable {
    public var since: Millis
    public var config: Config
    public init(since: Millis, config: Config) { self.since = since; self.config = config }
}

public struct Economy: Sendable {
    public let config: Config
    public let timeZone: TimeZone
    /// Earlier settings, oldest first. Finished sessions and purchases are settled with the
    /// settings in force when they started, so a later edit never rewrites the past (rule 16).
    /// Empty = `config` has always applied.
    public let history: [ConfigVersion]
    /// Work breaks taken (rule 20), from the session log; filled in by `snapshot`.
    public let breaks: [Interval]
    /// Days off (rule 22) and why (`DayOff`), from the session log; filled in by `snapshot`.
    public let daysOff: [Day: String]
    private let calendar: Calendar

    public static let horizon: Millis = 48 * 60 * minuteMillis

    public init(config: Config, timeZone: TimeZone = .current, history: [ConfigVersion] = [], breaks: [Interval] = [],
                daysOff: [Day: String] = [:]) {
        self.config = config
        self.daysOff = daysOff
        self.timeZone = timeZone
        self.history = history
        self.breaks = breaks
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

    public func addingDays(_ d: Day, _ n: Int) -> Day { addDays(d, n) }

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

    /// The work break running at `t`, if any.
    public func breakAt(_ t: Millis) -> Interval? {
        breaks.filter { t >= $0.start && t < $0.end }.max { $0.end < $1.end }
    }

    public func blackoutAt(_ t: Millis) -> Interval? {
        config.blackouts.compactMap { containing($0.window, t) }.max { $0.end < $1.end }
    }

    public func mondayOf(_ d: Day) -> Day { addDays(d, -(isoWeekday(d) - 1)) }

    private func nextBoundary(after t: Millis, limit: Millis) -> Millis {
        var next = limit
        let midnight = at(addDays(dayOf(t), 1), minute: 0)
        if midnight < next { next = midnight }
        for b in breaks {
            if b.start > t && b.start < next { next = b.start }
            if b.end > t && b.end < next { next = b.end }
        }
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
        // A deleted copy wins, so a deletion synced from any device removes the session (rule 18).
        // Only earning can be deleted: spending stays, so a deletion never refunds points.
        let unique: [Session] = Dictionary(grouping: sessions, by: { $0.id }).values.filter { !$0.contains { $0.deleted && ($0.kind == .ACTIVITY || $0.kind == .DAY_OFF || $0.kind == .LOGGED_WORK) } }.map { copies in
            let chosen = copies.filter { $0.end != nil }.min { $0.end! < $1.end! } ?? copies[0]
            return copies.reduce(chosen) { $0.withPause(of: $1) }
        }
        let order: (Session, Session) -> Bool = { ($0.start, $0.id) < ($1.start, $1.id) }
        // Purchases are instant and don't take part in the single-active-session rule.
        let purchases = unique.filter { $0.kind == .PURCHASE }.map { p -> Session in var p = p; p.end = p.start; return p }
        // Breaks and logged work run alongside sessions and don't take part in the single-active
        // rule either (logged work is checked for overlaps when it's added).
        let alongside: Set<SessionKind> = [.BREAK, .DAY_OFF, .LOGGED_WORK]
        let breaks = unique.filter { alongside.contains($0.kind) && $0.end != nil }
        let sorted = unique.filter { $0.kind != .PURCHASE && !alongside.contains($0.kind) }.sorted(by: order)
        let trimmed: [Session] = sorted.enumerated().map { i, s in
            guard i + 1 < sorted.count else { return s }
            let next = sorted[i + 1]
            var s = s
            if s.end == nil || s.end! > next.start { s.end = next.start }
            return s
        }
        return (trimmed + purchases + breaks).sorted(by: order)
    }

    // ---- snapshot ----------------------------------------------------------------------------

    public func snapshot(_ sessions: [Session], now: Millis) -> Snapshot {
        let taken = normalize(sessions).filter { $0.kind == .BREAK && $0.start <= now }.map { Interval(start: $0.start, end: $0.end!) }
        let off = daysOffIn(sessions)
        if taken != breaks || off != daysOff {
            return Economy(config: config, timeZone: timeZone, history: history, breaks: taken, daysOff: off).snapshot(sessions, now: now)
        }
        // A running reward is settled last, so time bought while it runs counts for it. A running
        // activity is settled before purchases made while it runs, so its points can pay for them.
        let all = normalize(sessions).filter { $0.start <= now && $0.kind != .DAY_OFF }
        let normalized: [Session]
        if let running = all.first(where: { $0.end == nil }), running.kind == .ACTIVITY {
            normalized = all.filter { $0.end != nil && $0.start < running.start } + [running]
                + all.filter { $0.end != nil && $0.start >= running.start }
        } else {
            normalized = all.filter { $0.end != nil } + all.filter { $0.end == nil }
        }
        var state = LedgerState()
        var settlements: [Settlement] = []
        var active: ActiveStatus?
        var past: [Config: Economy] = [:]
        /// The economy with the settings in force at `t`.
        func economyAt(_ t: Millis) -> Economy {
            guard let version = history.last(where: { $0.since <= t }), version.config != config else { return self }
            if let e = past[version.config] { return e }
            let e = Economy(config: version.config.withItems(from: config), timeZone: timeZone, breaks: breaks, daysOff: daysOff)
            past[version.config] = e
            return e
        }

        var last: Millis?
        for s in normalized {
            // Finished sessions use the settings of their time; the running one uses today's.
            let e = s.end == nil ? self : economyAt(s.start)
            if let from = last { state = e.refundAtSleep(from: from, to: s.start, state: state, settlements: &settlements) }
            last = s.start
            state = e.rollWeek(state, dayOf(s.start))
            if let end = s.end {
                let (settlement, after) = e.settle(s, requestedEnd: end, state: state)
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

        if let from = last { state = refundAtSleep(from: from, to: now, state: state, settlements: &settlements) }
        let today = dayOf(now)
        // A session running across Sunday midnight keeps spending last week's points (rule 7).
        if active == nil { state = rollWeek(state, today) }
        let focus: [FocusStatus] = config.focusWindows.compactMap { f in
            containing(f.window, now).map { FocusStatus(focus: f, occurrence: $0, remainingMillis: focusRemaining(f, $0, state)) }
        }
        return Snapshot(now: now, today: today, state: state, settlements: settlements.filter { $0.session.kind != .BREAK && $0.session.kind != .DAY_OFF },
                        active: active, blackout: blackoutAt(now), focus: focus, unlock: unlockStatus(today, state),
                        onBreak: breakAt(now), breakTakenToday: breaks.contains { dayOf($0.start) == today }, breaks: breaks, daysOff: daysOff)
    }

    /// Every day covered by a day off in `sessions` (rule 22), past and planned, and why.
    public func daysOffIn(_ sessions: [Session]) -> [Day: String] {
        var out: [Day: String] = [:]
        for s in normalize(sessions) where s.kind == .DAY_OFF {
            let last = addDays(dayOf(s.end!), -1)
            var d = dayOf(s.start)
            var n = 0
            while d <= last && n < 366 { out[d] = s.targetId; d = addDays(d, 1); n += 1 }
        }
        return out
    }

    public func eligibleGrants(_ rewardId: String) -> [DailyGrant] {
        config.grants.filter { $0.rewardIds.contains(rewardId) }
            .sorted { ($0.rewardIds.count, $0.id) < ($1.rewardIds.count, $1.id) }
    }

    public func grantRemaining(_ grantId: String, _ snap: Snapshot) -> Millis {
        guard let g = config.grants.first(where: { $0.id == grantId }) else { return 0 }
        return grantRemaining(g, snap.today, snap.state)
    }

    /// Time the reward could run if started now: grants, points at its price, focus cap, unlock rules, bedtime.
    /// This economy with the snapshot's work breaks, for questions about that snapshot.
    private func with(_ snap: Snapshot) -> Economy {
        snap.breaks == breaks && snap.daysOff == daysOff ? self
            : Economy(config: config, timeZone: timeZone, history: history, breaks: snap.breaks, daysOff: snap.daysOff)
    }

    public func spendable(_ rewardId: String, _ snap: Snapshot) -> Millis {
        if snap.breaks != breaks || snap.daysOff != daysOff { return with(snap).spendable(rewardId, snap) }
        if snap.blackout != nil { return 0 }
        let probe = Session(id: "~probe", kind: .REWARD, targetId: rewardId, start: snap.now)
        return settle(probe, requestedEnd: snap.now + Self.horizon, state: snap.state).0.durationMillis
    }

    /// Prepaid: whole minutes (as millis) of the reward that can be bought now (rule 15).
    public func buyable(_ rewardId: String, _ snap: Snapshot) -> Millis { with(snap).maxPurchase(rewardId, snap.now, snap.state) }

    /// Bought time not used by the time sleep starts is handed back as points (rule 15): for each
    /// sleep start in (from, to], every reward's whole unused minutes are refunded at its price.
    private func refundAtSleep(from: Millis, to: Millis, state: LedgerState, settlements: inout [Settlement]) -> LedgerState {
        guard state.credit.values.contains(where: { $0 >= minuteMillis }) else { return state }
        let starts = config.blackouts.flatMap { occurrences($0.window, from: from, to: to + 1) }
            .map(\.start).filter { $0 > from && $0 <= to }
        guard let bed = starts.min() else { return state }
        var next = state
        for (rewardId, millis) in state.credit.sorted(by: { $0.key < $1.key }) {
            let whole = millis / minuteMillis * minuteMillis
            guard whole > 0 else { continue }
            let back = config.reward(rewardId)?.cost.points(for: whole) ?? 0
            next.points += back
            next.credit[rewardId] = millis - whole
            settlements.append(Settlement(
                session: Session(id: "refund-\(rewardId)-\(bed)", kind: .PURCHASE, targetId: rewardId, start: bed, end: bed),
                day: dayOf(bed), effectiveEnd: bed, stopReason: .BLACKOUT, earnedPoints: back, purchasedMillis: -whole))
        }
        return next
    }

    private func maxPurchase(_ rewardId: String, _ t: Millis, _ state: LedgerState) -> Millis {
        // Bought time always costs points (a free reward needs no buying).
        guard config.rules.prepaid, let reward = config.reward(rewardId), reward.cost.milliPerMinute > 0, blackoutAt(t) == nil else { return 0 }
        let day = dayOf(t)
        let inFocus: [(ScheduleWindow, Interval)] = config.focusWindows.compactMap { f in containing(f.window, t).map { (f, $0) } }
        let onBreak = breakAt(t)
        let locked = !unlockStatus(day, state).unlocked
        if inFocus.isEmpty && onBreak == nil && locked { return 0 }
        let bought = state.credit[rewardId] ?? 0
        let have = bought + eligibleGrants(rewardId).reduce(Millis(0)) { $0 + grantRemaining($1, day, state) }
        var room = reward.cost.millis(for: state.points)
        // Daily minutes don't count here: unused bought time is refunded at sleep anyway.
        if let bed = nextBlackoutStart(after: t) { room = min(room, bed - t - bought) }
        if let cap = inFocus.map({ f, occ in
            Millis(f.capMinutes) * minuteMillis - (state.focusUsed[FocusKey(focusId: f.id, occurrenceStart: occ.start)] ?? 0)
        }).min() { room = min(room, cap - have) }
        // No cap by the break's end: a break can be ended early, which must not undo a purchase
        // made during it. Time left over stays bought (and is refunded at sleep).
        _ = (locked, onBreak)
        return (max(0, room) / minuteMillis) * minuteMillis
    }

    private func nextBlackoutStart(after t: Millis) -> Millis? {
        config.blackouts.flatMap { occurrences($0.window, from: t, to: t + Self.horizon) }.map(\.start).filter { $0 > t }.min()
    }

    public func unlockStatus(_ day: Day, _ state: LedgerState) -> UnlockStatus {
        let r = config.rules
        // Extra work earlier this week (net of any shortfall) lowers today's need (rule 12).
        var surplus: Millis = 0
        var d = mondayOf(day)
        while d < day {
            surplus += (state.workByDay[d] ?? 0) - workTarget(d)
            d = addDays(d, 1)
        }
        let target = workTarget(day)
        return UnlockStatus(
            workMillis: state.workByDay[day] ?? 0, workNeededMillis: max(0, target - max(0, surplus)),
            dayTargetMillis: target,
            productiveMillis: state.productiveByDay[day] ?? 0,
            productiveNeededMillis: Millis(r.productiveMinutesPerDay) * minuteMillis,
            dayOff: daysOff[day])
    }

    /// True when `day` falls in a B week of alternating weeks.
    public func isWeekB(_ day: Day) -> Bool {
        guard let anchor = config.rules.weekAMonday else { return false }
        let days = calendar.dateComponents([.day], from: startOfDay(mondayOf(anchor)), to: startOfDay(mondayOf(day))).day ?? 0
        let weeks = Int((Double(days) / 7).rounded())
        return ((weeks % 2) + 2) % 2 == 1
    }

    /// Work expected on `day`, from its A or B week.
    public func workTarget(_ day: Day) -> Millis {
        if daysOff[day] != nil { return 0 }
        let r = config.rules
        return Millis(max(0, (isWeekB(day) ? r.workMinutesB : r.workMinutes)[isoWeekday(day)] ?? 0)) * minuteMillis
    }

    private func rollWeek(_ state: LedgerState, _ day: Day) -> LedgerState {
        guard config.rules.weeklyReset else { return state }
        let week = mondayOf(day)
        guard state.pointsWeek != week else { return state }
        var next = state
        next.points = 0
        next.pointsWeek = week
        // Bought time was paid with this week's points, so it expires with them.
        next.credit = [:]
        return next
    }

    public func canStartReward(_ rewardId: String, _ snap: Snapshot) -> Bool { spendable(rewardId, snap) > 0 }

    public func gate(_ rewardId: String, _ snap: Snapshot) -> Gate {
        if snap.breaks != breaks || snap.daysOff != daysOff { return with(snap).gate(rewardId, snap) }
        if let r = config.reward(rewardId), !r.hardBlock { return .open }
        if let a = snap.active, a.session.kind == .REWARD, a.session.targetId == rewardId, !a.expired(snap.now) { return .open }
        if let b = snap.blackout { return .blackout(endsAt: b.end) }
        let s = spendable(rewardId, snap)
        if s > 0 { return .noSession(spendableMillis: s) }
        if snap.focus.isEmpty && snap.onBreak == nil && !snap.unlock.unlocked { return .locked(snap.unlock) }
        if let f = snap.focus.filter({ $0.remainingMillis <= 0 }).max(by: { $0.occurrence.end < $1.occurrence.end }) {
            return .focusCapReached(windowEndsAt: f.occurrence.end)
        }
        if config.rules.prepaid {
            let b = buyable(rewardId, snap)
            if b > 0 { return .needsPurchase(buyableMillis: b) }
        }
        return .zeroBalance
    }

    // ---- settlement --------------------------------------------------------------------------

    public func settle(_ session: Session, requestedEnd: Millis, state: LedgerState) -> (Settlement, LedgerState) {
        let end = max(requestedEnd, session.start)
        let day = dayOf(session.start)
        switch session.kind {
        case .ACTIVITY, .LOGGED_WORK:
            let activity = config.activity(session.targetId)
            // Paused time earns nothing and isn't logged as work or productive time.
            let duration = session.activeMillis(end)
            // Points come in whole numbers, per full minute (rule 17).
            // Logged work (rule 23) counts as work time but earns nothing.
            let earned = session.kind == .LOGGED_WORK ? 0 : (activity?.earn.points(for: duration / minuteMillis * minuteMillis) ?? 0) / 1000 * 1000
            var next = state
            next.points += earned
            if activity?.work == true {
                next.workByDay[day, default: 0] += duration
            } else if activity?.productive == true {
                next.productiveByDay[day, default: 0] += duration
            }
            return (Settlement(session: session, day: day, effectiveEnd: end, stopReason: nil, earnedPoints: earned), next)
        case .REWARD:
            return settleReward(session, requestedEnd: end, day: day, state: state)
        case .BREAK, .DAY_OFF:
            return (Settlement(session: session, day: day, effectiveEnd: session.end ?? session.start, stopReason: nil), state)
        case .PURCHASE:
            guard config.rules.prepaid, let reward = config.reward(session.targetId) else {
                return (Settlement(session: session, day: day, effectiveEnd: session.start, stopReason: nil), state)
            }
            let bought = min(Millis(max(0, session.minutes)) * minuteMillis, maxPurchase(reward.id, session.start, state))
            let cost = reward.cost.points(for: bought)
            var next = state
            next.points -= cost
            next.credit[reward.id, default: 0] += bought
            return (Settlement(session: session, day: day, effectiveEnd: session.start, stopReason: nil,
                               spentPoints: cost, purchasedMillis: bought), next)
        }
    }

    private func settleReward(_ session: Session, requestedEnd: Millis, day: Day, state: LedgerState) -> (Settlement, LedgerState) {
        let cost = config.reward(session.targetId)?.cost ?? .one
        let grants = eligibleGrants(session.targetId)
        let grantTime = grants.reduce(Millis(0)) { $0 + grantRemaining($1, day, state) }
        let prepaid = config.rules.prepaid
        let paidTime = prepaid ? (state.credit[session.targetId] ?? 0) : cost.millis(for: state.points)
        let (sum, overflow) = grantTime.addingReportingOverflow(paidTime)
        var balance = overflow ? Millis.max : sum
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
            if inFocus.isEmpty && breakAt(t) == nil && !unlockStatus(dayOf(t), state).unlocked { reason = .LOCKED; break }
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
        if prepaid {
            // Bought time was paid for at purchase; using it costs no more points.
            var next = state
            next.credit[session.targetId] = max(0, (state.credit[session.targetId] ?? 0) - toCharge)
            next.grantUsed = grantUsed
            next.focusUsed = focusUsed
            return (Settlement(session: session, day: day, effectiveEnd: t, stopReason: reason,
                               grantSpend: grantSpend, pointsTimeMillis: toCharge), next)
        }
        let spent = min(cost.points(for: toCharge), max(0, state.points))
        var next = state
        next.points = state.points - spent
        next.grantUsed = grantUsed
        next.focusUsed = focusUsed
        let settlement = Settlement(session: session, day: day, effectiveEnd: t, stopReason: reason,
                                    grantSpend: grantSpend, pointsTimeMillis: toCharge, spentPoints: spent)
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
