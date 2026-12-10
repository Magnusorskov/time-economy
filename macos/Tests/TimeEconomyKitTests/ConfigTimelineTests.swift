import XCTest
@testable import TimeEconomyKit

// Mirrors android/core/src/test/.../ConfigTimelineTest.kt.

private let cph = TimeZone(identifier: "Europe/Copenhagen")!

private func at(_ s: String) -> Millis {
    let f = DateFormatter()
    f.locale = Locale(identifier: "en_US_POSIX")
    f.timeZone = cph
    f.dateFormat = "yyyy-MM-dd'T'HH:mm"
    return Millis((f.date(from: s)!.timeIntervalSince1970 * 1000).rounded())
}

private let coding = Activity(id: "coding", name: "Coding", earn: PointRate(1000))
private let studying = Activity(id: "studying", name: "Studying", earn: PointRate(1500))
private var studying2: Activity { var a = studying; a.earn = PointRate(2000); return a }
private let youtube = Reward(id: "yt", name: "YouTube", domains: ["youtube.com"], cost: PointRate(3000))

private func act(_ a: Activity, _ since: Millis) -> ItemChange {
    ItemChange(kind: ConfigTimeline.activities, itemId: a.id, since: since, item: .activity(a))
}
private func earn(_ id: String, _ target: String, _ from: String, _ to: String) -> Session {
    Session(id: id, kind: .ACTIVITY, targetId: target, start: at(from), end: at(to))
}

final class ConfigTimelineTests: XCTestCase {
    let current = Config(rules: Rules(prepaid: true), activities: [coding, studying2], rewards: [youtube])

    func testItemIsAsItsLatestChangeAndAsItsFirstBefore() {
        let v = ConfigTimeline.versions([act(coding, 0), act(studying, at("2026-12-09T19:00")), act(studying2, at("2026-12-10T10:00"))],
                                        current: current)
        XCTAssertEqual(v.map(\.since), [0, at("2026-12-10T10:00")])
        // Studying was made at 19:00, but sessions before then still find it (first change).
        XCTAssertEqual(v[0].config.activity("studying")?.earn.milliPerMinute, 1500)
        XCTAssertEqual(v[1].config.activity("studying")?.earn.milliPerMinute, 2000)
        XCTAssertTrue(v[1].config.rules.prepaid)
    }

    func testDeletedGrantIsGoneFromThenOn() {
        let g = DailyGrant(id: "g", name: "Reading", minutesPerDay: 30, rewardIds: ["yt"])
        let v = ConfigTimeline.versions([
            ItemChange(kind: ConfigTimeline.grants, itemId: "g", since: 0, item: .grant(g)),
            ItemChange(kind: ConfigTimeline.grants, itemId: "g", since: at("2026-12-10T12:00"), item: nil),
        ], current: current)
        XCTAssertEqual(v[0].config.grants, [g])
        XCTAssertEqual(v[1].config.grants, [])
    }

    func testTwoDevicesGetTheSameBalanceFromTheSharedHistory() {
        // The phone made Studying at 19:00 and changed its rate at 10:00; the Mac only heard of
        // each an hour later, and recorded its versions then.
        let base = Config(rules: Rules(prepaid: true), activities: [coding], rewards: [youtube])
        var v1 = base; v1.activities = [coding, studying]
        var v2 = base; v2.activities = [coding, studying2]
        let phone = [ConfigVersion(since: 0, config: base), ConfigVersion(since: at("2026-12-09T19:00"), config: v1),
                     ConfigVersion(since: at("2026-12-10T10:00"), config: v2)]
        let mac = [ConfigVersion(since: 0, config: base), ConfigVersion(since: at("2026-12-09T20:00"), config: v1),
                   ConfigVersion(since: at("2026-12-10T11:00"), config: v2)]
        var seen = Set<String>()
        let shared = (ConfigTimeline.changes(of: phone, includeFirst: true) + ConfigTimeline.changes(of: mac, includeFirst: false))
            .filter { seen.insert($0.key).inserted }
        let history = ConfigTimeline.versions(shared, current: v2)
        let sessions = [earn("a", "studying", "2026-12-09T19:10", "2026-12-09T19:30"),
                        earn("b", "studying", "2026-12-10T10:10", "2026-12-10T10:40")]
        let now = at("2026-12-10T12:00")
        let withShared = Economy(config: v2, timeZone: cph, history: history).snapshot(sessions, now: now).points
        let macOwn = Economy(config: v2, timeZone: cph, history: mac).snapshot(sessions, now: now).points
        XCTAssertEqual(withShared, 20 * 1500 + 30 * 2000)
        XCTAssertEqual(macOwn, 20 * 2000 + 30 * 1500)
    }

    func testUploadLeavesOutWhatDidNotChange() {
        let base = Config(rules: Rules(prepaid: true), activities: [coding], rewards: [youtube])
        var later = base; later.activities = [Activity(id: "coding", name: "Coding", earn: PointRate(2000))]
        let changes = ConfigTimeline.changes(of: [ConfigVersion(since: 0, config: base),
                                                  ConfigVersion(since: at("2026-12-10T10:00"), config: later)], includeFirst: false)
        XCTAssertEqual(changes.map(\.itemId), ["coding"])
        XCTAssertEqual(changes.first?.since, at("2026-12-10T10:00"))
        XCTAssertTrue(ConfigTimeline.versions([], current: base).isEmpty)
    }

    @MainActor func testHistoryRowRoundTrips() {
        let g = DailyGrant(id: "g", name: "Reading", minutesPerDay: 30, rewardIds: ["yt"])
        for c in [act(studying, at("2026-12-10T10:00")),
                  ItemChange(kind: ConfigTimeline.grants, itemId: "g", since: 0, item: .grant(g)),
                  ItemChange(kind: ConfigTimeline.grants, itemId: "g", since: 5, item: nil)] {
            var row = SyncEngine.historyRow(c, userId: "u")!
            row["since_at"] = (row["since_at"] as! String).replacingOccurrences(of: "Z", with: "+00:00")
            XCTAssertEqual(SyncEngine.change(row), c)
        }
    }
}
