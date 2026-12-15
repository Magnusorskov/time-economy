import XCTest
@testable import TimeEconomyKit

/// The Mac's Start/End break and History delete (same rules as the phone's SessionController).
@MainActor
final class BreakTests: XCTestCase {
    private func store() -> Store {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("te-break-\(UUID().uuidString).json")
        let s = Store(url: url)
        s.update { d in
            d.config.activities = [Activity(id: "coding", name: "Coding", earn: PointRate(1000))]
            d.config.rules.breakMinutes = 30
        }
        return s
    }

    func testBreakPausesTheActivityAndRunsForItsLength() {
        let s = store()
        let t0 = Millis.now() - 10 * 60_000
        let a = s.start(.ACTIVITY, "coding", now: t0)!
        let now = t0 + 5 * 60_000
        let b = s.startBreak(now: now)
        XCTAssertNotNil(b)
        XCTAssertEqual(b?.end, now + 30 * 60_000)
        XCTAssertEqual(b?.targetId, a.id, "the break remembers what it paused")
        XCTAssertEqual(s.running?.id, a.id)
        XCTAssertEqual(s.running?.pausedAt, now, "the activity pauses for the break")
        XCTAssertNotNil(s.snapshot(now: now + 60_000).onBreak)
        XCTAssertTrue(s.data.unsyncedSessionIds.contains(b!.id))
    }

    func testPausedActivityResumesWhenTheBreakEnds() {
        let s = store()
        let t0 = Millis.now() - 60 * 60_000
        let a = s.start(.ACTIVITY, "coding", now: t0)!
        s.startBreak(now: t0 + 10 * 60_000)
        XCTAssertNil(s.resumeAfterBreak(now: t0 + 20 * 60_000), "still on the break")
        let end = t0 + 40 * 60_000
        XCTAssertNotNil(s.resumeAfterBreak(now: end + 1_000))
        XCTAssertEqual(s.running?.id, a.id)
        XCTAssertNil(s.running?.pausedAt)
        XCTAssertEqual(s.running?.pausedMillis, 30 * 60_000, "the break isn't counted")
        XCTAssertNil(s.resumeAfterBreak(now: end + 2_000), "only once")
    }

    func testEndingTheBreakEarlyResumesThen() {
        let s = store()
        let t0 = Millis.now() - 60 * 60_000
        s.start(.ACTIVITY, "coding", now: t0)
        s.startBreak(now: t0 + 10 * 60_000)
        s.endBreak(now: t0 + 15 * 60_000)
        s.resumeAfterBreak(now: t0 + 15 * 60_000 + 1_000)
        XCTAssertEqual(s.running?.pausedMillis, 5 * 60_000)
    }

    func testActivityStoppedByARewardStartsAgainAfterTheBreak() {
        let s = store()
        s.update { $0.config.rewards = [Reward(id: "yt", name: "YouTube", cost: PointRate(1000))] }
        let t0 = Millis.now() - 60 * 60_000
        s.start(.ACTIVITY, "coding", now: t0)
        let b = s.startBreak(now: t0 + 10 * 60_000)!
        // A reward during the break stops the paused activity (as the reward's start does).
        s.update { d in
            for i in d.sessions.indices where d.sessions[i].end == nil { d.sessions[i].end = d.sessions[i].pausedAt ?? t0 }
            d.sessions.append(Session(id: "r1", kind: .REWARD, targetId: "yt", start: t0 + 12 * 60_000, end: t0 + 40 * 60_000))
        }
        let action = s.resumeAfterBreak(now: t0 + 40 * 60_000 + 1_000)
        XCTAssertEqual(action, .restart(breakId: b.id, sessionId: BreakResume.restartId(b.id), activityId: "coding", at: t0 + 40 * 60_000))
        XCTAssertEqual(s.running?.targetId, "coding")
        XCTAssertEqual(s.running?.start, t0 + 40 * 60_000)
    }

    func testStoppingOnPurposeDuringTheBreakIsRespected() {
        let s = store()
        let t0 = Millis.now() - 60 * 60_000
        s.start(.ACTIVITY, "coding", now: t0)
        s.startBreak(now: t0 + 10 * 60_000)
        s.stopRunning(at: t0 + 15 * 60_000)
        XCTAssertNil(s.resumeAfterBreak(now: t0 + 40 * 60_000 + 1_000))
        XCTAssertNil(s.running)
    }

    func testRestartIdMatchesThePhone() {
        XCTAssertEqual(BreakResume.restartId("b1"), "7d0ef94d-7907-3ec1-87cf-8f5aabd86b1f")
    }

    func testOnlyOneBreakADay() {
        let s = store()
        let now = Millis.now()
        XCTAssertNotNil(s.startBreak(now: now))
        s.endBreak(now: now + 60_000)
        XCTAssertNil(s.snapshot(now: now + 2 * 60_000).onBreak, "ended early")
        XCTAssertNil(s.startBreak(now: now + 2 * 60_000), "already taken today")
    }

    func testNoBreakWhenSwitchedOff() {
        let s = store()
        s.update { $0.config.rules.breakMinutes = 0 }
        XCTAssertNil(s.startBreak())
    }

    func testDeleteSyncs() {
        let s = store()
        let t0 = Millis.now() - 10 * 60_000
        let a = s.start(.ACTIVITY, "coding", now: t0)!
        s.stopRunning(at: t0 + 5 * 60_000)
        s.update { $0.unsyncedSessionIds = [] }
        s.delete(a.id)
        XCTAssertTrue(s.data.sessions.first { $0.id == a.id }!.deleted)
        XCTAssertTrue(s.data.unsyncedSessionIds.contains(a.id))
    }
}
