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
    /// Opens the "Add forgotten work" sheet in History (e.g. from the popup).
    @Published var showLogWork = false

    private var ticker: Timer?
    private var lastSyncAt: Millis = 0
    private var warnedSessionId: String?
    private var seenSessionId: String?
    private var lastMinuteWarnedId: String?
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
        store.moveSitesToBrowsing()
        ticker = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.tick() }
        }
        blockedPanel.onWatch = { [weak self] in self?.updateBlockedPanel(SiteMeter.current()) }
        Task { await sync.syncNow() }
        sync.startRealtime()
        // After sleep the socket is dead: reconnect and catch up straight away.
        NSWorkspace.shared.notificationCenter.addObserver(forName: NSWorkspace.didWakeNotification, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in self?.sync.reconnectRealtime() }
        }
    }

    /// For offscreen screenshots (`--render-screens`): the given store only, with no sync,
    /// ticker, notifications or website blocker.
    init(previewStore store: Store) {
        self.store = store
        self.sync = SyncEngine(store: store)
        self.snapshot = store.snapshot()
    }

    var economy: Economy { store.economy }

    /// Make sure the Browsing reward exists (the phone creates the same one, with the same id).
    private func seedBrowsing() {
        guard store.data.lastSyncedAt != nil, store.data.config.reward(browsingRewardId) == nil else { return }
        store.save(reward: Reward(id: browsingRewardId, name: "Browsing", cost: PointRate(3000)))
    }
    var config: Config { store.data.config }

    // ---- actions ---------------------------------------------------------------------------

    func startActivity(_ id: String) {
        store.start(.ACTIVITY, id)
        afterChange()
    }

    func startReward(_ id: String) {
        if let started = store.start(.REWARD, id) {
            startedRewardId = started.id
        } else {
            message = "No time left"
        }
        afterChange()
    }

    /// Starts the work break; says which activity stopped, like the phone.
    func startBreak() {
        let running = snapshot.active.flatMap { $0.session.kind == .ACTIVITY ? config.activity($0.session.targetId)?.name : nil }
        if store.startBreak() == nil {
            message = "Can't start a break now"
        } else if let running {
            message = "\(running) paused until the break ends"
        }
        afterChange()
    }

    /// Deletes a session from History (earning only; it syncs).
    /// Adds today's work that ran without the timer (rule 23), behind the phone's password.
    func logWork(start: Millis, end: Millis, password: String) -> Store.LogWorkResult {
        let result = store.logWork(start: start, end: end, password: password)
        if result == .added {
            afterChange()
            message = "Work added · \(formatMinutes(end - start))"
        }
        return result
    }

    func deleteSession(_ id: String) {
        store.delete(id)
        afterChange()
    }

    func endBreak() {
        store.endBreak()
        afterChange()
    }

    /// Length of the break the menu offers now (locked workday, not taken yet, not asleep); else 0.
    var breakOffer: Int {
        let snap = snapshot, minutes = config.rules.breakMinutes
        return minutes > 0 && snap.onBreak == nil && !snap.breakTakenToday && snap.blackout == nil
            && snap.unlock.workDay && !snap.unlock.unlocked ? minutes : 0
    }

    /// Pauses the running activity (its clock freezes) or resumes it.
    func pause() { store.pause(); afterChange() }
    func resume() { store.resume(); afterChange() }

    func stop() {
        store.stopRunning()
        afterChange()
    }

    /// Buys minutes of a reward with points (prepaid, rule 15).
    func buy(_ rewardId: String, minutes: Int) {
        if !store.buy(rewardId, minutes: minutes) {
            message = "Can't buy now"
        }
        afterChange()
    }

    /// 5, 10, 15, 30 and 60 minutes as far as they're allowed now, plus the most that is.
    func buyOptions(_ rewardId: String) -> [Int] {
        let max = Int(economy.buyable(rewardId, snapshot) / 60_000)
        guard max > 0 else { return [] }
        return [1, 5, 10, 15, 30, 60].filter { $0 < max } + [max]
    }

    /// Bought minutes plus free grant time left today.
    func timeLeft(_ rewardId: String) -> Millis {
        snapshot.credit(rewardId) + economy.eligibleGrants(rewardId).reduce(Millis(0)) { $0 + economy.grantRemaining($1.id, snapshot) }
    }

    /// After an edit in Settings: recompute, re-apply blocking and push the change.
    func configChanged() { afterChange() }

    /// Re-reads the snapshot without syncing (for the screen renders).
    func reloadSnapshot() { snapshot = store.snapshot() }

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
    /// The last reward session started on this Mac. Only that one is stopped here when its time
    /// runs out; the device that started a session stops it, so two devices whose balances
    /// differ slightly never end each other's sessions.
    private var startedRewardId: String? {
        get { UserDefaults.standard.string(forKey: "startedRewardId") }
        set { UserDefaults.standard.set(newValue, forKey: "startedRewardId") }
    }

    private var meteredSessionId: String? {
        get { UserDefaults.standard.string(forKey: "meteredSessionId") }
        set { UserDefaults.standard.set(newValue, forKey: "meteredSessionId") }
    }

    /// Every second: what's in front, for usage stats, block stats and metering.
    private func watchFront(_ now: Millis) {
        guard now - lastMeterAt >= 1_000 else { return }
        lastMeterAt = now
        let front = SiteMeter.current()
        trackUsage(front, now)
        logBlocked(front)
        meter(front, now)
        updateBlockedPanel(front)
        leaveBackgroundTabs()
    }

    /// Without Browsing time, blocked sites in other tabs and windows are left too (a video there
    /// would otherwise keep playing, as the hosts file only stops new lookups).
    private func leaveBackgroundTabs() {
        guard config.reward(browsingRewardId).map({ !$0.archived }) == true else { return }
        switch economy.gate(browsingRewardId, snapshot) {
        case .open, .noSession: return
        default: SiteMeter.leaveBlockedTabs(blockedDomains)
        }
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

    private let blockedPanel = BlockedPanel()
    private var leaveTab = LeaveTab()

    /// While a blocked site is in front and can't open now, say so (instead of "no internet").
    private func updateBlockedPanel(_ front: SiteMeter.Front) {
        let now = Millis.now()
        guard case .browser(_, let url?) = front, let host = DomainMatcher.host(of: url),
              blockedDomains.contains(where: { DomainMatcher.matches(host: host, domain: $0) }) else {
            // Just left a blocked page: keep the card up a moment to say why, but only while that
            // tab still shows the blank page it was sent to. Closing the tab or window (Cmd-W),
            // going to another site or switching apps hides it straight away.
            let onLeftTab: Bool
            if case .browser(_, let url?) = front { onLeftTab = url == LeaveTab.blankPage } else { onLeftTab = false }
            if !(onLeftTab && leaveTab.holdsCard(now: now)) {
                if blockedPanel.isShown { leaveTab.reset() }
                blockedPanel.hide()
            }
            return
        }
        let cost = config.reward(browsingRewardId)?.cost ?? .one
        let info: BlockedInfo
        switch economy.gate(browsingRewardId, snapshot) {
        case .open, .noSession:
            // Browsing time is there: the meter is opening the site now.
            blockedPanel.hide()
            return
        case .blackout(let endsAt):
            info = BlockedInfo(host: host, title: "Sleep", message: "Sites open again at \(formatTime(endsAt)).", buyOptions: [], cost: cost)
        case .focusCapReached:
            info = BlockedInfo(host: host, title: "Break used up", message: "You've used all the time this break allows.", buyOptions: [], cost: cost)
        case .locked:
            info = BlockedInfo(host: host, title: "Not yet", message: "Do today's work first, or start your break.", buyOptions: [], cost: cost)
        case .zeroBalance:
            info = BlockedInfo(host: host, title: "Out of points", message: "You have \(formatPoints(snapshot.points)).", buyOptions: [], cost: cost)
        case .needsPurchase:
            info = BlockedInfo(host: host, title: "Buy Browsing time", message: "You have \(formatPoints(snapshot.points)).", buyOptions: buyOptions(browsingRewardId), cost: cost)
        }
        // The hosts file only stops new lookups: a page (or video) already loaded keeps going behind
        // the card, so leave it.
        if leaveTab.leave(url, now: now) { SiteMeter.leaveFrontTab(to: LeaveTab.blankPage) }
        blockedPanel.show(info, onBuy: { [weak self] minutes in
            guard let self else { return }
            self.buy(browsingRewardId, minutes: minutes)
            self.blockedPanel.hide()
            let back = self.leaveTab.takeBack(now: Millis.now())
            // Give the helper a moment to unblock, then load the page again.
            DispatchQueue.main.asyncAfter(deadline: .now() + 3) {
                if let back { SiteMeter.leaveFrontTab(to: back) } else { SiteMeter.reloadFrontTab() }
            }
        }, onClose: { [weak self] in
            self?.leaveTab.reset()
            self?.blockedPanel.hide()
        })
    }

    private func meter(_ front: SiteMeter.Front, _ now: Millis) {
        guard config.reward(browsingRewardId).map({ !$0.archived }) == true else { return }
        let siteInFront: Bool?
        switch front {
        case .other: siteInFront = false
        case .browser(_, nil): siteInFront = nil // can't tell: keep things as they are
        case .browser(_, let url?): siteInFront = SiteMeter.isBlocked(url, WebBlocker.allDomains(economy))
        }
        switch Meter.decide(economy, snapshot, inFront: siteInFront == true ? browsingRewardId : nil,
                            unknown: siteInFront == nil, startedHere: meteredSessionId) {
        case .none: return
        case .stop(let id):
            store.stop(id, at: now)
            afterChange()
        case .start(let rewardId):
            if let started = store.start(.REWARD, rewardId, now: now) {
                meteredSessionId = started.id
                startedRewardId = started.id
                afterChange()
            }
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
        resumeAfterBreak(now)
        watchFront(now)
        applyWebBlocking()
        if now - lastSyncAt > 30_000 {
            lastSyncAt = now
            Task { await sync.syncNow() }
        }
    }

    /// When a work break ends, the activity it paused carries on (or starts again).
    private func resumeAfterBreak(_ now: Millis) {
        let active = snapshot.active
        // Cheap check first: only a paused activity, or nothing running just after a break.
        let justAfter = active == nil && snapshot.breaks.contains { $0.end <= now && now - $0.end < BreakResume.restartWithin }
        guard active?.session.paused == true || justAfter, let action = store.resumeAfterBreak(now: now) else { return }
        if now - action.at < 5 * 60_000 {
            notify("Break over", "\(config.activity(action.activityId)?.name ?? "Activity") is running again")
        }
        afterChange()
    }

    private func enforce(_ now: Millis) {
        guard let active = snapshot.active, active.session.kind == .REWARD, let mustStop = active.mustStopAt,
              active.session.id == startedRewardId else { return }
        let name = config.reward(active.session.targetId)?.name ?? "Reward"
        if active.expired(now) {
            store.stop(active.session.id, at: mustStop)
            notify("\(name) stopped", stopMessage(active.mustStopReason))
            afterChange()
            return
        }
        // Warn as the time left crosses 5 minutes and 1 minute, not when a session starts short.
        let left = mustStop - now
        let why = active.mustStopReason == .BLACKOUT ? "Sleep soon" : ""
        // A session that starts with 5 minutes or less never crossed the mark: no warning for it.
        if active.session.id != seenSessionId {
            seenSessionId = active.session.id
            if left <= 300_000 { warnedSessionId = active.session.id }
            if left <= 60_000 { lastMinuteWarnedId = active.session.id }
        }
        if left > 240_000, left <= 300_000, warnedSessionId != active.session.id {
            warnedSessionId = active.session.id
            notify("5 minutes left on \(name)", why)
        }
        if left > 0, left <= 60_000, lastMinuteWarnedId != active.session.id {
            lastMinuteWarnedId = active.session.id
            notify("1 minute left on \(name)", why)
        }
    }

    private func stopMessage(_ reason: StopReason?) -> String {
        switch reason {
        case .BLACKOUT: return "Sleep"
        case .FOCUS_CAP_REACHED: return "Break used up"
        case .LOCKED: return "Break over"
        default: return "Time's up"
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
    if millis > 0 && millis < 60_000 { return "<1m" }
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
    if !u.workMet { parts.append("\(formatMinutes(u.workLeftMillis)) work") }
    if !u.productiveMet { parts.append("\(formatMinutes(u.productiveLeftMillis)) productive") }
    return parts.joined(separator: " · ") + " left"
}

func formatTime(_ millis: Millis) -> String {
    let f = DateFormatter()
    f.dateFormat = "HH:mm"
    return f.string(from: millis.date)
}
