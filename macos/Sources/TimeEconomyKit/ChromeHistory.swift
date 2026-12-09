import Foundation
import SQLite3

/// Time spent on one site in Chrome over the look-back period.
public struct SiteUsage: Hashable, Sendable {
    public var domain: String
    public var millis: Millis
    public var visits: Int
}

/// Reads Chrome's local browsing history to suggest which sites to make rewards.
/// Chrome keeps the database locked while running, so each profile's file is copied first.
public enum ChromeHistory {
    public static var chromeDirectory: URL {
        FileManager.default.homeDirectoryForCurrentUser
            .appendingPathComponent("Library/Application Support/Google/Chrome", isDirectory: true)
    }

    /// History files of every Chrome profile ("Default", "Profile 1", ...).
    public static func historyFiles(in dir: URL = chromeDirectory) -> [URL] {
        let profiles = (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil)) ?? []
        return profiles
            .filter { $0.lastPathComponent == "Default" || $0.lastPathComponent.hasPrefix("Profile ") }
            .map { $0.appendingPathComponent("History") }
            .filter { FileManager.default.fileExists(atPath: $0.path) }
    }

    /// Sites used in the last `days` days across all profiles, most time first.
    public static func topSites(days: Int = 7, now: Millis = .now(), files: [URL] = historyFiles()) -> [SiteUsage] {
        var totals: [String: SiteUsage] = [:]
        let since = now - Millis(days) * 24 * 60 * minuteMillis
        for file in files {
            for (url, durationMicros) in visits(file, sinceUnixMillis: since) {
                guard let host = DomainMatcher.host(of: url), host.contains("."), url.hasPrefix("http") else { continue }
                let domain = siteDomain(host)
                var entry = totals[domain] ?? SiteUsage(domain: domain, millis: 0, visits: 0)
                entry.millis += durationMicros / 1000
                entry.visits += 1
                totals[domain] = entry
            }
        }
        return totals.values.sorted { ($0.millis, $0.visits) > ($1.millis, $1.visits) }
    }

    /// "m.youtube.com" -> "youtube.com", "news.bbc.co.uk" -> "bbc.co.uk".
    public static func siteDomain(_ host: String) -> String {
        let labels = host.split(separator: ".")
        guard labels.count > 2 else { return host }
        // Two-letter country domains with a short second level (co.uk, com.au) keep three labels.
        let tld = labels[labels.count - 1], second = labels[labels.count - 2]
        let keep = tld.count == 2 && ["co", "com", "net", "org", "ac", "gov"].contains(String(second)) ? 3 : 2
        return labels.suffix(keep).joined(separator: ".")
    }

    /// (url, visit duration in microseconds) for each visit since the given time.
    static func visits(_ file: URL, sinceUnixMillis: Millis) -> [(String, Int64)] {
        let copy = FileManager.default.temporaryDirectory.appendingPathComponent("te-history-\(UUID().uuidString).sqlite")
        defer { try? FileManager.default.removeItem(at: copy) }
        guard (try? FileManager.default.copyItem(at: file, to: copy)) != nil else { return [] }

        var db: OpaquePointer?
        guard sqlite3_open_v2(copy.path, &db, SQLITE_OPEN_READONLY, nil) == SQLITE_OK else { return [] }
        defer { sqlite3_close(db) }
        // Chrome stores times as microseconds since 1601-01-01.
        let chromeSince = (sinceUnixMillis + 11_644_473_600_000) * 1000
        let sql = "SELECT urls.url, visits.visit_duration FROM visits JOIN urls ON urls.id = visits.url WHERE visits.visit_time >= ?"
        var stmt: OpaquePointer?
        guard sqlite3_prepare_v2(db, sql, -1, &stmt, nil) == SQLITE_OK else { return [] }
        defer { sqlite3_finalize(stmt) }
        sqlite3_bind_int64(stmt, 1, chromeSince)
        var out: [(String, Int64)] = []
        while sqlite3_step(stmt) == SQLITE_ROW {
            guard let text = sqlite3_column_text(stmt, 0) else { continue }
            out.append((String(cString: text), sqlite3_column_int64(stmt, 1)))
        }
        return out
    }
}
