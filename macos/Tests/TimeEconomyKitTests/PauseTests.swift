import XCTest
@testable import TimeEconomyKit

// Mirrors android/core/src/test/.../PauseTest.kt, plus the Mac store's pause and resume.

private let cph = TimeZone(identifier: "Europe/Copenhagen")!
private let MIN: Millis = 60_000
private let P: Millis = 1_000

private func at(_ s: String) -> Millis {
    let f = DateFormatter()
    f.locale = Locale(identifier: "en_US_POSIX")
    f.timeZone = cph
    f.dateFormat = s.count > 16 ? "yyyy-MM-dd'T'HH:mm:ss" : "yyyy-MM-dd'T'HH:mm"
    return Millis((f.date(from: s)!.timeIntervalSince1970 * 1000).rounded())
}

private let coding = Activity(id: "coding", name: "Coding", earn: PointRate(1000))
private let work = Activity(id: "work", name: "Work", earn: PointRate(1000), work: true)
private let youtube = Reward(id: "yt", name: "YouTube", domains: ["youtube.com"], cost: PointRate(1000))

private func codingSession(_ start: String, _ end: String? = nil, pausedMin: Millis = 0, pausedAt: String? = nil) -> Session {
    Session(id: "c", kind: .ACTIVITY, targetId: coding.id, start: at(start), end: end.map(at),
            pausedMillis: pausedMin * MIN, pausedAt: pausedAt.map(at))
}

final class PauseTests: XCTestCase {
    var e: Economy { Economy(config: Config(activities: [coding, work], rewards: [youtube]), timeZone: cph) }

    func testPausedSessionStopsEarningAndFreezes() {
        let snap = e.snapshot([codingSession("2026-12-07T09:00", pausedAt: "2026-12-07T09:20")], now: at("2026-12-07T10:00"))
        XCTAssertTrue(snap.active!.session.paused)
        XCTAssertEqual(snap.active!.soFar.earnedPoints, 20 * P)
        XCTAssertEqual(snap.active!.soFar.durationMillis, 20 * MIN)
    }

    func testResumedTimeKeepsCountingWithNoMinuteLost() {
        let snap = e.snapshot([codingSession("2026-12-07T09:00", pausedMin: 10)], now: at("2026-12-07T09:40:30"))
        XCTAssertEqual(snap.points, 30 * P)
        XCTAssertEqual(snap.active!.soFar.durationMillis, 30 * MIN + 30_000)
    }

    func testStoppedWhilePausedEarnsOnlyRunningTime() {
        let s = codingSession("2026-12-07T09:00", "2026-12-07T11:00", pausedMin: 5, pausedAt: "2026-12-07T10:00")
        let snap = e.snapshot([s], now: at("2026-12-07T12:00"))
        XCTAssertEqual(snap.points, 55 * P)
        XCTAssertEqual(snap.settlements.first?.durationMillis, 55 * MIN)
    }

    func testRewardWhilePausedEndsSessionWithoutEarningThePause() {
        let s = codingSession("2026-12-07T09:00", pausedAt: "2026-12-07T09:30")
        let r = Session(id: "r", kind: .REWARD, targetId: youtube.id, start: at("2026-12-07T10:00"))
        XCTAssertEqual(e.snapshot([s, r], now: at("2026-12-07T10:05")).points, 25 * P)
    }

    func testPausedWorkDoesNotCountAsWork() {
        let s = Session(id: "w", kind: .ACTIVITY, targetId: work.id, start: at("2026-12-07T09:00"), end: at("2026-12-07T10:00"), pausedMillis: 15 * MIN)
        XCTAssertEqual(e.snapshot([s], now: at("2026-12-07T12:00")).unlock.workMillis, 45 * MIN)
    }

    func testCopiesMergeToTheLaterPauseState() {
        let plain = codingSession("2026-12-07T09:00")
        let paused = codingSession("2026-12-07T09:00", pausedAt: "2026-12-07T09:20")
        let resumed = codingSession("2026-12-07T09:00", pausedMin: 10)
        let now = at("2026-12-07T10:00")
        XCTAssertEqual(e.snapshot([plain, paused], now: now).points, 20 * P)
        XCTAssertEqual(e.snapshot([paused, plain], now: now).points, 20 * P)
        XCTAssertEqual(e.snapshot([paused, resumed], now: now).points, 50 * P)
        XCTAssertEqual(e.snapshot([resumed, paused, plain], now: now).points, 50 * P)
    }

    @MainActor
    func testStorePauseResumeAndStopWhilePaused() {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("te-pause-\(UUID().uuidString).json")
        let s = Store(url: url)
        s.update { $0.config.activities = [coding] }
        let t0 = Millis.now() - 60 * MIN
        s.start(.ACTIVITY, "coding", now: t0)
        s.pause(now: t0 + 10 * MIN)
        XCTAssertTrue(s.running!.paused)
        s.resume(now: t0 + 30 * MIN)
        XCTAssertEqual(s.running!.pausedMillis, 20 * MIN)
        XCTAssertNil(s.running!.pausedAt)
        s.pause(now: t0 + 40 * MIN)
        s.stopRunning(at: t0 + 50 * MIN)
        let done = s.data.sessions.last!
        XCTAssertEqual(done.end, t0 + 40 * MIN, "a paused session ends where its pause began")
        XCTAssertEqual(done.activeMillis(done.end!), 20 * MIN)
        XCTAssertFalse(done.deleted)
    }
}
