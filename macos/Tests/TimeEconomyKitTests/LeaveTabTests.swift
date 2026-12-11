import XCTest
@testable import TimeEconomyKit

final class LeaveTabTests: XCTestCase {
    private let video = "https://www.youtube.com/watch?v=abc"

    func testLeavesABlockedPageAndHoldsTheCard() {
        var t = LeaveTab()
        XCTAssertTrue(t.leave(video, now: 0))
        XCTAssertTrue(t.holdsCard(now: 9_999))
        XCTAssertFalse(t.holdsCard(now: 10_000))
    }

    func testDoesNotLeaveTwiceWhileTheBrowserNavigates() {
        var t = LeaveTab()
        XCTAssertTrue(t.leave(video, now: 0))
        XCTAssertFalse(t.leave(video, now: 2_000))
        // Still there after it settled (e.g. the first try failed): leave again.
        XCTAssertTrue(t.leave(video, now: 3_000))
    }

    func testAnotherBlockedPageIsLeftAtOnce() {
        var t = LeaveTab()
        XCTAssertTrue(t.leave(video, now: 0))
        XCTAssertTrue(t.leave("https://www.reddit.com/", now: 500))
    }

    func testBuyingBringsTheLeftPageBackOnce() {
        var t = LeaveTab()
        _ = t.leave(video, now: 0)
        XCTAssertEqual(t.takeBack(now: 4_000), video)
        XCTAssertNil(t.takeBack(now: 4_100))
        XCTAssertFalse(t.holdsCard(now: 4_100))
    }

    func testClosingTheCardForgetsThePage() {
        var t = LeaveTab()
        _ = t.leave(video, now: 0)
        t.reset()
        XCTAssertFalse(t.holdsCard(now: 1))
        XCTAssertNil(t.takeBack(now: 1))
    }
}
