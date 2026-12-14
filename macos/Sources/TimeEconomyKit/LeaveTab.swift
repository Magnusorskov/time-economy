/// When a blocked site is in front and can't open, the browser tab is sent to a blank page, so a
/// video that was already loaded (the hosts file only stops new lookups) stops playing. The card
/// stays up for a moment after, to say why the page went away, and a purchase brings the page back.
public struct LeaveTab {
    /// Where the tab is sent.
    public static let blankPage = "about:blank"
    /// Keep the card up this long after leaving, though the blocked page is no longer in front.
    public let hold: Millis
    /// Don't leave again within this long: the browser may still report the old URL while it navigates.
    public let settle: Millis
    /// The page that was left, to open again after buying time.
    public private(set) var leftURL: String?
    private var leftAt: Millis?

    public init(hold: Millis = 10_000, settle: Millis = 3_000) {
        self.hold = hold
        self.settle = settle
    }

    /// True when the tab showing [url] should be left now (and records it as left).
    public mutating func leave(_ url: String, now: Millis) -> Bool {
        if let at = leftAt, url == leftURL, now - at < settle { return false }
        leftURL = url
        leftAt = now
        return true
    }

    /// True while the card should stay up after leaving, with no blocked page in front.
    public func holdsCard(now: Millis) -> Bool {
        guard let at = leftAt else { return false }
        return now - at < hold
    }

    /// The page to open again (once), e.g. after buying time; nil when nothing was left recently.
    public mutating func takeBack(now: Millis) -> String? {
        defer { reset() }
        return leftURL
    }

    /// Forget the page left (the card was closed).
    public mutating func reset() {
        leftURL = nil
        leftAt = nil
    }
}
