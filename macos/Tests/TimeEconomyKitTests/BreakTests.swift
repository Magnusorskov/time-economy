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

    func testBreakStopsTheActivityAndRunsForItsLength() {
        let s = store()
        let t0 = Millis.now() - 10 * 60_000
        s.start(.ACTIVITY, "coding", now: t0)
        let now = t0 + 5 * 60_000
        let b = s.startBreak(now: now)
        XCTAssertNotNil(b)
        XCTAssertEqual(b?.end, now + 30 * 60_000)
        XCTAssertNil(s.running, "the activity stops for the break")
        XCTAssertNotNil(s.snapshot(now: now + 60_000).onBreak)
        XCTAssertTrue(s.data.unsyncedSessionIds.contains(b!.id))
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
