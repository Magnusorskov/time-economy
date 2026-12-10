import XCTest
@testable import TimeEconomyKit

// Mirrors android/core/src/test/.../PrepaidTest.kt (rule 15).

private let cph = TimeZone(identifier: "Europe/Copenhagen")!
private let MIN: Millis = 60_000
private let P: Millis = 1_000

private func at(_ s: String) -> Millis {
    let f = DateFormatter()
    f.locale = Locale(identifier: "en_US_POSIX")
    f.timeZone = cph
    f.dateFormat = "yyyy-MM-dd'T'HH:mm"
    return Millis((f.date(from: s)!.timeIntervalSince1970 * 1000).rounded())
}

private let coding = Activity(id: "coding", name: "Coding", earn: PointRate(1000))
private let youtube = Reward(id: "yt", name: "YouTube", domains: ["youtube.com"], cost: PointRate(3000))
private let reddit = Reward(id: "rd", name: "Reddit", domains: ["reddit.com"], cost: PointRate(2000))

private func earn(_ id: String, _ from: String, _ to: String) -> Session {
    Session(id: id, kind: .ACTIVITY, targetId: coding.id, start: at(from), end: at(to))
}
private func use(_ id: String, _ r: Reward, _ from: String, _ to: String?) -> Session {
    Session(id: id, kind: .REWARD, targetId: r.id, start: at(from), end: to.map(at))
}
private func buy(_ id: String, _ r: Reward, _ t: String, _ minutes: Int) -> Session {
    Session(id: id, kind: .PURCHASE, targetId: r.id, start: at(t), end: at(t), minutes: minutes)
}

final class PrepaidTests: XCTestCase {
    let config = Config(rules: Rules(prepaid: true), activities: [coding], rewards: [youtube, reddit])
    var e: Economy { Economy(config: config, timeZone: cph) }

    func testUnusedBoughtTimeRefundedAtSleep() {
        var c = config
        c.windows = [ScheduleWindow(id: "sleep", type: .BLACKOUT,
                                    window: TimeWindow(startMinute: 22 * 60, endMinute: 6 * 60, days: Set(1...7)))]
        let e = Economy(config: c, timeZone: cph)
        let sessions = [
            earn("a", "2026-12-07T09:00", "2026-12-07T10:00"),
            buy("b", youtube, "2026-12-07T21:00", 15),
            use("u", youtube, "2026-12-07T21:10", "2026-12-07T21:15"),
        ]
        let before = e.snapshot(sessions, now: at("2026-12-07T21:30"))
        XCTAssertEqual(before.points, (60 - 45) * P)
        let after = e.snapshot(sessions, now: at("2026-12-07T22:01"))
        XCTAssertEqual(after.points, (60 - 45 + 30) * P)
        XCTAssertEqual(after.credit(youtube.id), 0)
        XCTAssertEqual(after.settlements.last?.earnedPoints, 30 * P)
        XCTAssertEqual(after.settlements.last?.purchasedMillis, -10 * MIN)
    }

    func testStartedBreakOpensRewardsOnlyWhileItLasts() {
        var c = config
        c.rules = Rules(productiveMinutesPerDay: 120, prepaid: true, breakMinutes: 30)
        let e = Economy(config: c, timeZone: cph)
        let brk = Session(id: "br", kind: .BREAK, targetId: "break", start: at("2026-12-07T12:00"), end: at("2026-12-07T12:30"))
        let base = [earn("a", "2026-12-07T09:00", "2026-12-07T10:00"), brk]
        // Locked before the break: nothing can be bought.
        XCTAssertEqual(e.buyable(youtube.id, e.snapshot(base, now: at("2026-12-07T11:59"))), 0)
        // During the break: buying is capped by what's left of the break.
        let during = e.snapshot(base, now: at("2026-12-07T12:10"))
        XCTAssertEqual(e.buyable(youtube.id, during), 20 * MIN)
        XCTAssertTrue(during.breakTakenToday)
        // Using bought time stops when the break ends.
        let used = e.snapshot(base + [buy("b", youtube, "2026-12-07T12:10", 15), use("u", youtube, "2026-12-07T12:20", "2026-12-07T12:40")],
                              now: at("2026-12-07T13:00"))
        let u = used.settlements.first { $0.session.id == "u" }
        XCTAssertEqual(u?.effectiveEnd, at("2026-12-07T12:30"))
        XCTAssertEqual(u?.stopReason, .LOCKED)
        XCTAssertNil(used.onBreak)
    }

    func testBuyingCostsPointsUpfront() {
        let snap = e.snapshot([earn("a", "2026-12-07T09:00", "2026-12-07T10:00"), buy("b", youtube, "2026-12-07T10:00", 15)],
                              now: at("2026-12-07T10:05"))
        XCTAssertEqual(snap.points, (60 - 45) * P)
        XCTAssertEqual(snap.credit(youtube.id), 15 * MIN)
        XCTAssertEqual(snap.settlements.last?.purchasedMillis, 15 * MIN)
    }

    func testBoughtTimeUsedOnlyWhileRunning() {
        let snap = e.snapshot([
            earn("a", "2026-12-07T09:00", "2026-12-07T10:00"),
            buy("b", youtube, "2026-12-07T10:00", 15),
            use("u1", youtube, "2026-12-07T10:10", "2026-12-07T10:14"),
            use("u2", youtube, "2026-12-07T11:00", "2026-12-07T11:03"),
        ], now: at("2026-12-07T12:00"))
        XCTAssertEqual(snap.points, 15 * P)
        XCTAssertEqual(snap.credit(youtube.id), 8 * MIN)
    }

    func testStopsWhenBoughtTimeRunsOut() {
        let snap = e.snapshot([
            earn("a", "2026-12-07T09:00", "2026-12-07T10:00"),
            buy("b", youtube, "2026-12-07T10:00", 5),
            use("u", youtube, "2026-12-07T10:10", "2026-12-07T10:30"),
        ], now: at("2026-12-07T12:00"))
        XCTAssertEqual(snap.settlements.last?.effectiveEnd, at("2026-12-07T10:15"))
        XCTAssertEqual(snap.settlements.last?.stopReason, .BALANCE_EXHAUSTED)
        XCTAssertEqual(snap.credit(youtube.id), 0)
        XCTAssertEqual(e.spendable(reddit.id, snap), 0)
    }

    func testPurchaseCappedByBalance() {
        let snap = e.snapshot([earn("a", "2026-12-07T09:00", "2026-12-07T09:30"), buy("b", youtube, "2026-12-07T09:30", 60)],
                              now: at("2026-12-07T09:31"))
        XCTAssertEqual(snap.credit(youtube.id), 10 * MIN)
        XCTAssertEqual(snap.points, 0)
    }

    func testNoBuyingPastBedtime() {
        var c = config
        c.windows = [ScheduleWindow(id: "sleep", type: .BLACKOUT,
                                    window: TimeWindow(startMinute: 22 * 60, endMinute: 6 * 60, days: Set(1...7)))]
        let e = Economy(config: c, timeZone: cph)
        let snap = e.snapshot([earn("a", "2026-12-07T09:00", "2026-12-07T21:00"), buy("b", youtube, "2026-12-07T21:40", 60)],
                              now: at("2026-12-07T21:41"))
        XCTAssertEqual(snap.credit(youtube.id), 20 * MIN)
        XCTAssertEqual(e.buyable(youtube.id, snap), 0)
    }

    func testBuyingWhileRunningExtends() {
        let snap = e.snapshot([
            earn("a", "2026-12-07T09:00", "2026-12-07T10:00"),
            buy("b", youtube, "2026-12-07T10:00", 5),
            use("u", youtube, "2026-12-07T10:00", nil),
            buy("c", youtube, "2026-12-07T10:03", 5),
        ], now: at("2026-12-07T10:04"))
        XCTAssertEqual(snap.active?.mustStopAt, at("2026-12-07T10:10"))
    }

    func testGateAsksForPurchase() {
        let snap = e.snapshot([earn("a", "2026-12-07T09:00", "2026-12-07T10:00")], now: at("2026-12-07T10:00"))
        XCTAssertEqual(e.gate(youtube.id, snap), .needsPurchase(buyableMillis: 20 * MIN))
    }

    func testCreditExpiresWithWeeklyReset() {
        var c = config
        c.rules = Rules(weeklyReset: true, prepaid: true)
        let e = Economy(config: c, timeZone: cph)
        let snap = e.snapshot([earn("a", "2026-12-13T09:00", "2026-12-13T10:00"), buy("b", youtube, "2026-12-13T10:00", 10)],
                              now: at("2026-12-14T09:00"))
        XCTAssertEqual(snap.credit(youtube.id), 0)
        XCTAssertEqual(snap.points, 0)
    }

    func testPurchasesDontEndRunningSession() {
        let s = e.normalize([earn("a", "2026-12-07T09:00", "2026-12-07T10:00"), buy("b", youtube, "2026-12-07T09:30", 5)])
        XCTAssertEqual(s.first { $0.id == "a" }?.end, at("2026-12-07T10:00"))
    }

    func testNoBuyingWhileLockedExceptInWorkBreak() {
        var c = config
        c.rules = Rules(workMinutes: Rules.sameEveryDay(60), prepaid: true)
        c.windows = [ScheduleWindow(id: "break", type: .FOCUS, window: TimeWindow(startMinute: 12 * 60, endMinute: 13 * 60), capMinutes: 20)]
        let e = Economy(config: c, timeZone: cph)
        let sessions = [earn("a", "2026-12-07T08:00", "2026-12-07T10:00")]
        XCTAssertEqual(e.buyable(youtube.id, e.snapshot(sessions, now: at("2026-12-07T11:00"))), 0)
        XCTAssertEqual(e.buyable(youtube.id, e.snapshot(sessions, now: at("2026-12-07T12:10"))), 20 * MIN)
        let bought = e.snapshot(sessions + [buy("b", youtube, "2026-12-07T12:10", 60)], now: at("2026-12-07T12:11"))
        XCTAssertEqual(bought.credit(youtube.id), 20 * MIN)
        XCTAssertEqual(e.buyable(youtube.id, bought), 0)
    }

    func testGrantsUsedBeforeBoughtTime() {
        var c = config
        c.grants = [DailyGrant(id: "g", name: "YT", minutesPerDay: 5, rewardIds: [youtube.id])]
        let e = Economy(config: c, timeZone: cph)
        let snap = e.snapshot([
            earn("a", "2026-12-07T09:00", "2026-12-07T10:00"),
            buy("b", youtube, "2026-12-07T10:00", 10),
            use("u", youtube, "2026-12-07T10:10", "2026-12-07T10:18"),
        ], now: at("2026-12-07T11:00"))
        XCTAssertEqual(e.grantRemaining("g", snap), 0)
        XCTAssertEqual(snap.credit(youtube.id), 7 * MIN)
    }

    func testWarningFiveMinutesBeforeEnd() {
        let snap = e.snapshot([earn("a", "2026-12-07T09:00", "2026-12-07T10:00"), buy("b", youtube, "2026-12-07T10:00", 10),
                               use("u", youtube, "2026-12-07T10:00", nil)], now: at("2026-12-07T10:01"))
        XCTAssertEqual(snap.active?.warnAt, at("2026-12-07T10:05"))
    }

    func testBedtimeAddedLaterDoesNotUndoEarlierPurchase() {
        var withBed = config
        withBed.windows = [ScheduleWindow(id: "sleep", type: .BLACKOUT, window: TimeWindow(startMinute: 18 * 60, endMinute: 23 * 60))]
        let e = Economy(config: withBed, timeZone: cph,
                        history: [ConfigVersion(since: 0, config: config), ConfigVersion(since: at("2026-12-07T18:53"), config: withBed)])
        let snap = e.snapshot([earn("a", "2026-12-07T09:00", "2026-12-07T12:00"), buy("b", youtube, "2026-12-07T18:48", 15)],
                              now: at("2026-12-07T18:55"))
        XCTAssertEqual(snap.credit(youtube.id), 15 * MIN)
        XCTAssertEqual(snap.points, (180 - 45) * P)
    }

    func testActivityAndRewardLearnedOfLaterStillCountFromTheStart() {
        // This device saved a version before the activity and reward synced to it; the device that
        // made them already earned and bought with them, and both must agree on the balance.
        var before = config
        before.activities = []
        before.rewards = []
        let e = Economy(config: config, timeZone: cph,
                        history: [ConfigVersion(since: 0, config: before), ConfigVersion(since: at("2026-12-07T12:00"), config: config)])
        let snap = e.snapshot([earn("a", "2026-12-07T09:00", "2026-12-07T10:00"), buy("b", youtube, "2026-12-07T10:30", 15)],
                              now: at("2026-12-07T13:00"))
        XCTAssertEqual(snap.credit(youtube.id), 15 * MIN)
        XCTAssertEqual(snap.points, (60 - 45) * P)
    }

    func testNewRateOnlyCountsFromWhenChanged() {
        var double = config
        double.activities = [Activity(id: "coding", name: "Coding", earn: PointRate(2000))]
        let e = Economy(config: double, timeZone: cph,
                        history: [ConfigVersion(since: 0, config: config), ConfigVersion(since: at("2026-12-07T12:00"), config: double)])
        let snap = e.snapshot([earn("a", "2026-12-07T09:00", "2026-12-07T10:00"), earn("c", "2026-12-07T13:00", "2026-12-07T14:00")],
                              now: at("2026-12-07T15:00"))
        XCTAssertEqual(snap.points, (60 + 120) * P)
    }

    func testPointsAreWholeAndPerFullMinute() {
        var half = config
        half.activities = [Activity(id: "coding", name: "Coding", earn: PointRate(1500))]
        let e = Economy(config: half, timeZone: cph)
        let snap = e.snapshot([
            Session(id: "s1", kind: .ACTIVITY, targetId: "coding", start: at("2026-12-07T09:00"), end: at("2026-12-07T09:01") + 30_000),
            Session(id: "s2", kind: .ACTIVITY, targetId: "coding", start: at("2026-12-07T10:00"), end: at("2026-12-07T10:10")),
        ], now: at("2026-12-07T11:00"))
        XCTAssertEqual(snap.points, (1 + 15) * P)
    }

    func testFreeRewardCannotBeBought() {
        var free = config
        free.rewards = [Reward(id: "yt", name: "YouTube", cost: PointRate(0))]
        let e = Economy(config: free, timeZone: cph)
        let snap = e.snapshot([earn("a", "2026-12-07T09:00", "2026-12-07T10:00")], now: at("2026-12-07T10:05"))
        XCTAssertEqual(e.buyable("yt", snap), 0)
    }
}
