import XCTest
@testable import TimeEconomyKit

// Mirrors android/core/src/test/.../EconomyTest.kt so both platforms are held to the same rules.

private let cph = TimeZone(identifier: "Europe/Copenhagen")!
private let MIN: Millis = 60_000
private let P: Millis = 1_000 // one point

/// "2026-12-07T10:00" (a Monday) in Copenhagen time.
private func at(_ s: String) -> Millis {
    let f = DateFormatter()
    f.locale = Locale(identifier: "en_US_POSIX")
    f.timeZone = cph
    f.dateFormat = "yyyy-MM-dd'T'HH:mm"
    return Millis((f.date(from: s)!.timeIntervalSince1970 * 1000).rounded())
}

// Coding 1 pt/min, studying 1.5 pt/min, rewards 3 pt/min: the old 3:1 and 2:1 rates.
private let three = PointRate(3000)
private let coding = Activity(id: "coding", name: "Coding", earn: PointRate(1000))
private let study = Activity(id: "study", name: "Studying", earn: PointRate(1500))
private let work = Activity(id: "work", name: "Work", earn: PointRate(500), work: true)
private let youtube = Reward(id: "yt", name: "YouTube", domains: ["youtube.com"], cost: three)
private let reddit = Reward(id: "rd", name: "Reddit", domains: ["reddit.com"], cost: three)
private let reading = Reward(id: "read", name: "Reading", hardBlock: false, cost: three)
private let docs = Reward(id: "docs", name: "Documentaries", cost: three)

private func act(_ id: String, _ a: Activity, _ from: String, _ to: String?) -> Session {
    Session(id: id, kind: .ACTIVITY, targetId: a.id, start: at(from), end: to.map(at))
}

private func rew(_ id: String, _ r: Reward, _ from: String, _ to: String?) -> Session {
    Session(id: id, kind: .REWARD, targetId: r.id, start: at(from), end: to.map(at))
}

private func window(_ id: String, _ type: WindowType, _ start: Int, _ end: Int, cap: Int = 0, days: Set<Int> = Set(1...7)) -> ScheduleWindow {
    ScheduleWindow(id: id, type: type, window: TimeWindow(startMinute: start, endMinute: end, days: days), capMinutes: cap)
}

final class EconomyTests: XCTestCase {
    let base = Config(activities: [coding, study], rewards: [youtube, reddit, reading, docs])

    func testEarnsAtEachRate() {
        let e = Economy(config: base, timeZone: cph)
        let snap = e.snapshot([
            act("a", coding, "2026-12-07T09:00", "2026-12-07T10:30"),
            act("b", study, "2026-12-07T11:00", "2026-12-07T11:20"),
        ], now: at("2026-12-07T12:00"))
        XCTAssertEqual(snap.points, 120 * P)
    }

    func testRewardStopsAtZero() {
        let e = Economy(config: base, timeZone: cph)
        let snap = e.snapshot([
            act("a", coding, "2026-12-07T09:00", "2026-12-07T09:30"),
            rew("r", youtube, "2026-12-07T10:00", "2026-12-07T10:30"),
        ], now: at("2026-12-07T12:00"))
        XCTAssertEqual(snap.points, 0)
        XCTAssertEqual(snap.settlements.last?.effectiveEnd, at("2026-12-07T10:10"))
        XCTAssertEqual(snap.settlements.last?.stopReason, .BALANCE_EXHAUSTED)
    }

    func testGrantsFirstNarrowestFirst() {
        var config = base
        config.grants = [
            DailyGrant(id: "shared", name: "Shared", minutesPerDay: 20, rewardIds: [reading.id, docs.id]),
            DailyGrant(id: "readOnly", name: "Reading", minutesPerDay: 10, rewardIds: [reading.id]),
        ]
        let e = Economy(config: config, timeZone: cph)
        let snap = e.snapshot([
            act("a", coding, "2026-12-07T08:00", "2026-12-07T09:00"),
            rew("r", reading, "2026-12-07T10:00", "2026-12-07T10:40"),
        ], now: at("2026-12-07T12:00"))
        XCTAssertEqual(snap.settlements.last?.grantSpend, ["readOnly": 10 * MIN, "shared": 20 * MIN])
        XCTAssertEqual(snap.settlements.last?.pointsTimeMillis, 10 * MIN)
        XCTAssertEqual(snap.settlements.last?.spentPoints, 30 * P)
        XCTAssertEqual(snap.points, 30 * P)
    }

    func testMidnightCountsTowardStartDay() {
        var config = base
        config.grants = [DailyGrant(id: "g", name: "Docs", minutesPerDay: 60, rewardIds: [docs.id])]
        let e = Economy(config: config, timeZone: cph)
        let snap = e.snapshot([rew("r", docs, "2026-12-07T23:30", "2026-12-08T00:20")], now: at("2026-12-08T09:00"))
        XCTAssertEqual(snap.settlements.first?.day, Day(year: 2026, month: 12, day: 7))
        XCTAssertEqual(snap.settlements.first?.grantSpend, ["g": 50 * MIN])
        XCTAssertEqual(e.grantRemaining("g", snap), 60 * MIN)
    }

    func testOvernightBlackoutStopsReward() {
        var config = base
        config.windows = [window("sleep", .BLACKOUT, 22 * 60 + 30, 6 * 60 + 30)]
        let e = Economy(config: config, timeZone: cph)
        let sessions = [
            act("a", coding, "2026-12-07T18:00", "2026-12-07T21:00"),
            rew("r", youtube, "2026-12-07T22:00", nil),
        ]
        let active = e.snapshot(sessions, now: at("2026-12-07T22:10")).active!
        XCTAssertEqual(active.mustStopAt, at("2026-12-07T22:30"))
        XCTAssertEqual(active.mustStopReason, .BLACKOUT)
        XCTAssertEqual(active.warnAt, at("2026-12-07T22:25"))

        let night = e.snapshot(sessions, now: at("2026-12-08T02:00"))
        XCTAssertEqual(e.gate(youtube.id, night), .blackout(endsAt: at("2026-12-08T06:30")))
        XCTAssertEqual(night.points, 90 * P)
    }

    func testFocusCapCombinesGrantAndPool() {
        var config = base
        config.grants = [DailyGrant(id: "g", name: "Docs", minutesPerDay: 30, rewardIds: [docs.id])]
        config.windows = [window("work", .FOCUS, 8 * 60, 16 * 60, cap: 30)]
        let e = Economy(config: config, timeZone: cph)
        let sessions = [
            act("a", coding, "2026-12-07T06:00", "2026-12-07T07:30"),
            rew("r1", docs, "2026-12-07T09:00", "2026-12-07T09:15"),
            rew("r2", youtube, "2026-12-07T10:00", "2026-12-07T11:00"),
        ]
        let snap = e.snapshot(sessions, now: at("2026-12-07T12:00"))
        XCTAssertEqual(snap.settlements.last?.effectiveEnd, at("2026-12-07T10:15"))
        XCTAssertEqual(snap.settlements.last?.stopReason, .FOCUS_CAP_REACHED)
        XCTAssertEqual(e.gate(youtube.id, snap), .focusCapReached(windowEndsAt: at("2026-12-07T16:00")))
        XCTAssertEqual(e.spendable(docs.id, e.snapshot(sessions, now: at("2026-12-07T17:00"))), 30 * MIN)
    }

    func testDuplicatesCountOnceAndSingleActive() {
        let e = Economy(config: base, timeZone: cph)
        let snap = e.snapshot([
            act("a", coding, "2026-12-07T09:00", nil),
            act("a", coding, "2026-12-07T09:00", "2026-12-07T09:30"),
            act("b", study, "2026-12-07T09:15", "2026-12-07T09:35"),
        ], now: at("2026-12-07T12:00"))
        // a: 09:00-09:15 (cut by b) = 5 min, b: 20 min / 2 = 10 min
        XCTAssertEqual(snap.points, 45 * P)
        XCTAssertEqual(snap.settlements.count, 2)
    }

    func testDomainMatching() {
        XCTAssertEqual(DomainMatcher.host(of: "https://m.youtube.com/watch?v=1"), "m.youtube.com")
        XCTAssertTrue(DomainMatcher.matches(host: "m.youtube.com", domain: "youtube.com"))
        XCTAssertFalse(DomainMatcher.matches(host: "notyoutube.com", domain: "youtube.com"))
    }
}

final class SyncParsingTests: XCTestCase {
    func testParsesPostgresTimestamps() {
        XCTAssertEqual(SyncEngine.parse("2026-12-09T13:46:20.123456+00:00"), 1_796_823_980_123)
        XCTAssertEqual(SyncEngine.parse("2026-12-09T13:46:20+00:00"), 1_796_823_980_000)
    }
}

final class WebBlockerTests: XCTestCase {
    func testBrowsingUnlocksAllSitesAndSiteSessionsDont() {
        let tz = TimeZone(identifier: "Europe/Copenhagen")!
        let yt = Reward(id: "yt", name: "YouTube", domains: ["www.YouTube.com"])
        let rd = Reward(id: "rd", name: "Reddit", domains: ["reddit.com"])
        let soft = Reward(id: "soft", name: "News", domains: ["news.com"], hardBlock: false)
        let browsing = Reward(id: browsingRewardId, name: "Browsing", hardBlock: false)
        let e = Economy(config: Config(activities: [Activity(id: "c", name: "Coding", earn: PointRate(1000))],
                                       rewards: [yt, rd, soft, browsing]), timeZone: tz)
        let now: Millis = 1_796_823_980_000
        let earn = Session(id: "a", kind: .ACTIVITY, targetId: "c", start: now - 3_600_000, end: now - 1_800_000)
        let ytSession = Session(id: "r", kind: .REWARD, targetId: "yt", start: now - 60_000)
        let browse = Session(id: "b", kind: .REWARD, targetId: browsingRewardId, start: now - 60_000)
        XCTAssertEqual(WebBlocker.blockedDomains(e, e.snapshot([earn, ytSession], now: now)), withSubdomains(["youtube.com", "reddit.com"]))
        XCTAssertEqual(WebBlocker.blockedDomains(e, e.snapshot([earn, browse], now: now)), [])
        XCTAssertEqual(WebBlocker.blockedDomains(e, e.snapshot([], now: now)), withSubdomains(["youtube.com", "reddit.com"]))
    }
}

extension EconomyTests {
    // ---- points, unlock rules, weekly reset (mirrors the Kotlin tests) ----------------------

    func testRewardsCostTheirOwnPrice() {
        var cheap = reading
        cheap.cost = PointRate(500)
        let e = Economy(config: Config(activities: [coding], rewards: [youtube, cheap]), timeZone: cph)
        let snap = e.snapshot([act("a", coding, "2026-12-07T09:00", "2026-12-07T09:30")], now: at("2026-12-07T10:00"))
        XCTAssertEqual(e.spendable(youtube.id, snap), 10 * MIN)
        XCTAssertEqual(e.spendable(cheap.id, snap), 60 * MIN)
    }

    func testSpendableStopsAtBedtime() {
        var c = base
        c.windows = [window("sleep", .BLACKOUT, 22 * 60 + 30, 6 * 60 + 30)]
        let e = Economy(config: c, timeZone: cph)
        let snap = e.snapshot([act("a", coding, "2026-12-07T09:00", "2026-12-07T15:00")], now: at("2026-12-07T21:30"))
        XCTAssertEqual(e.spendable(youtube.id, snap), 60 * MIN)
        XCTAssertEqual(snap.points, 360 * P)
    }

    func testWeeklyReset() {
        var c = base
        c.rules = Rules(weeklyReset: true)
        let e = Economy(config: c, timeZone: cph)
        let sessions = [
            act("a", coding, "2026-12-08T09:00", "2026-12-08T11:00"),
            act("b", coding, "2026-12-11T09:00", "2026-12-11T10:00"),
            rew("r", youtube, "2026-12-12T10:00", "2026-12-12T10:20"),
            act("c", coding, "2026-12-14T09:00", "2026-12-14T09:30"),
        ]
        XCTAssertEqual(e.snapshot(Array(sessions.prefix(2)), now: at("2026-12-11T12:00")).points, 180 * P)
        XCTAssertEqual(e.snapshot(Array(sessions.prefix(3)), now: at("2026-12-13T23:59")).points, 120 * P)
        XCTAssertEqual(e.snapshot(Array(sessions.prefix(3)), now: at("2026-12-14T00:01")).points, 0)
        XCTAssertEqual(e.snapshot(sessions, now: at("2026-12-14T10:00")).points, 30 * P)
    }

    private var gated: Config {
        Config(rules: Rules(workMinutes: Rules.sameEveryDay(450), productiveMinutesPerDay: 30),
               activities: [coding, study, work], rewards: base.rewards,
               windows: [window("break", .FOCUS, 8 * 60, 16 * 60, cap: 30)])
    }

    func testLockedUntilWorkAndProductiveTime() {
        let e = Economy(config: gated, timeZone: cph)
        let day = [act("w", work, "2026-12-07T08:00", "2026-12-07T15:30")]
        let afterWork = e.snapshot(day, now: at("2026-12-07T17:00"))
        XCTAssertTrue(afterWork.unlock.workMet)
        XCTAssertEqual(afterWork.unlock.productiveLeftMillis, 30 * MIN)
        XCTAssertEqual(e.spendable(youtube.id, afterWork), 0)
        if case .locked = e.gate(youtube.id, afterWork) {} else { XCTFail("expected locked") }

        let done = e.snapshot(day + [act("c", coding, "2026-12-07T17:00", "2026-12-07T17:30")], now: at("2026-12-07T17:30"))
        XCTAssertTrue(done.unlock.unlocked)
        if case .noSession = e.gate(youtube.id, done) {} else { XCTFail("expected open to start") }
    }

    func testWorkBreakEndsWithTheWindow() {
        let e = Economy(config: gated, timeZone: cph)
        let sessions = [act("w", work, "2026-12-07T08:00", "2026-12-07T12:00"), rew("r", youtube, "2026-12-07T15:50", nil)]
        let active = e.snapshot(sessions, now: at("2026-12-07T15:55")).active!
        XCTAssertEqual(active.mustStopAt, at("2026-12-07T16:00"))
        XCTAssertEqual(active.mustStopReason, .LOCKED)
    }

    func testEachWeekdayHasItsOwnHours() {
        var c = gated
        c.rules.workMinutes = [1: 408, 2: 535]
        let e = Economy(config: c, timeZone: cph)
        let mon = [act("w", work, "2026-12-07T08:00", "2026-12-07T13:00")]
        XCTAssertEqual(e.snapshot(mon, now: at("2026-12-07T13:00")).unlock.workNeededMillis, 408 * MIN)
        XCTAssertEqual(e.snapshot(mon, now: at("2026-12-08T09:00")).unlock.workNeededMillis, 535 * MIN) // short Monday doesn't raise Tuesday
        XCTAssertFalse(e.snapshot([], now: at("2026-12-09T09:00")).unlock.workDay)
    }

    private func off(_ id: String, _ from: String, _ afterLast: String, _ why: String = DayOff.sick) -> Session {
        Session(id: id, kind: .DAY_OFF, targetId: why, start: at(from + "T00:00"), end: at(afterLast + "T00:00"))
    }

    func testADayOffNeedsNoWork() {
        let e = Economy(config: gated, timeZone: cph)
        let sick = [off("off", "2026-12-10", "2026-12-12")]
        let thu = e.snapshot(sick + [act("c", coding, "2026-12-10T09:00", "2026-12-10T09:30")], now: at("2026-12-10T10:00"))
        XCTAssertEqual(thu.unlock.dayOff, DayOff.sick)
        XCTAssertEqual(thu.unlock.workNeededMillis, 0)
        XCTAssertTrue(thu.unlock.unlocked)
        XCTAssertFalse(e.snapshot(sick, now: at("2026-12-11T10:00")).unlock.productiveMet)
        XCTAssertEqual(e.snapshot(sick, now: at("2026-12-11T10:00")).unlock.workNeededMillis, 0)
        XCTAssertEqual(e.snapshot(sick, now: at("2026-12-09T10:00")).unlock.workNeededMillis, 450 * MIN)
        XCTAssertEqual(e.snapshot(sick, now: at("2026-12-14T10:00")).unlock.workNeededMillis, 450 * MIN)
    }

    func testAMissedDayOffKeepsEarlierExtraWork() {
        let e = Economy(config: gated, timeZone: cph)
        let s = [act("w", work, "2026-12-07T07:00", "2026-12-07T16:30"), off("off", "2026-12-08", "2026-12-09", DayOff.holiday)]
        XCTAssertEqual(e.snapshot(s, now: at("2026-12-09T08:00")).unlock.workNeededMillis, 330 * MIN)
        let planned = e.snapshot(s, now: at("2026-12-07T06:00"))
        XCTAssertEqual(planned.daysOff[Day(year: 2026, month: 12, day: 8)], DayOff.holiday)
        XCTAssertEqual(planned.unlock.workNeededMillis, 450 * MIN)
    }

    func testADeletedDayOffIsANormalDay() {
        let e = Economy(config: gated, timeZone: cph)
        var deleted = off("off", "2026-12-10", "2026-12-11")
        deleted.deleted = true
        let snap = e.snapshot([off("off", "2026-12-10", "2026-12-11"), deleted], now: at("2026-12-10T10:00"))
        XCTAssertNil(snap.unlock.dayOff)
        XCTAssertEqual(snap.unlock.workNeededMillis, 450 * MIN)
    }

    func testLoggedWorkCountsAsWorkButEarnsNothing() {
        let e = Economy(config: gated, timeZone: cph)
        let timed = act("w", work, "2026-12-14T12:00", "2026-12-14T16:00")
        let logged = Session(id: "l", kind: .LOGGED_WORK, targetId: work.id, start: at("2026-12-14T08:30"), end: at("2026-12-14T12:00"))
        let snap = e.snapshot([timed, logged], now: at("2026-12-14T16:00"))
        XCTAssertTrue(snap.unlock.workMet)
        XCTAssertEqual(snap.points, 120 * P) // only the timed 4 hours earn
        var deleted = logged
        deleted.deleted = true
        XCTAssertEqual(e.snapshot([timed, logged, deleted], now: at("2026-12-14T16:00")).unlock.workMillis, 240 * MIN)
    }

    func testAlternatingWeeks() {
        var c = gated
        c.rules = Rules(workMinutes: [2: 468], weekAMonday: Day(year: 2026, month: 12, day: 14), workMinutesB: [2: 505], productiveMinutesPerDay: 30)
        let e = Economy(config: c, timeZone: cph)
        XCTAssertEqual(e.snapshot([], now: at("2026-12-08T09:00")).unlock.workNeededMillis, 505 * MIN)
        XCTAssertEqual(e.snapshot([], now: at("2026-12-15T09:00")).unlock.workNeededMillis, 468 * MIN)
        XCTAssertEqual(e.snapshot([], now: at("2026-12-22T09:00")).unlock.workNeededMillis, 505 * MIN)
        XCTAssertEqual(e.snapshot([], now: at("2027-01-12T09:00")).unlock.workNeededMillis, 468 * MIN)
    }

    func testOldRulesStillLoad() throws {
        let json = #"{"workMinutesPerDay":450,"workMinutesPerWeek":2220,"workDays":[1,2,3],"productiveMinutesPerDay":30,"weeklyReset":true}"#
        let r = try JSONDecoder().decode(Rules.self, from: Data(json.utf8))
        XCTAssertEqual(r.workMinutes, [1: 450, 2: 450, 3: 450])
        XCTAssertEqual(r.productiveMinutesPerDay, 30)
        let back = try JSONDecoder().decode(Rules.self, from: JSONEncoder().encode(r))
        XCTAssertEqual(back, r)
    }

    func testExtraWorkCountsTowardLaterDays() {
        let e = Economy(config: gated, timeZone: cph)
        // Mon-Thu: 9 h 23 m a day covers the week's 5 x 7.5 h by Thursday evening.
        let week = (7...10).map { d in act("w\(d)", work, "2026-12-\(String(format: "%02d", d))T07:00", "2026-12-\(String(format: "%02d", d))T16:23") }
        let thursday = e.snapshot(Array(week.prefix(3)), now: at("2026-12-10T07:00"))
        XCTAssertEqual(thursday.unlock.workNeededMillis, (450 - 3 * 113) * MIN)
        let friday = week + [act("c", coding, "2026-12-11T09:00", "2026-12-11T09:30")]
        let snap = e.snapshot(friday, now: at("2026-12-11T17:00"))
        XCTAssertTrue(snap.unlock.coveredByEarlierWork)
        XCTAssertTrue(snap.unlock.unlocked)
        XCTAssertFalse(e.snapshot(friday, now: at("2026-12-14T17:00")).unlock.workMet)
    }

    func testWeekendsOnlyNeedProductiveTime() {
        let e = Economy(config: gated, timeZone: cph)
        let snap = e.snapshot([act("c", coding, "2026-12-12T10:00", "2026-12-12T10:30")], now: at("2026-12-12T11:00"))
        XCTAssertTrue(snap.unlock.unlocked)
    }

    func testGrantsResetAtMidnight() {
        var c = base
        c.grants = [DailyGrant(id: "g", name: "Docs", minutesPerDay: 30, rewardIds: [docs.id])]
        let e = Economy(config: c, timeZone: cph)
        let sessions = [rew("r", docs, "2026-12-07T20:00", "2026-12-07T20:20")]
        XCTAssertEqual(e.grantRemaining("g", e.snapshot(sessions, now: at("2026-12-07T21:00"))), 10 * MIN)
        XCTAssertEqual(e.grantRemaining("g", e.snapshot(sessions, now: at("2026-12-08T09:00"))), 30 * MIN)
    }

    func testBlackoutOnlyOnItsDays() {
        var c = base
        c.windows = [window("sleep", .BLACKOUT, 22 * 60 + 30, 6 * 60 + 30, days: [7])]
        let e = Economy(config: c, timeZone: cph)
        XCTAssertNil(e.blackoutAt(at("2026-12-07T23:00")))
        XCTAssertEqual(e.blackoutAt(at("2026-12-07T01:00"))?.end, at("2026-12-07T06:30"))
    }

    func testGateOpenOnlyForRunningRewardWithTime() {
        let e = Economy(config: base, timeZone: cph)
        let sessions = [act("a", coding, "2026-12-07T09:00", "2026-12-07T09:30"), rew("r", youtube, "2026-12-07T10:00", nil)]
        let snap = e.snapshot(sessions, now: at("2026-12-07T10:05"))
        XCTAssertEqual(e.gate(youtube.id, snap), .open)
        if case .noSession = e.gate(reddit.id, snap) {} else { XCTFail("expected noSession") }
        XCTAssertEqual(e.gate(reading.id, snap), .open)
        let later = e.snapshot(sessions, now: at("2026-12-07T10:15"))
        XCTAssertTrue(later.active!.expired(later.now))
        XCTAssertEqual(e.gate(youtube.id, later), .zeroBalance)
    }

    func testBalanceNeverNegative() {
        let e = Economy(config: base, timeZone: cph)
        let snap = e.snapshot([rew("r1", youtube, "2026-12-07T10:00", "2026-12-07T11:00"),
                               rew("r2", reddit, "2026-12-07T11:00", "2026-12-07T12:00")], now: at("2026-12-07T13:00"))
        XCTAssertEqual(snap.points, 0)
        XCTAssertTrue(snap.settlements.allSatisfy { $0.spentPoints == 0 && $0.grantSpend.isEmpty })
    }
}
