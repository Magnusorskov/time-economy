import AppKit
import SwiftUI
import TimeEconomyKit

/// Draws the app's screens on sample data into PNGs (light and dark), for checking the layout
/// without clicking through the real app. Uses a throwaway store: never the real data or sync.
@MainActor
func renderScreens(to dir: URL) {
    _ = NSApplication.shared
    try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    let storeURL = FileManager.default.temporaryDirectory
        .appendingPathComponent("te-render-\(UUID().uuidString).json")
    let store = Store(url: storeURL)
    fillSample(store)
    let model = AppModel(previewStore: store)
    let c = store.data.config

    func shot<V: View>(_ name: String, width: CGFloat, height: CGFloat? = nil, _ view: V) {
        for dark in [false, true] {
            let root = view
                .environmentObject(model)
                .environmentObject(model.sync)
                .themed()
                .frame(width: width, height: height)
                .background(Color(nsColor: .windowBackgroundColor))
            let host = NSHostingView(rootView: root)
            host.appearance = NSAppearance(named: dark ? .darkAqua : .aqua)
            let size = height.map { CGSize(width: width, height: $0) } ?? CGSize(width: width, height: host.fittingSize.height)
            let window = NSWindow(contentRect: CGRect(origin: CGPoint(x: -10_000, y: -10_000), size: size),
                                  styleMask: [.borderless], backing: .buffered, defer: false)
            window.appearance = host.appearance
            window.contentView = host
            host.frame = CGRect(origin: .zero, size: size)
            host.layoutSubtreeIfNeeded()
            RunLoop.main.run(until: Date().addingTimeInterval(0.3))
            host.layoutSubtreeIfNeeded()
            guard let rep = host.bitmapImageRepForCachingDisplay(in: host.bounds) else { continue }
            host.cacheDisplay(in: host.bounds, to: rep)
            let file = dir.appendingPathComponent("\(name)_\(dark ? "dark" : "light").png")
            try? rep.representation(using: .png, properties: [:])?.write(to: file)
            window.close()
        }
    }

    shot("menu", width: 320, MenuContent())
    shot("history", width: 640, height: 560, HistoryView())
    shot("settings", width: 640, height: 900, SettingsView())
    shot("blocking", width: 640, height: 400, BlockingView())
    shot("account", width: 640, height: 400, AccountView())
    shot("appearance", width: 640, height: 600, AppearanceView())
    shot("edit_activity", width: 460, height: 620, ActivityEditor(original: c.activity("studying")))
    shot("edit_reward", width: 460, height: 660, RewardEditor(original: c.reward("youtube")))
    shot("edit_browsing", width: 460, height: 760, RewardEditor(original: c.reward(browsingRewardId)))
    shot("edit_allowance", width: 460, height: 420, GrantEditor(original: c.grants.first, rewards: c.rewards))
    shot("edit_sleep", width: 460, height: 380, WindowEditor(original: c.windows.first))
    shot("edit_rules", width: 640, height: 760, List { Section { RulesEditor(saved: c.rules) } header: { Text("Unlock rules") } })

    let cost = PointRate(3000)
    let cards: [(String, BlockedInfo)] = [
        ("buy", BlockedInfo(host: "reddit.com", title: "Buy Browsing time", message: "You have 128 pts.", buyOptions: [5, 15, 30], cost: cost)),
        ("out", BlockedInfo(host: "news.ycombinator.com", title: "Out of points", message: "You have 0 pts.", buyOptions: [], cost: cost)),
        ("sleep", BlockedInfo(host: "youtube.com", title: "Sleep", message: "Sites open again at 06:30.", buyOptions: [], cost: cost)),
        ("locked", BlockedInfo(host: "reddit.com", title: "Not yet", message: "Do today's work first, or start your break.", buyOptions: [], cost: cost)),
        ("break", BlockedInfo(host: "x.com", title: "Break used up", message: "You've used all the time this break allows.", buyOptions: [], cost: cost)),
    ]
    for (name, info) in cards {
        shot("blocked_\(name)", width: 420, BlockedCard(info: info, onBuy: { _ in }, onClose: {}).padding(10))
    }
    // The real menu bar popup window, to check it's exactly as tall as its content.
    let menuBar = MenuBarController(model: model)
    menuBar.renderPanel(to: dir.appendingPathComponent("panel.png"))
    // A running activity, then the same one paused (last, so the other screens stay as they were).
    store.start(.ACTIVITY, "coding", now: .now() - 25 * 60_000)
    model.reloadSnapshot()
    menuBar.renderPanel(to: dir.appendingPathComponent("panel_running.png"))
    shot("menu_running", width: 320, MenuContent())
    store.pause(now: .now() - 5 * 60_000)
    model.reloadSnapshot()
    shot("menu_paused", width: 320, MenuContent())
    try? FileManager.default.removeItem(at: storeURL)
}

/// A day like a real one: a few activities, a purchase, a used reward and a refund.
@MainActor
private func fillSample(_ store: Store) {
    let midnight = Millis(Calendar.current.startOfDay(for: Date()).timeIntervalSince1970 * 1000)
    func at(_ h: Int, _ m: Int) -> Millis { midnight + Millis((h * 60 + m) * 60_000) }
    let minute: Millis = 60_000
    store.update { d in
        d.config = Config(
            rules: Rules(workMinutes: Rules.sameEveryDay(450), productiveMinutesPerDay: 30, weeklyReset: true,
                         prepaid: true, breakMinutes: 30),
            activities: [
                Activity(id: "work", name: "Work", earn: PointRate(0), work: true),
                Activity(id: "coding", name: "Coding", earn: PointRate(1000)),
                Activity(id: "studying", name: "Studying", earn: PointRate(2000)),
                Activity(id: "long", name: "Deep focused language learning with flashcards", earn: PointRate(1000)),
            ],
            rewards: [
                Reward(id: browsingRewardId, name: "Browsing", domains: ["reddit.com", "news.ycombinator.com", "x.com"], cost: PointRate(3000)),
                Reward(id: "youtube", name: "YouTube", packages: ["com.google.android.youtube"], domains: ["youtube.com"], cost: PointRate(3000)),
                Reward(id: "reading", name: "Reading", hardBlock: false, cost: PointRate(1000)),
            ],
            grants: [DailyGrant(id: "g1", name: "Reading time", minutesPerDay: 30, rewardIds: ["reading"])],
            windows: [ScheduleWindow(id: "sleep", type: .BLACKOUT, window: TimeWindow(startMinute: 22 * 60 + 30, endMinute: 6 * 60 + 30))]
        )
        let y = midnight - 1_440 * minute
        func yAt(_ h: Int, _ m: Int) -> Millis { y + Millis((h * 60 + m) * 60_000) }
        d.sessions = [
            // Yesterday: the work day, then rewards bought and partly used before sleep.
            Session(id: "w1", kind: .ACTIVITY, targetId: "work", start: yAt(8, 0), end: yAt(15, 30)),
            Session(id: "s1", kind: .ACTIVITY, targetId: "coding", start: yAt(16, 0), end: yAt(17, 35)),
            Session(id: "s6", kind: .ACTIVITY, targetId: "long", start: yAt(17, 40), end: yAt(18, 20)),
            Session(id: "s3", kind: .PURCHASE, targetId: "youtube", start: yAt(19, 0), end: yAt(19, 0), minutes: 15),
            Session(id: "s4", kind: .REWARD, targetId: "youtube", start: yAt(19, 0), end: yAt(19, 12)),
            Session(id: "s5", kind: .PURCHASE, targetId: browsingRewardId, start: yAt(21, 30), end: yAt(21, 30), minutes: 60),
            Session(id: "s8", kind: .REWARD, targetId: browsingRewardId, start: yAt(21, 30), end: yAt(21, 40)),
            Session(id: "b1", kind: .BREAK, targetId: "break", start: yAt(12, 0), end: yAt(12, 30)),
            // A glance under a minute: hidden in History.
            Session(id: "g1", kind: .REWARD, targetId: "youtube", start: yAt(19, 20), end: yAt(19, 20) + 20_000),
            // Today, before getting up.
            Session(id: "s2", kind: .ACTIVITY, targetId: "studying", start: at(0, 2), end: at(0, 2) + 20 * minute),
        ]
    }
}
