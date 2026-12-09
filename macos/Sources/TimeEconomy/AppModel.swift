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

    /// Buys minutes of a reward with points (prepaid, rule 15).
    func buy(_ rewardId: String, minutes: Int) {
        if !store.buy(rewardId, minutes: minutes) {
            message = "Can't buy time for this reward right now."
        }
        afterChange()
    }

    /// 15, 30 and 60 minutes, as far as they're allowed now, or the most that is.
    func buyOptions(_ rewardId: String) -> [Int] {
        let max = Int(economy.buyable(rewardId, snapshot) / 60_000)
        let options = [15, 30, 60].filter { $0 <= max }
        return options.isEmpty ? (max > 0 ? [max] : []) : options
    }

    /// Bought minutes plus free grant time left today.
    func timeLeft(_ rewardId: String) -> Millis {
        snapshot.credit(rewardId) + economy.eligibleGrants(rewardId).reduce(Millis(0)) { $0 + economy.grantRemaining($1.id, snapshot) }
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
        let reblocked = lastBlocklist?.isEmpty == true && !domains.isEmpty
        if WebBlocker.write(domains) {
            lastBlocklist = domains
            // Time ran out: reload the open tab once the helper has applied the block, so the page goes away.
            if reblocked { DispatchQueue.main.asyncAfter(deadline: .now() + 2) { SiteMeter.reloadFrontTab() } }
        }
    }

    // ---- metering: Browsing time only ticks while a blocked site is in front -------------------

    private var lastMeterAt: Millis = 0
    /// The Browsing session this Mac started. Only that one is stopped here, so the Mac never ends
    /// a session the phone is metering. Kept across restarts.
    private var meteredSessionId: String? {
        get { UserDefaults.standard.string(forKey: "meteredSessionId") }
        set { UserDefaults.standard.set(newValue, forKey: "meteredSessionId") }
    }

    /// Every 2 seconds: what's in front, for usage stats, block stats and metering.
    private func watchFront(_ now: Millis) {
        guard now - lastMeterAt >= 2_000 else { return }
        lastMeterAt = now
        let front = SiteMeter.current()
        trackUsage(front, now)
        logBlocked(front)
        meter(front, now)
    }

    /// App (and website) in front since when, for APP_USAGE events.
    private var usage: (app: String, host: String?, since: Millis)?

    private func trackUsage(_ front: SiteMeter.Front, _ now: Millis) {
        let app: String?, host: String?
        switch front {
        case .other(let id): app = id; host = nil
        case .browser(let id, let url): app = id; host = url.flatMap(DomainMatcher.host(of:))
        }
        if let u = usage, u.app == app, u.host == host { return }
        if let u = usage, now - u.since >= 3_000 {
            var detail = ["seconds": String((now - u.since) / 1000)]
            if let h = u.host { detail["host"] = h }
            store.log(AppEvent(type: AppEvent.Kind.appUsage, subject: u.app, detail: detail, at: u.since))
        }
        usage = app.map { ($0, host, now) }
    }

    /// The blocked host last logged, so a site that stays blocked is only recorded once.
    private var loggedBlockedHost: String?

    private func logBlocked(_ front: SiteMeter.Front) {
        guard case .browser(let id, let url?) = front, let host = DomainMatcher.host(of: url),
              blockedDomains.contains(where: { DomainMatcher.matches(host: host, domain: $0) }) else {
            loggedBlockedHost = nil
            return
        }
        guard host != loggedBlockedHost else { return }
        loggedBlockedHost = host
        let reason: String
        switch economy.gate(browsingRewardId, snapshot) {
        case .blackout: reason = "BEDTIME"
        case .focusCapReached: reason = "FOCUS_CAP"
        case .locked: reason = "LOCKED"
        case .zeroBalance: reason = "ZERO_BALANCE"
        case .needsPurchase: reason = "BUY"
        case .noSession: reason = "NO_SESSION"
        case .open: reason = "OPEN"
        }
        store.log(AppEvent(type: AppEvent.Kind.blocked, subject: host, detail: ["kind": reason, "app": id]))
    }

    private func meter(_ front: SiteMeter.Front, _ now: Millis) {
        guard config.reward(browsingRewardId).map({ !$0.archived }) == true else { return }
        let siteInFront: Bool?
        switch front {
        case .other: siteInFront = false
        case .browser(_, nil): siteInFront = nil // can't tell: keep things as they are
        case .browser(_, let url?): siteInFront = SiteMeter.isBlocked(url, WebBlocker.allDomains(economy))
        }
        let active = snapshot.active.flatMap { $0.session.kind == .REWARD && !$0.expired(now) ? $0 : nil }
        if let a = active, a.session.targetId == browsingRewardId, a.session.id == meteredSessionId, siteInFront == false {
            store.stop(a.session.id, at: now)
            afterChange()
            return
        }
        guard siteInFront == true, active?.session.targetId != browsingRewardId,
              economy.spendable(browsingRewardId, snapshot) > 0 else { return }
        if let started = store.start(.REWARD, browsingRewardId, now: now) {
            meteredSessionId = started.id
            afterChange()
        }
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
        if WebBlocker.helperInstalled { store.log(AppEvent(type: AppEvent.Kind.protection, detail: ["action": "HELPER_INSTALLED"])) }
    }

    // ---- loop --------------------------------------------------------------------------------

    private func tick() {
        let now = Millis.now()
        snapshot = store.snapshot(now: now)
        enforce(now)
        watchFront(now)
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
        default: return "Your bought time is used up. Buy more from the menu bar."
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
