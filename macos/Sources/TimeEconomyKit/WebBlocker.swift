import Foundation

/// The "Browsing" reward: on the Mac, points are spent on it to unlock every blocked website at once.
/// Same seeded id as on Android (UUID.nameUUIDFromBytes("time-economy-seed:browsing")).
public let browsingRewardId = "24fa40fe-8ce0-3257-834d-f2fdd82de21c"

public enum WebBlocker {
    /// Domains that must be unreachable right now: every hard-blocked reward's domains, unless
    /// Browsing has time left (bought minutes or a grant, and not bedtime or locked), which unlocks
    /// all of them at once. The time is only used while a blocked site is in front (see SiteMeter).
    /// Per-site rewards (e.g. YouTube bought on the phone) don't unlock sites on the Mac.
    public static func blockedDomains(_ economy: Economy, _ snap: Snapshot) -> Set<String> {
        if let a = snap.active, a.session.kind == .REWARD, a.session.targetId == browsingRewardId, !a.expired(snap.now) {
            return []
        }
        if economy.config.rules.prepaid,
           economy.config.reward(browsingRewardId).map({ !$0.archived }) == true,
           economy.spendable(browsingRewardId, snap) > 0 {
            return []
        }
        return allDomains(economy)
    }

    /// Common subdomains also listed for each site: the hosts file can't block "every subdomain",
    /// so e.g. reddit.com also blocks old.reddit.com this way (the helper adds www. and m. itself).
    public static let commonSubdomains = ["old", "new", "np", "i", "mobile", "amp", "web", "app"]

    /// Every hard-blocked reward's domains, normalised (lowercase, no "www."), with their
    /// [commonSubdomains].
    public static func allDomains(_ economy: Economy) -> Set<String> {
        var out = Set<String>()
        for r in economy.config.rewards where r.hardBlock && !r.archived && !r.domains.isEmpty {
            do {
                for d in r.domains {
                    var domain = d.trimmingCharacters(in: .whitespaces).lowercased()
                    if domain.hasPrefix("www.") { domain.removeFirst(4) }
                    if !domain.isEmpty {
                        out.insert(domain)
                        for sub in commonSubdomains where !domain.hasPrefix(sub + ".") { out.insert("\(sub).\(domain)") }
                    }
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
