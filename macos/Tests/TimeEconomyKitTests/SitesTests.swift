import XCTest
@testable import TimeEconomyKit

// Mirrors the Browsing tests in android/core/src/test/.../RewardMatcherTest.kt.

final class SitesTests: XCTestCase {
    func testSitesMoveToTheOneBrowsingList() {
        let browsing = Reward(id: browsingRewardId, name: "Browsing", hardBlock: false)
        let yt = Reward(id: "yt", name: "YouTube", packages: ["com.google.android.youtube"], domains: ["youtube.com", "youtu.be"])
        let reddit = Reward(id: "r", name: "Reddit", domains: ["reddit.com"])
        let loose = Reward(id: "l", name: "Loose", domains: ["news.com"], hardBlock: false)
        let config = Config(rewards: [browsing, yt, reddit, loose])

        let saved = Dictionary(uniqueKeysWithValues: config.sitesMovedToBrowsing().map { ($0.id, $0) })
        XCTAssertEqual(saved[browsingRewardId]?.domains, ["youtube.com", "youtu.be", "reddit.com"])
        XCTAssertEqual(saved[browsingRewardId]?.hardBlock, true)
        XCTAssertEqual(saved["yt"]?.domains, [])
        XCTAssertEqual(saved["yt"]?.packages, ["com.google.android.youtube"])
        XCTAssertEqual(saved["l"]?.domains, [])

        let after = Config(rewards: config.rewards.map { saved[$0.id] ?? $0 })
        XCTAssertTrue(after.sitesMovedToBrowsing().isEmpty)
        XCTAssertEqual(WebBlocker.allDomains(Economy(config: after, timeZone: TimeZone(identifier: "UTC")!)),
                       withSubdomains(["youtube.com", "youtu.be", "reddit.com"]))
    }

    func testCommonSubdomainsAreBlockedToo() {
        let e = Economy(config: Config(rewards: [Reward(id: browsingRewardId, name: "Browsing", domains: ["www.reddit.com"])]),
                        timeZone: TimeZone(identifier: "UTC")!)
        let all = WebBlocker.allDomains(e)
        XCTAssertTrue(all.contains("reddit.com"))
        XCTAssertTrue(all.contains("old.reddit.com"))
        XCTAssertFalse(all.contains("www.reddit.com"))
    }

    func testNothingMovesWithoutBrowsing() {
        XCTAssertTrue(Config(rewards: [Reward(id: "yt", name: "YouTube", domains: ["youtube.com"])]).sitesMovedToBrowsing().isEmpty)
    }
}

/// [domains] plus each one's [WebBlocker.commonSubdomains].
func withSubdomains(_ domains: Set<String>) -> Set<String> {
    domains.union(domains.flatMap { d in WebBlocker.commonSubdomains.map { "\($0).\(d)" } })
}
