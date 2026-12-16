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

    func applicationDidFinishLaunching(_ notification: Notification) {
        applyAppearanceMode()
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
