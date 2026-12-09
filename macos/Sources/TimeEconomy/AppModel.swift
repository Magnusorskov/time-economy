import Foundation
import SwiftUI
import TimeEconomyKit
import UserNotifications

/// Drives the app: ticks every second, enforces auto-stop and warnings, and syncs.
@MainActor
final class AppModel: ObservableObject {
    let store: Store
    let sync: SyncEngine
    @Published private(set) var snapshot: Snapshot
    @Published var message: String?

    private var ticker: Timer?
    private var lastSyncAt: Millis = 0
    private var warnedSessionId: String?
    private var lastBlocklist: Set<String>?
    @Published private(set) var helperInstalled = WebBlocker.helperInstalled
    @Published private(set) var blockedDomains: Set<String> = []

    init() {
        let store = Store()
        self.store = store
        self.sync = SyncEngine(store: store)
        self.snapshot = store.snapshot()
        requestNotificationPermission()
        seedBrowsing()
        ticker = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.tick() }
        }
        Task { await sync.syncNow() }
    }

    var economy: Economy { store.economy }

    /// Make sure the Browsing reward exists (the phone creates the same one, with the same id).
    private func seedBrowsing() {
        guard store.data.lastSyncedAt != nil, store.data.config.reward(browsingRewardId) == nil else { return }
        store.save(reward: Reward(id: browsingRewardId, name: "Browsing", hardBlock: false, cost: PointRate(3000)))
    }
    var config: Config { store.data.config }

    // ---- actions ---------------------------------------------------------------------------

    func startActivity(_ id: String) {
        store.start(.ACTIVITY, id)
        afterChange()
    }

    func startReward(_ id: String) {
        if store.start(.REWARD, id) == nil {
            message = "No time available for this reward right now."
        }
        afterChange()
    }

    func stop() {
        store.stopRunning()
        afterChange()
    }

    /// After an edit in Settings: recompute, re-apply blocking and push the change.
    func configChanged() { afterChange() }

    private func afterChange() {
        snapshot = store.snapshot()
        applyWebBlocking()
        Task { await sync.syncNow() }
    }

    // ---- website blocking (M5) ---------------------------------------------------------------

    /// Writes the blocklist when it changes; the root helper applies it to /etc/hosts.
    private func applyWebBlocking() {
        let domains = WebBlocker.blockedDomains(economy, snapshot)
        blockedDomains = domains
        helperInstalled = WebBlocker.helperInstalled
        guard domains != lastBlocklist else { return }
        if WebBlocker.write(domains) { lastBlocklist = domains }
    }

    /// Installs the helper with one administrator prompt.
    func installHelper() {
        guard let script = Bundle.main.resourceURL?.appendingPathComponent("helper/install.sh"),
              FileManager.default.fileExists(atPath: script.path) else {
            message = "Installer not found. Build the app with scripts/bundle.sh, or run: sudo macos/helper/install.sh"
            return
        }
        let quoted = script.path.replacingOccurrences(of: "\"", with: "\\\"")
        let source = "do shell script \"/bin/bash \\\"\(quoted)\\\"\" with administrator privileges"
        var error: NSDictionary?
        NSAppleScript(source: source)?.executeAndReturnError(&error)
        if let error {
            message = "Install cancelled or failed: \(error[NSAppleScript.errorMessage] ?? "unknown error")"
        }
        lastBlocklist = nil
        applyWebBlocking()
    }

    // ---- loop --------------------------------------------------------------------------------

    private func tick() {
        let now = Millis.now()
        snapshot = store.snapshot(now: now)
        enforce(now)
        applyWebBlocking()
        if now - lastSyncAt > 30_000 {
            lastSyncAt = now
            Task { await sync.syncNow() }
        }
    }

    private func enforce(_ now: Millis) {
        guard let active = snapshot.active, active.session.kind == .REWARD, let mustStop = active.mustStopAt else { return }
        let name = config.reward(active.session.targetId)?.name ?? "Reward"
        if active.expired(now) {
            store.stop(active.session.id, at: mustStop)
            notify("\(name) stopped", stopMessage(active.mustStopReason))
            afterChange()
            return
        }
        if let warnAt = active.warnAt, now >= warnAt, warnedSessionId != active.session.id {
            warnedSessionId = active.session.id
            let why = active.mustStopReason == .BLACKOUT ? "Bedtime starts" : "Time runs out"
            notify("5 minutes left on \(name)", "\(why) in 5 minutes.")
        }
    }

    private func stopMessage(_ reason: StopReason?) -> String {
        switch reason {
        case .BLACKOUT: return "Bedtime has started. Rewards are locked until the blackout ends."
        case .FOCUS_CAP_REACHED: return "You've used this focus window's reward cap."
        case .LOCKED: return "The work break is over. Rewards unlock once today's work and productive time are done."
        default: return "You're out of points. Start an activity to earn more."
        }
    }

    // ---- notifications ---------------------------------------------------------------------

    /// Notifications need a real app bundle; `swift run` has none, so skip them there.
    private var canNotify: Bool { Bundle.main.bundleIdentifier != nil && Bundle.main.bundlePath.hasSuffix(".app") }

    private func requestNotificationPermission() {
        guard canNotify else { return }
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    private func notify(_ title: String, _ body: String) {
        guard canNotify else { NSLog("TimeEconomy: \(title): \(body)"); return }
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: UUID().uuidString, content: content, trigger: nil))
    }
}

// ---- formatting --------------------------------------------------------------------------------

func formatClock(_ millis: Millis) -> String {
    let total = max(0, millis) / 1000
    let h = total / 3600, m = (total % 3600) / 60, s = total % 60
    return h > 0 ? String(format: "%d:%02d:%02d", h, m, s) : String(format: "%d:%02d", m, s)
}

func formatMinutes(_ millis: Millis) -> String {
    let minutes = max(0, millis) / 60_000
    let h = minutes / 60, m = minutes % 60
    if h > 0 && m > 0 { return "\(h)h \(m)m" }
    if h > 0 { return "\(h)h" }
    return "\(m)m"
}

/// Milli-points -> "12 pts" / "12.5 pts".
func formatPoints(_ milli: Millis) -> String {
    let tenths = max(0, milli) / 100
    return tenths % 10 == 0 ? "\(tenths / 10) pts" : "\(tenths / 10).\(tenths % 10) pts"
}

/// 1500 -> "1.5".
func formatRate(_ r: PointRate) -> String {
    let v = Double(r.milliPerMinute) / 1000
    return v == v.rounded() ? String(Int(v)) : String(format: "%g", v)
}

/// What's left before rewards unlock today, or nil.
func unlockText(_ u: UnlockStatus) -> String? {
    if u.unlocked { return nil }
    var parts: [String] = []
    if !u.workMet { parts.append("\(formatMinutes(u.workLeftMillis)) more work") }
    if !u.productiveMet { parts.append("\(formatMinutes(u.productiveLeftMillis)) more productive time") }
    return "Rewards unlock after " + parts.joined(separator: " and ")
}

func formatTime(_ millis: Millis) -> String {
    let f = DateFormatter()
    f.dateFormat = "HH:mm"
    return f.string(from: millis.date)
}
