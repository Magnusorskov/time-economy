import AppKit
import SwiftUI
import TimeEconomyKit

@main
struct TimeEconomyApp: App {
    @NSApplicationDelegateAdaptor(AppDelegate.self) private var delegate

    init() {
        // Developer tool: draw the screens on sample data into PNGs and quit.
        if let i = CommandLine.arguments.firstIndex(of: "--render-screens"), i + 1 < CommandLine.arguments.count {
            renderScreens(to: URL(fileURLWithPath: CommandLine.arguments[i + 1]))
            exit(0)
        }
    }

    // The menu bar item, its popup and the main window are AppKit (see MenuBarController).
    // A SwiftUI app needs one scene; an empty Settings scene shows nothing.
    var body: some Scene {
        Settings { EmptyView() }
    }
}

@MainActor
final class AppDelegate: NSObject, NSApplicationDelegate {
    private var model: AppModel?
    private var menuBar: MenuBarController?
    private static let showPopup = Notification.Name("app.timeeconomy.mac.showPopup")

    func applicationDidFinishLaunching(_ notification: Notification) {
        // One copy only: two (e.g. a dev build next to the installed app) both write the same data
        // file and each take menu bar room. A second copy shows the first one's popup and quits.
        if let id = Bundle.main.bundleIdentifier,
           NSRunningApplication.runningApplications(withBundleIdentifier: id).contains(where: { $0 != .current }) {
            DistributedNotificationCenter.default().postNotificationName(Self.showPopup, object: nil, deliverImmediately: true)
            NSApp.terminate(nil)
            return
        }
        DistributedNotificationCenter.default().addObserver(forName: Self.showPopup, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.menuBar?.togglePanel() }
        }
        applyAppearanceMode()
        // The placeholder Settings scene can come up as an empty "Time Economy Settings" window.
        DispatchQueue.main.async {
            for window in NSApp.windows where window.title.hasSuffix("Settings") && !(window is NSPanel) { window.close() }
        }
        let model = AppModel()
        self.model = model
        menuBar = MenuBarController(model: model)
    }

    /// Opening the app again (Spotlight, Launchpad, Finder) shows the popup: the menu bar item may be
    /// hidden when the menu bar is full.
    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows flag: Bool) -> Bool {
        menuBar?.togglePanel()
        return false
    }
}
