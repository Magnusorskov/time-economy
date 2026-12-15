import AppKit
import SwiftUI
import TimeEconomyKit

/// What the blocked-site card shows. A blocked site otherwise just looks like "no internet"
/// (the hosts file points it nowhere), so this says it's Time Economy and why.
struct BlockedInfo: Equatable {
    let host: String
    let title: String
    let message: String
    /// Minutes of Browsing that can be bought now (empty = no buying).
    let buyOptions: [Int]
    let cost: PointRate
}

/// A small floating card over the browser while a blocked site is in front.
@MainActor
final class BlockedPanel {
    private var panel: NSPanel?
    private var shown: BlockedInfo?
    /// Checks what's in front 4 times a second while the card is up, so it goes away as soon as
    /// the tab or window is closed (the app's own check runs once a second).
    private var watch: Timer?
    /// Called by the watch timer.
    var onWatch: (() -> Void)?

    var isShown: Bool { shown != nil }

    func show(_ info: BlockedInfo, onBuy: @escaping (Int) -> Void, onClose: @escaping () -> Void) {
        guard info != shown else { return }
        shown = info
        let view = BlockedCard(info: info, onBuy: onBuy, onClose: onClose).themed()
        let panel = self.panel ?? makePanel()
        panel.contentView = NSHostingView(rootView: view)
        panel.setContentSize(panel.contentView!.fittingSize)
        if let screen = NSScreen.main {
            let frame = screen.visibleFrame
            let size = panel.frame.size
            panel.setFrameOrigin(NSPoint(x: frame.midX - size.width / 2, y: frame.maxY - size.height - frame.height * 0.18))
        }
        panel.orderFrontRegardless()
        self.panel = panel
        if watch == nil {
            watch = Timer.scheduledTimer(withTimeInterval: 0.25, repeats: true) { [weak self] _ in
                Task { @MainActor in self?.onWatch?() }
            }
        }
    }

    func hide() {
        shown = nil
        panel?.orderOut(nil)
        watch?.invalidate()
        watch = nil
    }

    private func makePanel() -> NSPanel {
        let panel = NSPanel(
            contentRect: NSRect(x: 0, y: 0, width: 380, height: 220),
            styleMask: [.borderless, .nonactivatingPanel],
            backing: .buffered, defer: false
        )
        panel.level = .floating
        panel.isFloatingPanel = true
        panel.hidesOnDeactivate = false
        panel.isOpaque = false
        panel.backgroundColor = .clear
        panel.hasShadow = true
        panel.isMovableByWindowBackground = true
        panel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
        return panel
    }
}

struct BlockedCard: View {
    let info: BlockedInfo
    let onBuy: (Int) -> Void
    let onClose: () -> Void
    @Environment(\.theme) private var theme

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 10) {
                Image(systemName: "lock.fill")
                    .foregroundStyle(theme.spend)
                    .frame(width: 32, height: 32)
                    .background(Circle().fill(theme.spend.opacity(0.15)))
                VStack(alignment: .leading, spacing: 2) {
                    Text(info.title).font(.headline)
                    Text("\(info.host) is blocked by Time Economy. Your internet is fine.")
                        .font(.caption).foregroundStyle(.secondary)
                }
            }
            if !info.message.isEmpty {
                coinText(info.message).font(.callout)
            }
            if !info.buyOptions.isEmpty {
                HStack(spacing: 6) {
                    ForEach(info.buyOptions, id: \.self) { m in
                        Button { onBuy(m) } label: { coinText("\(m) min · \(formatPoints(info.cost.points(for: Millis(m) * 60_000)))") }
                            .buttonStyle(.borderedProminent)
                            .tint(theme.spend)
                            .controlSize(.small)
                    }
                }
            }
            HStack {
                Spacer()
                Button("Leave site", action: onClose).controlSize(.small)
            }
        }
        .padding(16)
        .frame(width: 400, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 14).fill(.regularMaterial))
        .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(.separator))
    }
}
