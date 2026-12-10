import SwiftUI
import TimeEconomyKit

@main
struct TimeEconomyApp: App {
    @StateObject private var model = AppModel()

    init() {
        // Developer tool: draw the screens on sample data into PNGs and quit.
        if let i = CommandLine.arguments.firstIndex(of: "--render-screens"), i + 1 < CommandLine.arguments.count {
            renderScreens(to: URL(fileURLWithPath: CommandLine.arguments[i + 1]))
            exit(0)
        }
    }

    var body: some Scene {
        MenuBarExtra {
            MenuContent()
                .environmentObject(model)
                .environmentObject(model.sync)
                .themed()
        } label: {
            MenuBarLabel(snapshot: model.snapshot)
                .onAppear { applyAppearanceMode() }
        }
        .menuBarExtraStyle(.window)

        Window("Time Economy", id: "main") {
            MainWindow()
                .environmentObject(model)
                .environmentObject(model.sync)
                .frame(minWidth: 480, minHeight: 420)
                .themed()
        }
    }
}

/// Menu bar text: time left on a reward, elapsed on an activity, otherwise the balance.
struct MenuBarLabel: View {
    let snapshot: Snapshot

    /// A Label with title and icon: a symbol interpolated into one Text was dropped by the menu bar,
    /// leaving only the number.
    private func item(_ symbol: String, _ text: String) -> some View {
        Label(text, systemImage: symbol).labelStyle(.titleAndIcon)
    }

    var body: some View {
        if let active = snapshot.active {
            if let stop = active.mustStopAt {
                item("play.tv", formatClock(stop - snapshot.now))
            } else {
                item(active.session.paused ? "pause" : "hammer", formatClock(active.session.activeMillis(snapshot.now)))
            }
        } else if snapshot.blackout != nil {
            item("moon.zzz", "Sleep")
        } else {
            pointsImage(formatPoints(snapshot.points).replacingOccurrences(of: " pts", with: ""))
        }
    }

    /// The balance with the coin after the number, as everywhere else in the app. The menu bar
    /// always puts a Label's icon first and drops an HStack, so it's drawn into one template image.
    @MainActor private func pointsImage(_ text: String) -> some View {
        let renderer = ImageRenderer(content: HStack(spacing: 3) {
            Text(text).font(.system(size: 13, weight: .medium)).monospacedDigit()
            Image(systemName: coinSymbol).font(.system(size: 13))
        }.foregroundStyle(.black))
        renderer.scale = NSScreen.main?.backingScaleFactor ?? 2
        let image = renderer.nsImage ?? NSImage()
        image.isTemplate = true
        return Image(nsImage: image).accessibilityLabel("\(text) points")
    }
}
