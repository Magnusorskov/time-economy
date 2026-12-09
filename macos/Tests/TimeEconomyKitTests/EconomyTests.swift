import XCTest
@testable import TimeEconomyKit

// Mirrors android/core/src/test/.../EconomyTest.kt so both platforms are held to the same rules.

private let cph = TimeZone(identifier: "Europe/Copenhagen")!
private let MIN: Millis = 60_000

/// "2026-12-07T10:00" (a Monday) in Copenhagen time.
private func at(_ s: String) -> Millis {
    let f = DateFormatter()
    f.locale = Locale(identifier: "en_US_POSIX")
    f.timeZone = cph
    f.dateFormat = "yyyy-MM-dd'T'HH:mm"
    return Millis((f.date(from: s)!.timeIntervalSince1970 * 1000).rounded())
}

private let coding = Activity(id: "coding", name: "Coding", rate: Rate(3, 1))
private let study = Activity(id: "study", name: "Studying", rate: Rate(2, 1))
private let youtube = Reward(id: "yt", name: "YouTube", domains: ["youtube.com"])
private let reddit = Reward(id: "rd", name: "Reddit", domains: ["reddit.com"])
private let reading = Reward(id: "read", name: "Reading", hardBlock: false)
private let docs = Reward(id: "docs", name: "Documentaries")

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
        XCTAssertEqual(snap.poolMillis, 40 * MIN)
    }

    func testRewardStopsAtZero() {
        let e = Economy(config: base, timeZone: cph)
        let snap = e.snapshot([
            act("a", coding, "2026-12-07T09:00", "2026-12-07T09:30"),
            rew("r", youtube, "2026-12-07T10:00", "2026-12-07T10:30"),
        ], now: at("2026-12-07T12:00"))
        XCTAssertEqual(snap.poolMillis, 0)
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
        XCTAssertEqual(snap.settlements.last?.poolSpend, 10 * MIN)
        XCTAssertEqual(snap.poolMillis, 10 * MIN)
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
        XCTAssertEqual(night.poolMillis, 30 * MIN)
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
        XCTAssertEqual(snap.poolMillis, 15 * MIN)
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
    func testBlocksLockedRewardsOnly() {
        let tz = TimeZone(identifier: "Europe/Copenhagen")!
        let yt = Reward(id: "yt", name: "YouTube", domains: ["www.YouTube.com"])
        let rd = Reward(id: "rd", name: "Reddit", domains: ["reddit.com"])
        let soft = Reward(id: "soft", name: "News", domains: ["news.com"], hardBlock: false)
        let e = Economy(config: Config(activities: [Activity(id: "c", name: "Coding", rate: Rate(1, 1))], rewards: [yt, rd, soft]), timeZone: tz)
        let now: Millis = 1_796_823_980_000
        let sessions = [
            Session(id: "a", kind: .ACTIVITY, targetId: "c", start: now - 3_600_000, end: now - 1_800_000),
            Session(id: "r", kind: .REWARD, targetId: "yt", start: now - 60_000),
        ]
        XCTAssertEqual(WebBlocker.blockedDomains(e, e.snapshot(sessions, now: now)), ["reddit.com"])
        XCTAssertEqual(WebBlocker.blockedDomains(e, e.snapshot([], now: now)), ["youtube.com", "reddit.com"])
    }
}
