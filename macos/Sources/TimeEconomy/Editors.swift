import SwiftUI
import TimeEconomyKit

// Editing activities, rewards, grants, schedules and unlock rules on the Mac.
// Every change is saved locally and pushed by the next sync; the newest edit wins on both devices.

/// "1.5" / "1,5" -> 1500 milli-points per minute.
private func parseRate(_ text: String) -> PointRate? {
    guard let v = Double(text.trimmingCharacters(in: .whitespaces).replacingOccurrences(of: ",", with: ".")),
          v >= 0, v <= 100 else { return nil }
    return PointRate(Int((v * 1000).rounded()))
}

private func hm(_ minute: Int) -> String { String(format: "%02d:%02d", minute / 60, minute % 60) }

/// "22:30" -> 1350.
private func parseHM(_ text: String) -> Int? {
    let parts = text.split(separator: ":").map { Int($0.trimmingCharacters(in: .whitespaces)) }
    guard parts.count == 2, let h = parts[0], let m = parts[1], (0..<24).contains(h), (0..<60).contains(m) else { return nil }
    return h * 60 + m
}

private let weekdayLetters = ["M", "T", "W", "T", "F", "S", "S"]

private struct DayPicker: View {
    @Binding var days: Set<Int>
    var body: some View {
        HStack(spacing: 4) {
            ForEach(1...7, id: \.self) { d in
                Toggle(weekdayLetters[d - 1], isOn: Binding(
                    get: { days.contains(d) },
                    set: { on in if on { days.insert(d) } else { days.remove(d) } }))
                .toggleStyle(.button)
            }
        }
    }
}

/// Which sheet is open.
private enum Editing: Identifiable {
    case activity(Activity?), reward(Reward?), grant(DailyGrant?), window(ScheduleWindow?)
    var id: String {
        switch self {
        case .activity(let a): return "a" + (a?.id ?? "new")
        case .reward(let r): return "r" + (r?.id ?? "new")
        case .grant(let g): return "g" + (g?.id ?? "new")
        case .window(let w): return "w" + (w?.id ?? "new")
        }
    }
}

struct SettingsView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.theme) private var theme
    @State private var editing: Editing?

    var body: some View {
        let c = model.config
        List {
            Section {
                ForEach(c.activities) { a in
                    row(a.name + (a.archived ? " (archived)" : ""), a.work ? "Work" : "Productive",
                        symbol: symbolFor(a.name, reward: false, work: a.work), tint: theme.earn, rate: (a.earn.milliPerMinute, true)) {
                        editing = .activity(a)
                    }
                }
                Button("Add activity") { editing = .activity(nil) }
            } header: { Text("Activities: what earns points") }

            Section {
                ForEach(c.rewards) { r in
                    let sites = r.domains.isEmpty ? (r.id == browsingRewardId ? "Unlocks all blocked sites" : "Apps only") : r.domains.sorted().joined(separator: ", ")
                    row(r.name + (r.archived ? " (archived)" : ""), sites,
                        symbol: symbolFor(r.name, reward: true), tint: theme.spend, rate: (r.cost.milliPerMinute, false)) { editing = .reward(r) }
                }
                Button("Add reward") { editing = .reward(nil) }
            } header: { Text("Rewards: what costs points") }

            Section {
                ForEach(c.grants) { g in
                    let names = g.rewardIds.compactMap { c.reward($0)?.name }.sorted().joined(separator: ", ")
                    row(g.name, "\(g.minutesPerDay) min/day for \(names.isEmpty ? "no rewards" : names)", symbol: "gift.fill", tint: theme.spend) { editing = .grant(g) }
                }
                Button("Add grant") { editing = .grant(nil) }
            } header: { Text("Daily free grants") }

            Section {
                ForEach(c.windows) { w in
                    let range = "\(hm(w.window.startMinute))–\(hm(w.window.endMinute))"
                    row(w.type == .BLACKOUT ? "Bedtime blackout" : "Focus window",
                        w.type == .BLACKOUT ? range : "\(range), max \(w.capMinutes) min of rewards",
                        symbol: w.type == .BLACKOUT ? "moon.fill" : "briefcase.fill", tint: theme.night) { editing = .window(w) }
                }
                Button("Add schedule") { editing = .window(nil) }
            } header: { Text("Schedules") }

            Section { RulesEditor(saved: c.rules) } header: { Text("Unlock rules") }

            Section { ChromeSuggestions() } header: { Text("Block suggestions from Chrome") }
        }
        .sheet(item: $editing) { e in
            switch e {
            case .activity(let a): ActivityEditor(original: a)
            case .reward(let r): RewardEditor(original: r)
            case .grant(let g): GrantEditor(original: g, rewards: c.rewards)
            case .window(let w): WindowEditor(original: w)
            }
        }
    }

    private func row(_ title: String, _ subtitle: String, symbol: String, tint: Color, rate: (Int, Bool)? = nil,
                     edit: @escaping () -> Void) -> some View {
        HStack(spacing: 10) {
            IconBadge(symbol: symbol, tint: tint)
            VStack(alignment: .leading, spacing: 1) {
                Text(title)
                Text(subtitle).font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            if let rate { RateChip(rate: rate.0, earning: rate.1) }
            Button("Edit", action: edit)
        }
    }
}

/// The sites you spent most time on in Chrome this week that aren't blocked yet.
private struct ChromeSuggestions: View {
    @EnvironmentObject var model: AppModel
    @State private var sites: [SiteUsage]?

    var body: some View {
        let c = model.config
        let blocked = c.rewards.flatMap(\.domains)
        let open = (sites ?? []).filter { s in !blocked.contains { DomainMatcher.matches(host: s.domain, domain: $0) } }
            .filter { $0.millis >= 5 * minuteMillis || $0.visits >= 20 }
            .prefix(12)
        if sites == nil {
            Button("Scan the last 7 days of Chrome history") { scan() }
            Text("Read on this Mac only. Nothing is uploaded.").font(.caption).foregroundStyle(.secondary)
        } else if open.isEmpty {
            Text(ChromeHistory.historyFiles().isEmpty ? "Chrome history wasn't found on this Mac." : "Nothing to suggest right now.")
                .foregroundStyle(.secondary)
            Button("Scan again") { scan() }
        } else {
            ForEach(Array(open), id: \.domain) { s in
                HStack {
                    VStack(alignment: .leading) {
                        Text(s.domain)
                        Text("\(formatMinutes(s.millis)) in 7 days · \(s.visits) visits").font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer()
                    Menu("Block") {
                        Button("As its own reward") { add(s.domain, to: nil) }
                        ForEach(c.rewards.filter { !$0.archived && !$0.domains.isEmpty }) { r in
                            Button("Add to \(r.name)") { add(s.domain, to: r) }
                        }
                    }
                    .fixedSize()
                }
            }
            Button("Scan again") { scan() }
        }
    }

    private func scan() {
        Task.detached {
            let found = ChromeHistory.topSites()
            await MainActor.run { sites = found }
        }
    }

    private func add(_ domain: String, to reward: Reward?) {
        if var r = reward {
            r.domains.insert(domain)
            model.store.save(reward: r)
        } else {
            model.store.save(reward: Reward(id: UUID().uuidString.lowercased(), name: domain, domains: [domain], cost: PointRate(3000)))
        }
        model.configChanged()
    }
}

// ---- sheets -----------------------------------------------------------------------------------

private struct EditorFrame<Content: View>: View {
    let title: String
    let canSave: Bool
    let onSave: () -> Void
    var onDelete: (() -> Void)?
    @ViewBuilder let content: Content
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(title).font(.headline)
            Form { content }.formStyle(.grouped)
            HStack {
                if let onDelete { Button("Delete", role: .destructive) { onDelete(); dismiss() } }
                Spacer()
                Button("Cancel") { dismiss() }.keyboardShortcut(.cancelAction)
                Button("Save") { onSave(); dismiss() }.keyboardShortcut(.defaultAction).disabled(!canSave)
            }
        }
        .padding()
        .frame(minWidth: 420)
    }
}

private struct ActivityEditor: View {
    let original: Activity?
    @EnvironmentObject var model: AppModel
    @State private var name = ""
    @State private var rate = "1"
    @State private var work = false
    @State private var archived = false

    var body: some View {
        EditorFrame(title: original == nil ? "New activity" : "Edit activity",
                    canSave: !name.trimmingCharacters(in: .whitespaces).isEmpty && parseRate(rate) != nil, onSave: save) {
            TextField("Name", text: $name)
            TextField("Points per minute", text: $rate)
            Toggle("Work (counts toward the work target, not productive time)", isOn: $work)
            if original != nil { Toggle("Archived", isOn: $archived) }
        }
        .onAppear {
            guard let a = original else { return }
            name = a.name; rate = formatRate(a.earn); work = a.work; archived = a.archived
        }
    }

    private func save() {
        guard let earn = parseRate(rate) else { return }
        model.store.save(activity: Activity(id: original?.id ?? UUID().uuidString.lowercased(),
                                            name: name.trimmingCharacters(in: .whitespaces), earn: earn, work: work, archived: archived))
        model.configChanged()
    }
}

private struct RewardEditor: View {
    let original: Reward?
    @EnvironmentObject var model: AppModel
    @State private var name = ""
    @State private var cost = "1"
    @State private var domains = ""
    @State private var hardBlock = true
    @State private var archived = false

    private var domainSet: Set<String> {
        Set(domains.split(whereSeparator: { ",\n ".contains($0) }).compactMap { DomainMatcher.host(of: String($0)) })
    }

    var body: some View {
        EditorFrame(title: original == nil ? "New reward" : "Edit reward",
                    canSave: !name.trimmingCharacters(in: .whitespaces).isEmpty && parseRate(cost) != nil, onSave: save) {
            TextField("Name", text: $name)
            TextField("Costs points per minute", text: $cost)
            TextField("Websites (comma separated, e.g. youtube.com)", text: $domains, axis: .vertical)
            Toggle("Block when out of points or at bedtime", isOn: $hardBlock)
            if original != nil { Toggle("Archived", isOn: $archived) }
            if let r = original, !r.packages.isEmpty {
                Text("Android apps: \(r.packages.sorted().joined(separator: ", ")) (edit on the phone)")
                    .font(.caption).foregroundStyle(.secondary)
            }
        }
        .onAppear {
            guard let r = original else { return }
            name = r.name; cost = formatRate(r.cost); domains = r.domains.sorted().joined(separator: ", ")
            hardBlock = r.hardBlock; archived = r.archived
        }
    }

    private func save() {
        guard let price = parseRate(cost) else { return }
        model.store.save(reward: Reward(id: original?.id ?? UUID().uuidString.lowercased(),
                                        name: name.trimmingCharacters(in: .whitespaces), packages: original?.packages ?? [],
                                        domains: domainSet, hardBlock: hardBlock, archived: archived, cost: price))
        model.configChanged()
    }
}

private struct GrantEditor: View {
    let original: DailyGrant?
    let rewards: [Reward]
    @EnvironmentObject var model: AppModel
    @State private var name = ""
    @State private var minutes = "30"
    @State private var rewardIds: Set<String> = []

    var body: some View {
        EditorFrame(title: original == nil ? "New daily grant" : "Edit daily grant",
                    canSave: !name.trimmingCharacters(in: .whitespaces).isEmpty && (Int(minutes) ?? 0) > 0 && !rewardIds.isEmpty,
                    onSave: save, onDelete: original.map { g in { model.store.deleteGrant(g.id); model.configChanged() } }) {
            TextField("Name", text: $name)
            TextField("Free minutes per day", text: $minutes)
            Section("For these rewards") {
                ForEach(rewards.filter { !$0.archived }) { r in
                    Toggle(r.name, isOn: Binding(get: { rewardIds.contains(r.id) },
                                                 set: { if $0 { rewardIds.insert(r.id) } else { rewardIds.remove(r.id) } }))
                }
            }
        }
        .onAppear {
            guard let g = original else { return }
            name = g.name; minutes = String(g.minutesPerDay); rewardIds = g.rewardIds
        }
    }

    private func save() {
        guard let m = Int(minutes), m > 0 else { return }
        model.store.save(grant: DailyGrant(id: original?.id ?? UUID().uuidString.lowercased(),
                                           name: name.trimmingCharacters(in: .whitespaces), minutesPerDay: m, rewardIds: rewardIds))
        model.configChanged()
    }
}

private struct WindowEditor: View {
    let original: ScheduleWindow?
    @EnvironmentObject var model: AppModel
    @State private var type: WindowType = .BLACKOUT
    @State private var start = "22:30"
    @State private var end = "06:30"
    @State private var days: Set<Int> = Set(1...7)
    @State private var cap = "30"

    private var valid: Bool {
        parseHM(start) != nil && parseHM(end) != nil && !days.isEmpty && (type == .BLACKOUT || (Int(cap) ?? -1) >= 0)
    }

    var body: some View {
        EditorFrame(title: original == nil ? "New schedule" : "Edit schedule", canSave: valid, onSave: save,
                    onDelete: original.map { w in { model.store.deleteWindow(w.id); model.configChanged() } }) {
            Picker("Type", selection: $type) {
                Text("Sleep blackout").tag(WindowType.BLACKOUT)
                Text("Focus window (work break cap)").tag(WindowType.FOCUS)
            }
            TextField("Starts (HH:MM)", text: $start)
            TextField("Ends (HH:MM, can be after midnight)", text: $end)
            LabeledContent("Starts on") { DayPicker(days: $days) }
            if type == .FOCUS { TextField("Max minutes of rewards", text: $cap) }
        }
        .onAppear {
            guard let w = original else { return }
            type = w.type; start = hm(w.window.startMinute); end = hm(w.window.endMinute)
            days = w.window.days; cap = String(w.capMinutes)
        }
    }

    private func save() {
        guard let s = parseHM(start), let e = parseHM(end) else { return }
        model.store.save(window: ScheduleWindow(id: original?.id ?? UUID().uuidString.lowercased(), type: type,
                                                window: TimeWindow(startMinute: s, endMinute: e, days: days),
                                                capMinutes: type == .FOCUS ? (Int(cap) ?? 0) : 0))
        model.configChanged()
    }
}

/// Inline editor for the unlock rules, with its own Save button.
private struct RulesEditor: View {
    let saved: Rules
    @EnvironmentObject var model: AppModel
    /// Hours per ISO weekday (index 0 = Mon), as typed: "6:18" or "6.3".
    @State private var weekA: [String] = Array(repeating: "", count: 7)
    @State private var weekB: [String] = Array(repeating: "", count: 7)
    @State private var alternating = false
    @State private var thisWeekIsB = false
    @State private var productive = ""
    @State private var weeklyReset = false

    private var thisMonday: Day { model.economy.mondayOf(model.economy.dayOf(.now())) }

    private func byDay(_ texts: [String]) -> [Int: Int]? {
        var out: [Int: Int] = [:]
        for (i, t) in texts.enumerated() {
            guard let m = parseHours(t) else { return nil }
            if m > 0 { out[i + 1] = m }
        }
        return out
    }

    private var parsed: Rules? {
        guard let a = byDay(weekA), let p = Int(productive), p >= 0 else { return nil }
        guard alternating else { return Rules(workMinutes: a, productiveMinutesPerDay: p, weeklyReset: weeklyReset) }
        guard let b = byDay(weekB) else { return nil }
        // Keep the saved anchor if it already gives this week the chosen letter.
        let anchor: Day = {
            if let old = saved.weekAMonday, model.economy.isWeekB(thisMonday) == thisWeekIsB { return old }
            return thisWeekIsB ? model.economy.addingDays(thisMonday, 7) : thisMonday
        }()
        return Rules(workMinutes: a, weekAMonday: anchor, workMinutesB: b, productiveMinutesPerDay: p, weeklyReset: weeklyReset)
    }

    private func total(_ texts: [String]) -> String {
        formatHours(texts.compactMap(parseHours).reduce(0, +))
    }

    var body: some View {
        Group {
            Toggle("Alternating weeks (A/B)", isOn: $alternating)
            if alternating {
                Picker("This week is", selection: $thisWeekIsB) {
                    Text("Week A").tag(false)
                    Text("Week B").tag(true)
                }
                .pickerStyle(.segmented)
            }
            Grid(alignment: .leading, horizontalSpacing: 10, verticalSpacing: 4) {
                GridRow {
                    Text("Work hours").font(.caption).foregroundStyle(.secondary)
                    Text(alternating ? "Week A" : "Every week").font(.caption).foregroundStyle(.secondary)
                    if alternating { Text("Week B").font(.caption).foregroundStyle(.secondary) }
                }
                ForEach(0..<7, id: \.self) { i in
                    GridRow {
                        Text(weekdayNames[i])
                        TextField("0", text: $weekA[i]).frame(width: 70)
                        if alternating { TextField("0", text: $weekB[i]).frame(width: 70) }
                    }
                }
                GridRow {
                    Text("Week").font(.callout.weight(.semibold))
                    Text(total(weekA)).font(.callout.weight(.semibold))
                    if alternating { Text(total(weekB)).font(.callout.weight(.semibold)) }
                }
            }
            Text("Hours as 6:18 or 6.3. Extra work counts toward later days of the same week.")
                .font(.caption).foregroundStyle(.secondary)
            TextField("Productive minutes per day", text: $productive)
            Toggle("Points expire every Monday 00:00", isOn: $weeklyReset)
            HStack {
                Text("The work break (focus windows) is always allowed.").font(.caption).foregroundStyle(.secondary)
                Spacer()
                Button("Save rules") {
                    if let r = parsed { model.store.save(rules: r); model.configChanged() }
                }
                .disabled(parsed == nil || parsed == saved)
            }
        }
        .onAppear(perform: load)
        .onChange(of: saved) { load() }
    }

    private func load() {
        weekA = (1...7).map { formatHours(saved.workMinutes[$0] ?? 0) }
        weekB = (1...7).map { formatHours(saved.workMinutesB[$0] ?? 0) }
        alternating = saved.weekAMonday != nil
        thisWeekIsB = saved.weekAMonday != nil && model.economy.isWeekB(thisMonday)
        productive = String(saved.productiveMinutesPerDay); weeklyReset = saved.weeklyReset
    }
}

private let weekdayNames = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]

/// "6:18" or "6.3" (hours) -> minutes; empty = 0.
func parseHours(_ text: String) -> Int? {
    let t = text.trimmingCharacters(in: .whitespaces)
    if t.isEmpty { return 0 }
    let parts = t.split(separator: ":", omittingEmptySubsequences: false)
    if parts.count == 2, let h = Int(parts[0]), let m = Int(parts[1]), h >= 0, (0..<60).contains(m), h <= 24 { return h * 60 + m }
    guard parts.count == 1, let h = Double(t.replacingOccurrences(of: ",", with: ".")), h >= 0, h <= 24 else { return nil }
    return Int((h * 60).rounded())
}

/// 378 -> "6:18"; 0 -> "".
func formatHours(_ minutes: Int) -> String {
    minutes <= 0 ? "" : String(format: "%d:%02d", minutes / 60, minutes % 60)
}
