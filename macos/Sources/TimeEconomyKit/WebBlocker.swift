import Foundation

/// The "Browsing" reward: on the Mac, points are spent on it to unlock every blocked website at once.
/// Same seeded id as on Android (UUID.nameUUIDFromBytes("time-economy-seed:browsing")).
public let browsingRewardId = "24fa40fe-8ce0-3257-834d-f2fdd82de21c"

public enum WebBlocker {
    /// Domains that must be unreachable right now: every hard-blocked reward's domains, unless a
    /// Browsing session with time left is running, which unlocks all of them at once.
    /// Per-site sessions (e.g. YouTube started on the phone) don't unlock sites on the Mac.
    public static func blockedDomains(_ economy: Economy, _ snap: Snapshot) -> Set<String> {
        if let a = snap.active, a.session.kind == .REWARD, a.session.targetId == browsingRewardId, !a.expired(snap.now) {
            return []
        }
        var out = Set<String>()
        for r in economy.config.rewards where r.hardBlock && !r.archived && !r.domains.isEmpty {
            do {
                for d in r.domains {
                    var domain = d.trimmingCharacters(in: .whitespaces).lowercased()
                    if domain.hasPrefix("www.") { domain.removeFirst(4) }
                    if !domain.isEmpty { out.insert(domain) }
                }
            }
        }
        return out
    }

    public static let sharedDirectory = URL(fileURLWithPath: "/Users/Shared/TimeEconomy", isDirectory: true)
    public static let blocklistURL = sharedDirectory.appendingPathComponent("blocklist")
    public static let daemonPlist = URL(fileURLWithPath: "/Library/LaunchDaemons/app.timeeconomy.hosts.plist")

    /// True when the root helper is installed (it applies the blocklist to /etc/hosts).
    public static var helperInstalled: Bool { FileManager.default.fileExists(atPath: daemonPlist.path) }

    /// Writes the blocklist the helper watches. Returns false if the helper isn't installed.
    @discardableResult
    public static func write(_ domains: Set<String>) -> Bool {
        guard helperInstalled else { return false }
        let text = domains.sorted().joined(separator: "\n") + (domains.isEmpty ? "" : "\n")
        do {
            try text.write(to: blocklistURL, atomically: false, encoding: .utf8)
            return true
        } catch {
            NSLog("TimeEconomy: couldn't write blocklist: \(error)")
            return false
        }
    }
}
