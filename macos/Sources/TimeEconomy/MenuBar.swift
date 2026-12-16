import AppKit
import Carbon.HIToolbox
import Combine
import SwiftUI
import TimeEconomyKit

/// The menu bar item and its popup, in AppKit rather than SwiftUI's MenuBarExtra.
///
/// MenuBarExtra's window kept its old size when the content got shorter (a message or a running
/// activity going away), leaving empty bands above and below the panel. Here the panel is sized to
/// the content on every change. Owning the NSStatusItem also lets us keep one strong reference to
/// it for the app's lifetime, give it a fixed autosave name (so macOS remembers where it was dragged
/// to) and make it non-removable.
@MainActor
final class MenuBarController: NSObject, NSWindowDelegate {
    private let model: AppModel
    private let statusItem: NSStatusItem
    private let panel: MenuPanel
    private var mainWindow: NSWindow?
    private var bag = Set<AnyCancellable>()
    private var clickMonitor: Any?
    /// When the panel last closed: a click on the item that closed it must not reopen it.
    private var closedAt = Date.distantPast
    private var lastLabelKey = ""

    init(model: AppModel) {
        self.model = model
        statusItem = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
        panel = MenuPanel()
        super.init()

        statusItem.autosaveName = "TimeEconomyMenuBarItem"
        statusItem.behavior = []
        statusItem.isVisible = true
        if let button = statusItem.button {
            button.target = self
            button.action = #selector(toggle)
            button.imagePosition = .imageOnly
        }

        // The panel is resized to the content's fitting size whenever it changes (FittingHostingView),
        // so it's always exactly as tall as the content, with its top edge kept under the item.
        // No safe areas: next to the menu bar and notch they pushed the content up inside the panel.
        let content = MenuContent()
            .environmentObject(model)
            .environmentObject(model.sync)
            .themed()
            .background(PopoverBackground())
            .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
            .ignoresSafeArea()
        let host = FittingHostingView(rootView: content)
        host.safeAreaRegions = []
        host.onFit = { [weak self] in self?.positionPanel() }
        panel.contentView = host
        panel.delegate = self

        model.$snapshot.receive(on: RunLoop.main).sink { [weak self] _ in self?.updateLabel() }.store(in: &bag)
        NotificationCenter.default.publisher(for: UserDefaults.didChangeNotification)
            .receive(on: RunLoop.main).sink { [weak self] _ in self?.updateLabel() }.store(in: &bag)
        updateLabel()

        registerHotkey()
        AppWindows.openMain = { [weak self] in self?.openMain() }
        AppWindows.closeMenu = { [weak self] in self?.closePanel() }
    }

    // ---- label -------------------------------------------------------------------------------

    private func updateLabel() {
        guard let button = statusItem.button else { return }
        let compact = UserDefaults.standard.string(forKey: "menuBarStyle") == MenuBarStyle.icon.rawValue
        let (symbol, text, spoken) = menuBarLabel(model.snapshot, model.config)
        let shown = compact ? nil : text
        let key = "\(symbol)|\(shown ?? "")"
        guard key != lastLabelKey else { return }
        lastLabelKey = key
        button.image = labelImage(symbol: symbol, text: shown)
        button.setAccessibilityLabel(spoken)
        button.toolTip = compact ? text : nil
    }

    /// Text and icon drawn into one template image, so the menu bar tints it for light and dark
    /// and the coin can sit after the number.
    private func labelImage(symbol: String, text: String?) -> NSImage {
        let coinLast = symbol == coinSymbol
        let view = HStack(spacing: 3) {
            if !coinLast { Image(systemName: symbol) }
            if let text { Text(text).monospacedDigit() }
            if coinLast { Image(systemName: symbol) }
        }
        .font(.system(size: 13, weight: .medium))
        .foregroundStyle(.black)
        let renderer = ImageRenderer(content: view)
        renderer.scale = NSScreen.main?.backingScaleFactor ?? 2
        let image = renderer.nsImage ?? NSImage()
        image.isTemplate = true
        return image
    }

    // ---- panel -------------------------------------------------------------------------------

    @objc private func toggle() {
        if panel.isVisible { closePanel(); return }
        if Date().timeIntervalSince(closedAt) < 0.25 { return }
        openPanel()
    }

    private func openPanel() {
        model.reloadSnapshot()
        if let host = panel.contentView { panel.setContentSize(host.fittingSize) }
        positionPanel()
        statusItem.button?.highlight(true)
        panel.makeKeyAndOrderFront(nil)
        NSApp.activate(ignoringOtherApps: true)
        clickMonitor = NSEvent.addGlobalMonitorForEvents(matching: [.leftMouseDown, .rightMouseDown]) { [weak self] _ in
            Task { @MainActor in self?.closePanel() }
        }
    }

    func closePanel() {
        guard panel.isVisible else { return }
        panel.orderOut(nil)
        statusItem.button?.highlight(false)
        closedAt = Date()
        if let m = clickMonitor { NSEvent.removeMonitor(m); clickMonitor = nil }
    }

    nonisolated func windowDidResignKey(_ notification: Notification) {
        Task { @MainActor in
            // A Menu (e.g. buy options) opening inside the panel keeps it key; anything else closes it.
            if self.panel.isVisible && !self.panel.isKeyWindow { self.closePanel() }
        }
    }

    /// Under the item, kept on screen, top edge fixed. When macOS has hidden the item (a full menu
    /// bar, or behind the notch), at the top right of the screen instead.
    private func positionPanel() {
        let size = panel.frame.size
        if let button = statusItem.button, let itemWindow = button.window, let screen = itemWindow.screen,
           case let item = itemWindow.convertToScreen(button.convert(button.bounds, to: nil)), itemIsShown(item, on: screen) {
            let visible = screen.visibleFrame
            let x = min(max(item.minX, visible.minX + 4), visible.maxX - size.width - 4)
            panel.setFrameTopLeftPoint(NSPoint(x: x, y: item.minY - 4))
            return
        }
        guard let visible = (NSScreen.main ?? NSScreen.screens.first)?.visibleFrame else { return }
        panel.setFrameTopLeftPoint(NSPoint(x: visible.maxX - size.width - 8, y: visible.maxY - 4))
    }

    /// False when the item is off screen or behind the notch.
    private func itemIsShown(_ item: NSRect, on screen: NSScreen) -> Bool {
        guard statusItem.isVisible, screen.frame.contains(item) else { return false }
        guard screen.safeAreaInsets.top > 0 else { return true }
        let sides = [screen.auxiliaryTopLeftArea, screen.auxiliaryTopRightArea].compactMap { $0 }
        return sides.isEmpty || sides.contains { $0.insetBy(dx: -1, dy: -1).contains(item) }
    }

    /// Opens the popup (or closes it if open), wherever the item is: for the hotkey and for
    /// opening the app again from Spotlight, Launchpad or Finder.
    func togglePanel() {
        if panel.isVisible { closePanel() } else { openPanel() }
    }

    // ---- hotkey: Control-Option-T opens the popup from anywhere ---------------------------------

    static let hotkeyLabel = "⌃⌥T"
    private var hotKeyRef: EventHotKeyRef?

    private func registerHotkey() {
        var spec = EventTypeSpec(eventClass: OSType(kEventClassKeyboard), eventKind: UInt32(kEventHotKeyPressed))
        let me = Unmanaged.passUnretained(self).toOpaque()
        InstallEventHandler(GetApplicationEventTarget(), { _, _, data in
            guard let data else { return noErr }
            let controller = Unmanaged<MenuBarController>.fromOpaque(data).takeUnretainedValue()
            DispatchQueue.main.async { MainActor.assumeIsolated { controller.togglePanel() } }
            return noErr
        }, 1, &spec, me, nil)
        let id = EventHotKeyID(signature: OSType(0x5445_484B), id: 1) // "TEHK"
        RegisterEventHotKey(UInt32(kVK_ANSI_T), UInt32(controlKey | optionKey), id, GetApplicationEventTarget(), 0, &hotKeyRef)
    }

    /// Developer tool (`--render-screens`): opens the popup, draws it into a PNG and logs its size
    /// next to the content's, which must match.
    func renderPanel(to file: URL) {
        openPanel()
        RunLoop.main.run(until: Date().addingTimeInterval(0.6))
        if let view = panel.contentView, let rep = view.bitmapImageRepForCachingDisplay(in: view.bounds) {
            view.cacheDisplay(in: view.bounds, to: rep)
            try? rep.representation(using: .png, properties: [:])?.write(to: file)
            print("\(file.lastPathComponent): window \(panel.frame.size), content view \(view.frame), fitting \(view.fittingSize)")
        } else {
            print("\(file.lastPathComponent): FAILED, window \(panel.frame), content view \(panel.contentView?.frame ?? .zero)")
        }
        closePanel()
    }

    // ---- main window -------------------------------------------------------------------------

    private func openMain() {
        closePanel()
        if mainWindow == nil {
            let root = MainWindow()
                .environmentObject(model)
                .environmentObject(model.sync)
                .frame(minWidth: 480, minHeight: 420)
                .themed()
            let window = NSWindow(contentViewController: NSHostingController(rootView: root))
            window.title = "Time Economy"
            window.styleMask = [.titled, .closable, .miniaturizable, .resizable]
            window.isReleasedWhenClosed = false
            window.setContentSize(NSSize(width: 680, height: 620))
            window.setFrameAutosaveName("TimeEconomyMain")
            window.center()
            mainWindow = window
        }
        NSApp.activate(ignoringOtherApps: true)
        mainWindow?.makeKeyAndOrderFront(nil)
    }
}

/// Hooks for SwiftUI views that aren't in a SwiftUI scene.
@MainActor
enum AppWindows {
    static var openMain: () -> Void = {}
    static var closeMenu: () -> Void = {}
}

enum MenuBarStyle: String, CaseIterable {
    case full = "Icon and time"
    case icon = "Icon only"
}

/// Menu bar icon, text and spoken label: time left on a reward, elapsed on an activity (with its
/// own icon, as in the popup), otherwise the balance.
func menuBarLabel(_ snapshot: Snapshot, _ config: Config) -> (symbol: String, text: String, spoken: String) {
    if let active = snapshot.active {
        let id = active.session.targetId
        if let stop = active.mustStopAt {
            let t = formatClock(stop - snapshot.now)
            let symbol = config.reward(id).map { symbolFor($0.style, $0.name, reward: true) } ?? "play.fill"
            return (symbol, t, "\(t) left")
        }
        let t = formatClock(active.session.activeMillis(snapshot.now))
        if active.session.paused { return ("pause.fill", t, "\(t) paused") }
        let symbol = config.activity(id).map { symbolFor($0.style, $0.name, reward: false, work: $0.work) } ?? "timer"
        return (symbol, t, "\(t) running")
    }
    if snapshot.blackout != nil { return ("moon.zzz", "Sleep", "Sleep") }
    let points = formatPoints(snapshot.points).replacingOccurrences(of: " pts", with: "")
    return (coinSymbol, points, "\(points) points")
}

/// Borderless, transparent panel: the content draws its own rounded popover background.
final class MenuPanel: NSPanel {
    init() {
        super.init(contentRect: NSRect(x: 0, y: 0, width: 320, height: 400),
                   styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: true)
        isFloatingPanel = true
        level = .popUpMenu
        collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .transient]
        isOpaque = false
        backgroundColor = .clear
        hasShadow = true
        hidesOnDeactivate = false
        isReleasedWhenClosed = false
        animationBehavior = .utilityWindow
    }

    override var canBecomeKey: Bool { true }

    override func cancelOperation(_ sender: Any?) { AppWindows.closeMenu() }
}

/// A hosting view that resizes its window to the content's fitting size whenever the content's
/// size changes. (sizingOptions alone left the panel at 0×0 or at its first size.)
final class FittingHostingView<Content: View>: NSHostingView<Content> {
    var onFit: (() -> Void)?
    private var pending = false

    override func invalidateIntrinsicContentSize() {
        super.invalidateIntrinsicContentSize()
        guard !pending else { return }
        pending = true
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            self.pending = false
            let size = self.fittingSize
            guard size.width > 0, size.height > 0, let window = self.window, window.contentLayoutRect.size != size else { return }
            window.setContentSize(size)
            self.onFit?()
        }
    }
}

/// The system popover material behind the panel's content.
private struct PopoverBackground: NSViewRepresentable {
    func makeNSView(context: Context) -> NSVisualEffectView {
        let view = NSVisualEffectView()
        view.material = .popover
        view.blendingMode = .behindWindow
        view.state = .active
        return view
    }

    func updateNSView(_ nsView: NSVisualEffectView, context: Context) {}
}
