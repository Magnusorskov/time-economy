import XCTest
@testable import TimeEconomyKit

// Mirrors android/core/src/test/.../MeterTest.kt.

private let cph = TimeZone(identifier: "Europe/Copenhagen")!

private func at(_ s: String) -> Millis {
    let f = DateFormatter()
    f.locale = Locale(identifier: "en_US_POSIX")
    f.timeZone = cph
    f.dateFormat = "yyyy-MM-dd'T'HH:mm"
    return Millis((f.date(from: s)!.timeIntervalSince1970 * 1000).rounded())
}

private let coding = Activity(id: "coding", name: "Coding", earn: PointRate(1000))
private let youtube = Reward(id: "yt", name: "YouTube", domains: ["youtube.com"], cost: PointRate(3000))
private let reddit = Reward(id: "rd", name: "Reddit", domains: ["reddit.com"], cost: PointRate(3000))

final class MeterTests: XCTestCase {
    let e = Economy(config: Config(rules: Rules(prepaid: true), activities: [coding], rewards: [youtube, reddit]), timeZone: cph)
    let earned = Session(id: "a", kind: .ACTIVITY, targetId: "coding", start: at("2026-12-07T09:00"), end: at("2026-12-07T10:00"))
    let bought = Session(id: "b", kind: .PURCHASE, targetId: "yt", start: at("2026-12-07T10:00"), end: at("2026-12-07T10:00"), minutes: 10)
    let running = Session(id: "u", kind: .REWARD, targetId: "yt", start: at("2026-12-07T10:01"))

    func snap(_ extra: [Session] = []) -> Snapshot { e.snapshot([earned, bought] + extra, now: at("2026-12-07T10:02")) }

    func testStartsWithBoughtTime() {
        XCTAssertEqual(Meter.decide(e, snap(), inFront: "yt", unknown: false, startedHere: nil), .start(rewardId: "yt"))
    }

    func testNothingWithoutBoughtTime() {
        XCTAssertEqual(Meter.decide(e, snap(), inFront: "rd", unknown: false, startedHere: nil), MeterAction.none)
    }

    func testKeepsRunningWhileInFront() {
        XCTAssertEqual(Meter.decide(e, snap([running]), inFront: "yt", unknown: false, startedHere: "u"), MeterAction.none)
    }

    func testStopsOwnSessionWhenItLeaves() {
        XCTAssertEqual(Meter.decide(e, snap([running]), inFront: nil, unknown: false, startedHere: "u"), .stop(sessionId: "u"))
    }

    func testNeverStopsAnotherDevicesSession() {
        XCTAssertEqual(Meter.decide(e, snap([running]), inFront: nil, unknown: false, startedHere: "other"), MeterAction.none)
    }

    func testUnreadableBrowserKeepsState() {
        XCTAssertEqual(Meter.decide(e, snap([running]), inFront: nil, unknown: true, startedHere: "u"), MeterAction.none)
    }

    func testHoursParseAndFormat() {
        XCTAssertEqual(Hours.parse("6:18"), 378)
        XCTAssertEqual(Hours.parse(" 6.3 "), 378)
        XCTAssertEqual(Hours.parse("6,5"), 390)
        XCTAssertEqual(Hours.parse(""), 0)
        XCTAssertNil(Hours.parse("7:75"))
        XCTAssertNil(Hours.parse("25"))
        XCTAssertNil(Hours.parse("24:30"))
        XCTAssertNil(Hours.parse("abc"))
        XCTAssertNil(Hours.parse("1:2:3"))
        XCTAssertEqual(Hours.format(378), "6:18")
        XCTAssertEqual(Hours.format(0), "")
    }

    func testManualRewardKeepsRunning() {
        let reading = Reward(id: "rd2", name: "Reading", hardBlock: false, cost: PointRate(1000))
        XCTAssertTrue(reading.isManual)
        XCTAssertFalse(Reward(id: browsingRewardId, name: "Browsing").isManual)
    }
}
