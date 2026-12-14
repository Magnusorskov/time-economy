import XCTest
@testable import TimeEconomyKit

// Mirrors android/core/src/test/.../WorkLogTest.kt.

private let cph = TimeZone(identifier: "Europe/Copenhagen")!

private func at(_ s: String) -> Millis {
    let f = DateFormatter()
    f.locale = Locale(identifier: "en_US_POSIX")
    f.timeZone = cph
    f.dateFormat = "yyyy-MM-dd'T'HH:mm"
    return Millis((f.date(from: s)!.timeIntervalSince1970 * 1000).rounded())
}

final class WorkLogTests: XCTestCase {
    private let work = Activity(id: "work", name: "Work", earn: PointRate(500), work: true)
    private let coding = Activity(id: "coding", name: "Coding", earn: PointRate(1000))
    private var config: Config { Config(rules: Rules(workMinutes: Rules.sameEveryDay(450)), activities: [work, coding]) }
    private let now = at("2026-12-14T12:00") // a Monday

    private func check(_ from: String, _ to: String, _ sessions: [Session] = [], start: Int? = 480) -> WorkLog.Problem? {
        WorkLog.check(start: at(from), end: at(to), now: now, timeZone: cph, startMinuteOfDay: start, config: config, sessions: sessions)
    }

    func testLimits() {
        XCTAssertNil(check("2026-12-14T08:00", "2026-12-14T12:00"))
        XCTAssertEqual(check("2026-12-14T07:59", "2026-12-14T10:00"), .tooEarly)
        XCTAssertNil(check("2026-12-14T06:00", "2026-12-14T10:00", start: nil))
        XCTAssertEqual(check("2026-12-13T23:00", "2026-12-14T10:00", start: nil), .tooEarly)
        XCTAssertEqual(check("2026-12-14T09:00", "2026-12-14T12:01"), .inFuture)
        XCTAssertEqual(check("2026-12-14T10:00", "2026-12-14T09:00"), .tooShort)
    }

    func testNoOverlaps() {
        let coded = Session(id: "c", kind: .ACTIVITY, targetId: "coding", start: at("2026-12-14T09:00"), end: at("2026-12-14T09:30"))
        XCTAssertEqual(check("2026-12-14T08:00", "2026-12-14T09:10", [coded]), .overlaps)
        XCTAssertNil(check("2026-12-14T09:30", "2026-12-14T10:00", [coded]))
        let running = Session(id: "r", kind: .ACTIVITY, targetId: "coding", start: at("2026-12-14T11:00"))
        XCTAssertEqual(check("2026-12-14T10:00", "2026-12-14T11:30", [running]), .overlaps)
        XCTAssertNil(check("2026-12-14T10:00", "2026-12-14T11:00", [running]))
    }

    func testPhonePasswordHash() {
        // PBKDF2-SHA256, 1000 rounds, salt 0..15, as the phone's PasswordHasher stores it.
        let stored = "1000:AAECAwQFBgcICQoLDA0ODw==:cjNIKfympRSbAs88K9Rcn6XPiOL6tRYwMWZzHxqYtXg="
        XCTAssertTrue(PasswordHasher.verify("hunter22", stored))
        XCTAssertFalse(PasswordHasher.verify("hunter23", stored))
        XCTAssertFalse(PasswordHasher.verify("hunter22", "garbage"))
    }

    func testStartsParse() {
        XCTAssertEqual(SharedSettings.parseStarts("1=480,3=450,x=1,9=5"), [1: 480, 3: 450])
    }
}
