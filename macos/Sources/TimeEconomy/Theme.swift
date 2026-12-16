import SwiftUI
import TimeEconomyKit

/// Colour themes, matching the phone app. Each has an earn, spend and night accent.
enum Palette: String, CaseIterable, Identifiable {
    case mint, ocean, sunset, plum, forest
    var id: String { rawValue }
    var label: String { rawValue.capitalized }

    // (light, dark) pairs as hex.
    private var hex: (earn: (UInt32, UInt32), spend: (UInt32, UInt32), night: (UInt32, UInt32)) {
        switch self {
        case .mint: return ((0x0B7A55, 0x3DDC97), (0x9A5200, 0xFFB454), (0x4F4BC9, 0xA5A2FF))
        case .ocean: return ((0x0B63B6, 0x6CB6FF), (0xB3401A, 0xFF9F7A), (0x6B45C2, 0xC3ABFF))
        case .sunset: return ((0xB93C0B, 0xFF8A5B), (0x6B45C2, 0xC3ABFF), (0x0B63B6, 0x6CB6FF))
        case .plum: return ((0x7339BD, 0xC9A2FF), (0x9A5200, 0xFFB454), (0x14708C, 0x7FD3F0))
        case .forest: return ((0x2E6B30, 0x8BD08F), (0x7A5C00, 0xE6C35C), (0x3F5866, 0xB0C4CE))
        }
    }

    var earn: Color { .adaptive(hex.earn) }
    var spend: Color { .adaptive(hex.spend) }
    var night: Color { .adaptive(hex.night) }
}

extension Color {
    init(hex: UInt32) {
        self.init(red: Double((hex >> 16) & 0xFF) / 255, green: Double((hex >> 8) & 0xFF) / 255, blue: Double(hex & 0xFF) / 255)
    }

    /// A colour that follows the system light/dark appearance.
    static func adaptive(_ pair: (UInt32, UInt32)) -> Color {
        Color(nsColor: NSColor(name: nil) { appearance in
            let dark = appearance.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua
            let h = dark ? pair.1 : pair.0
            return NSColor(red: CGFloat((h >> 16) & 0xFF) / 255, green: CGFloat((h >> 8) & 0xFF) / 255, blue: CGFloat(h & 0xFF) / 255, alpha: 1)
        })
    }
}

/// The current palette, stored in user defaults and shared by all views.
struct Theme {
    let palette: Palette
    var earn: Color { palette.earn }
    var spend: Color { palette.spend }
    var night: Color { palette.night }
}

private struct ThemeKey: EnvironmentKey {
    static let defaultValue = Theme(palette: .mint)
}

extension EnvironmentValues {
    var theme: Theme {
        get { self[ThemeKey.self] }
        set { self[ThemeKey.self] = newValue }
    }
}

/// Injects the palette chosen in Settings > Appearance.
struct Themed: ViewModifier {
    @AppStorage("palette") private var palette = Palette.mint.rawValue
    func body(content: Content) -> some View {
        content.environment(\.theme, Theme(palette: Palette(rawValue: palette) ?? .mint))
    }
}

extension View {
    func themed() -> some View { modifier(Themed()) }
}

/// SF Symbol for an activity or reward, guessed from its name (same idea as the phone).
func symbolFor(_ name: String, reward: Bool, work: Bool = false) -> String {
    if work { return "briefcase.fill" }
    let n = name.lowercased()
    func has(_ words: String...) -> Bool { words.contains { n.contains($0) } }
    if has("code", "coding", "program", "dev") { return "chevron.left.forwardslash.chevron.right" }
    if has("study", "school", "course", "learn", "exam") { return "graduationcap.fill" }
    if has("read", "book") { return "book.fill" }
    if has("work") { return "briefcase.fill" }
    if has("gym", "train", "run", "workout", "exercise", "sport") { return "figure.run" }
    if has("medit", "yoga", "stretch") { return "figure.mind.and.body" }
    if has("walk", "outside", "hike") { return "leaf.fill" }
    if has("draw", "paint", "design", "art") { return "paintbrush.fill" }
    if has("music", "guitar", "piano", "spotify") { return "music.note" }
    if has("youtube", "video", "twitch", "tiktok") { return "play.rectangle.fill" }
    if has("netflix", "movie", "film", "tv", "series") { return "film.fill" }
    if has("brows", "web", "site", "internet") { return "globe" }
    if has("game", "gaming", "steam", "play") { return "gamecontroller.fill" }
    if has("reddit", "social", "twitter", "facebook", "chat", "discord") { return "bubble.left.and.bubble.right.fill" }
    return reward ? "star.fill" : "timer"
}

/// Icon on a soft tinted square.
struct IconBadge: View {
    let symbol: String
    let tint: Color
    var size: CGFloat = 28

    var body: some View {
        Image(systemName: symbol)
            .font(.system(size: size * 0.48, weight: .semibold))
            .foregroundStyle(tint)
            .frame(width: size, height: size)
            .background(RoundedRectangle(cornerRadius: size * 0.3).fill(tint.opacity(0.14)))
    }
}

/// Points per minute as a small coin badge, like the phone.
struct RateChip: View {
    let rate: Int
    let earning: Bool
    @Environment(\.theme) private var theme

    var body: some View {
        let color = earning ? theme.earn : theme.spend
        let v = Double(rate) / 1000
        let value = v == v.rounded() ? String(Int(v)) : String(format: "%g", v)
        // Nothing to show for an activity that earns no points, like Work.
        if rate > 0 { chip(color: color, value: value) }
    }

    @ViewBuilder private func chip(color: Color, value: String) -> some View {
        HStack(spacing: 3) {
            Image(systemName: "circle.circle.fill").font(.system(size: 10)).foregroundStyle(color)
            Text((earning ? "+" : "") + value).font(.caption.weight(.semibold)).monospacedDigit().foregroundStyle(color)
            Text("/min").font(.caption2).foregroundStyle(color.opacity(0.75))
        }
        .padding(.horizontal, 6).padding(.vertical, 2)
        .background(Capsule().fill(color.opacity(0.12)))
        .accessibilityElement(children: .ignore)
        .accessibilityLabel((earning ? "Earns " : "Costs ") + "\(value) points per minute")
    }
}

/// Progress ring with a percentage or a check in the middle.
struct Ring: View {
    let fraction: Double
    let tint: Color

    var body: some View {
        let f = min(max(fraction, 0), 1)
        ZStack {
            Circle().stroke(Color.secondary.opacity(0.2), lineWidth: 5)
            Circle().trim(from: 0, to: f).stroke(tint, style: StrokeStyle(lineWidth: 5, lineCap: .round)).rotationEffect(.degrees(-90))
            if f >= 1 {
                Image(systemName: "checkmark").font(.system(size: 12, weight: .bold)).foregroundStyle(tint)
            } else {
                Text("\(Int(f * 100))%").font(.system(size: 10, weight: .semibold)).monospacedDigit()
            }
        }
        .frame(width: 40, height: 40)
    }
}

enum AppearanceMode: String, CaseIterable { case system = "System", light = "Light", dark = "Dark" }

/// Applies the Light/Dark/System choice to every window and the menu.
func applyAppearanceMode() {
    let mode = AppearanceMode(rawValue: UserDefaults.standard.string(forKey: "appearanceMode") ?? "") ?? .system
    NSApp?.appearance = switch mode {
    case .system: nil
    case .light: NSAppearance(named: .aqua)
    case .dark: NSAppearance(named: .darkAqua)
    }
}

struct AppearanceView: View {
    @AppStorage("palette") private var palette = Palette.mint.rawValue
    @AppStorage("appearanceMode") private var mode = AppearanceMode.system
    @AppStorage("menuBarStyle") private var menuBarStyle = MenuBarStyle.full

    var body: some View {
        Form {
            Section {
                Picker("Menu bar", selection: $menuBarStyle) {
                    ForEach(MenuBarStyle.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented).labelsHidden()
                LabeledContent("Open from anywhere", value: MenuBarController.hotkeyLabel)
            } header: {
                Text("Menu bar")
            }
            Section("Mode") {
                Picker("Mode", selection: $mode) {
                    ForEach(AppearanceMode.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented).labelsHidden()
                .onChange(of: mode) { applyAppearanceMode() }
            }
            Section("Colour theme") {
                ForEach(Palette.allCases) { p in
                    Button { palette = p.rawValue } label: {
                        HStack(spacing: 12) {
                            HStack(spacing: -6) {
                                ForEach([p.earn, p.spend, p.night].indices, id: \.self) { i in
                                    Circle().fill([p.earn, p.spend, p.night][i]).frame(width: 20, height: 20)
                                        .overlay(Circle().stroke(Color(nsColor: .windowBackgroundColor), lineWidth: 2))
                                }
                            }
                            Text(p.label)
                            Spacer()
                            if palette == p.rawValue { Image(systemName: "checkmark").foregroundStyle(p.earn) }
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .formStyle(.grouped)
    }
}

/// The points coin, as used in the rate chips.
let coinSymbol = "circle.circle.fill"

/// Text where every " pts" (as written by formatPoints) is drawn as the coin instead.
func coinText(_ s: String) -> Text {
    let parts = s.components(separatedBy: " pts")
    var text = Text(parts[0])
    for part in parts.dropFirst() {
        text = Text("\(text)\u{2009}\(Image(systemName: coinSymbol))\(part)")
    }
    return text
}

// ---- chosen icon and colour (same keys and colours as the phone, so both show the same) -------

/// Icon keys to pick from, in the phone's order, with the SF Symbol for each.
let iconChoices: [(key: String, symbol: String)] = [
    ("code", "chevron.left.forwardslash.chevron.right"), ("laptop", "laptopcomputer"), ("school", "graduationcap.fill"),
    ("book", "book.fill"), ("stories", "books.vertical.fill"), ("work", "briefcase.fill"),
    ("science", "flask.fill"), ("calculate", "function"), ("translate", "character.bubble.fill"),
    ("lightbulb", "lightbulb.fill"), ("psychology", "brain.head.profile"), ("edit", "pencil"),
    ("draw", "pencil.and.scribble"), ("brush", "paintbrush.fill"), ("palette", "paintpalette.fill"),
    ("music", "music.note"), ("piano", "pianokeys"), ("headphones", "headphones"),
    ("mic", "mic.fill"), ("podcast", "antenna.radiowaves.left.and.right"), ("gym", "dumbbell.fill"),
    ("yoga", "figure.mind.and.body"), ("hiking", "figure.hiking"), ("bike", "bicycle"),
    ("pool", "figure.pool.swim"), ("soccer", "soccerball"), ("basketball", "basketball.fill"),
    ("park", "tree.fill"), ("spa", "leaf.fill"), ("bed", "bed.double.fill"),
    ("food", "fork.knife"), ("coffee", "cup.and.saucer.fill"), ("kitchen", "refrigerator.fill"),
    ("cleaning", "bubbles.and.sparkles.fill"), ("laundry", "washer.fill"), ("garden", "camera.macro"),
    ("shopping", "cart.fill"), ("pets", "pawprint.fill"), ("child", "figure.and.child.holdinghands"),
    ("heart", "heart.fill"), ("home", "house.fill"), ("build", "wrench.and.screwdriver.fill"),
    ("handyman", "hammer.fill"), ("savings", "banknote.fill"), ("money", "dollarsign.circle.fill"),
    ("flight", "airplane"), ("car", "car.fill"), ("camera", "camera.fill"),
    ("video", "video.fill"), ("youtube", "play.rectangle.fill"), ("tv", "tv.fill"),
    ("live", "tv.and.mediabox.fill"), ("movie", "film.fill"), ("theater", "theatermasks.fill"),
    ("games", "gamecontroller.fill"), ("gamepad", "dpad.fill"), ("casino", "die.face.5.fill"),
    ("puzzle", "puzzlepiece.extension.fill"), ("forum", "bubble.left.and.bubble.right.fill"), ("email", "envelope.fill"),
    ("phone", "phone.fill"), ("web", "globe"), ("explore", "binoculars.fill"),
    ("news", "newspaper.fill"), ("party", "party.popper.fill"), ("trophy", "trophy.fill"),
    ("bolt", "bolt.fill"), ("fire", "flame.fill"), ("star", "star.fill"),
    ("timer", "timer"),
]

private let symbolsByKey = Dictionary(uniqueKeysWithValues: iconChoices.map { ($0.key, $0.symbol) })

/// Colours to pick from (ARGB), the phone's list.
let colorChoices: [Int64] = [
    0xFF0B7A55, 0xFF795548, 0xFF00838F, 0xFF0B63B6, 0xFF3949AB, 0xFF6B45C2,
    0xFFAD1F63, 0xFFC62E2E, 0xFFB93C0B, 0xFF9A5200, 0xFF6D6A00, 0xFF5D6670,
]

func argbColor(_ argb: Int64) -> Color {
    Color(.sRGB, red: Double((argb >> 16) & 0xFF) / 255, green: Double((argb >> 8) & 0xFF) / 255,
          blue: Double(argb & 0xFF) / 255, opacity: Double((argb >> 24) & 0xFF) / 255)
}

/// The chosen icon, or one guessed from the name.
func symbolFor(_ style: Style, _ name: String, reward: Bool, work: Bool = false) -> String {
    style.icon.flatMap { symbolsByKey[$0] } ?? symbolFor(name, reward: reward, work: work)
}

/// The chosen colour, or the theme's earn/spend colour.
func tintFor(_ style: Style, _ fallback: Color) -> Color { style.color.map(argbColor) ?? fallback }

/// Icon grid and colour row for the activity and reward editors, like the phone's.
struct StylePicker: View {
    @Binding var icon: String?
    @Binding var color: Int64?
    let defaultSymbol: String
    let defaultTint: Color

    var body: some View {
        let tint = color.map(argbColor) ?? defaultTint
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                // First swatch: the theme's own colour.
                swatch(defaultTint, selected: color == nil) { color = nil }.help("Theme colour")
                ForEach(colorChoices, id: \.self) { c in swatch(argbColor(c), selected: color == c) { color = c } }
            }
            LazyVGrid(columns: Array(repeating: GridItem(.fixed(30), spacing: 6), count: 10), alignment: .leading, spacing: 6) {
                ForEach(iconChoices, id: \.key) { choice in
                    let selected = (icon ?? "") == choice.key || (icon == nil && choice.symbol == defaultSymbol)
                    Button { icon = choice.key } label: {
                        Image(systemName: choice.symbol)
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(selected ? Color.white : tint)
                            .frame(width: 30, height: 30)
                            .background(RoundedRectangle(cornerRadius: 8).fill(selected ? tint : tint.opacity(0.12)))
                    }
                    .buttonStyle(.plain)
                    .help(choice.key)
                    .accessibilityLabel("Icon \(choice.key)")
                }
            }
        }
        .padding(.vertical, 4)
    }

    private func swatch(_ c: Color, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Circle().fill(c).frame(width: 20, height: 20)
                .overlay(Image(systemName: "checkmark").font(.system(size: 10, weight: .bold)).foregroundStyle(.white).opacity(selected ? 1 : 0))
        }
        .buttonStyle(.plain)
    }
}
