import AppKit
import TimeEconomyKit

/// Reads what's in front: the frontmost app and, for Chrome-family browsers and Safari, the active
/// tab's URL (via Apple Events; macOS asks once for permission per browser).
/// Firefox and other browsers can't be read; for them the meter keeps its current state.
enum SiteMeter {
    enum Front: Equatable {
        /// Not a browser (bundle id, if any).
        case other(bundleId: String?)
        /// A browser; `url` is nil when it can't be read.
        case browser(bundleId: String, url: String?)
    }

    private static let chromeFamily: [String: String] = [
        "com.google.Chrome": "Google Chrome",
        "com.google.Chrome.beta": "Google Chrome Beta",
        "com.brave.Browser": "Brave Browser",
        "com.microsoft.edgemac": "Microsoft Edge",
        "company.thebrowser.Browser": "Arc",
        "com.vivaldi.Vivaldi": "Vivaldi",
    ]
    private static let safari: [String: String] = [
        "com.apple.Safari": "Safari",
        "com.apple.SafariTechnologyPreview": "Safari Technology Preview",
    ]
    private static let unreadable: Set<String> = ["org.mozilla.firefox", "org.mozilla.firefoxdeveloperedition", "org.torproject.torbrowser"]

    static func current() -> Front {
        guard let app = NSWorkspace.shared.frontmostApplication, let id = app.bundleIdentifier else { return .other(bundleId: nil) }
        if let name = chromeFamily[id] {
            return .browser(bundleId: id, url: run("tell application \"\(name)\" to get URL of active tab of front window"))
        }
        if let name = safari[id] {
            return .browser(bundleId: id, url: run("tell application \"\(name)\" to get URL of front document"))
        }
        if unreadable.contains(id) { return .browser(bundleId: id, url: nil) }
        return .other(bundleId: id)
    }

    /// Reloads the active tab of the frontmost browser, so a page opened while unblocked goes away.
    static func reloadFrontTab() {
        guard let id = NSWorkspace.shared.frontmostApplication?.bundleIdentifier else { return }
        if let name = chromeFamily[id] {
            _ = run("tell application \"\(name)\" to reload active tab of front window")
        } else if let name = safari[id] {
            _ = run("tell application \"\(name)\" to set URL of front document to (URL of front document)")
        }
    }

    /// Sends the active tab of the frontmost browser to [page] (a neutral one by default).
    static func leaveFrontTab(to page: String = "https://www.google.com/") {
        guard let id = NSWorkspace.shared.frontmostApplication?.bundleIdentifier else { return }
        let page = page.replacingOccurrences(of: "\\", with: "\\\\").replacingOccurrences(of: "\"", with: "\\\"")
        if let name = chromeFamily[id] {
            _ = run("tell application \"\(name)\" to set URL of active tab of front window to \"\(page)\"")
        } else if let name = safari[id] {
            _ = run("tell application \"\(name)\" to set URL of front document to \"\(page)\"")
        }
    }

    /// Sends every tab of every running Chrome-family browser or Safari that is on a blocked site
    /// to a blank page, so a video in a background tab or window doesn't keep playing.
    /// Returns how many tabs were left.
    @discardableResult
    static func leaveBlockedTabs(_ domains: Set<String>) -> Int {
        var left = 0
        let running = Set(NSWorkspace.shared.runningApplications.compactMap(\.bundleIdentifier))
        for (id, name) in chromeFamily.merging(safari, uniquingKeysWith: { a, _ in a }) where running.contains(id) {
            // One line per tab: "<window>\t<tab>\t<url>".
            let list = """
            tell application "\(name)"
              set out to ""
              repeat with w from 1 to count of windows
                repeat with t from 1 to count of tabs of window w
                  set out to out & w & tab & t & tab & (URL of tab t of window w) & linefeed
                end repeat
              end repeat
              return out
            end tell
            """
            guard let text = run(list) else { continue }
            for line in text.split(separator: "\n") {
                let parts = line.split(separator: "\t", maxSplits: 2).map(String.init)
                guard parts.count == 3, isBlocked(parts[2], domains) else { continue }
                _ = run("tell application \"\(name)\" to set URL of tab \(parts[1]) of window \(parts[0]) to \"about:blank\"")
                left += 1
            }
        }
        return left
    }

    private static func run(_ source: String) -> String? {
        var error: NSDictionary?
        let result = NSAppleScript(source: source)?.executeAndReturnError(&error)
        guard error == nil, let s = result?.stringValue, !s.isEmpty else { return nil }
        return s
    }

    /// True when the URL is on a hard-blocked site.
    static func isBlocked(_ url: String, _ domains: Set<String>) -> Bool {
        guard let host = DomainMatcher.host(of: url) else { return false }
        return domains.contains { DomainMatcher.matches(host: host, domain: $0) }
    }
}
