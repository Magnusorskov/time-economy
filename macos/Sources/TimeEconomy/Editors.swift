import SwiftUI
import TimeEconomyKit

// Editing activities, rewards, grants, schedules and unlock rules on the Mac.
// Every change is saved locally and pushed by the next sync; the newest edit wins on both devices.

/// Whole points per minute, 1...1000 -> milli-points (rule 17: no fractions, nothing free to buy).
private func parseWholeRate(_ text: String, min: Int = 1) -> PointRate? {
    guard let v = Int(text.trimmingCharacters(in: .whitespaces)), (min...1000).contains(v) else { return nil }
    return PointRate(v * 1000)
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
                ForEach(c.activities.filter { !$0.archived }.sorted { ($0.style.position, $0.name) < ($1.style.position, $1.name) }) { a in
                    row(a.name, a.work ? workWeek(c.rules) : a.productive ? "Productive" : "Not productive",
                        symbol: symbolFor(a.style, a.name, reward: false, work: a.work), tint: tintFor(a.style, theme.earn), rate: (a.earn.milliPerMinute, true)) {
                        editing = .activity(a)
                    }
                }
                Button("Add activity") { editing = .activity(nil) }
            } header: { Text("Activities") }

            Section {
                ForEach(c.rewards.filter { !$0.archived }.sorted { ($0.style.position, $0.name) < ($1.style.position, $1.name) }) { r in
                    let sites = r.id == browsingRewardId
                        ? (r.domains.isEmpty ? "No sites blocked yet" : r.domains.sorted().joined(separator: ", "))
                        : (r.packages.isEmpty ? "No apps" : r.packages.count == 1 ? "1 phone app" : "\(r.packages.count) phone apps")
                    row(r.name, sites,
                        symbol: symbolFor(r.style, r.name, reward: true), tint: tintFor(r.style, theme.spend), rate: (r.cost.milliPerMinute, false)) { editing = .reward(r) }
                }
                Button("Add reward") { editing = .reward(nil) }
            } header: { Text("Rewards") }

            Section {
                ForEach(c.grants) { g in
                    let names = g.rewardIds.compactMap { c.reward($0)?.name }.sorted().joined(separator: ", ")
                    row(g.name, "\(g.minutesPerDay) min/day for \(names.isEmpty ? "no rewards" : names)", symbol: "gift.fill", tint: theme.spend) { editing = .grant(g) }
                }
                Button("Add allowance") { editing = .grant(nil) }
            } header: { Text("Daily allowances") }

            Section {
                ForEach(c.windows) { w in
                    let range = "\(hm(w.window.startMinute))–\(hm(w.window.endMinute))"
                    row(w.type == .BLACKOUT ? "Sleep" : "Fixed break",
                        w.type == .BLACKOUT ? range : "\(range), max \(w.capMinutes) min of rewards",
                        symbol: w.type == .BLACKOUT ? "moon.fill" : "briefcase.fill", tint: theme.night) { editing = .window(w) }
                }
                Button("Add sleep time") { editing = .window(nil) }
            } header: { Text("Sleep") }

            Section { RulesEditor(saved: c.rules) } header: { Text("Unlock rules") }

            Section { ChromeSuggestions() } header: { Text("Block suggestions") }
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
    @State private var hiding = SuggestionHiding.load()
    @State private var showHidden = false

    var body: some View {
        let c = model.config
        let blocked = c.reward(browsingRewardId)?.domains ?? []
        let candidates = (sites ?? []).filter { s in !blocked.contains { DomainMatcher.matches(host: s.domain, domain: $0) } }
            .filter { $0.millis >= 5 * minuteMillis || $0.visits >= 20 }
        let now = Date()
        let open = candidates.filter { !hiding.isHidden($0.domain, now: now) }.prefix(12)
        let hidden = candidates.filter { hiding.isHidden($0.domain, now: now) }
        if sites == nil {
            Button("Scan Chrome history") { scan() }
        } else if open.isEmpty {
            Text(ChromeHistory.historyFiles().isEmpty ? "Chrome history not found" : "Nothing to suggest")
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
                    Button("Block") { block(s.domain) }
                    Menu {
                        Button { update { $0.snooze(s.domain) } } label: { Label("Ask again in a week", systemImage: "moon.zzz") }
                        Button { update { $0.neverSuggest(s.domain) } } label: { Label("Never suggest", systemImage: "nosign") }
                    } label: { Image(systemName: "ellipsis.circle") }
                    .menuStyle(.borderlessButton).menuIndicator(.hidden).fixedSize()
                    .help("Not now")
                }
            }
            Button("Scan again") { scan() }
        }
        if !hidden.isEmpty {
            DisclosureGroup("Hidden (\(hidden.count))", isExpanded: $showHidden) {
                ForEach(hidden, id: \.domain) { s in
                    HStack {
                        VStack(alignment: .leading) {
                            Text(s.domain)
                            Text(hiding.never.contains(s.domain) ? "Never" : "Later").font(.caption).foregroundStyle(.secondary)
                        }
                        Spacer()
                        Button("Show again") { update { $0.restore(s.domain) } }
                    }
                }
            }
        }
    }

    private func update(_ change: (inout SuggestionHiding) -> Void) {
        change(&hiding)
        hiding.save()
    }

    private func scan() {
        Task.detached {
            let found = ChromeHistory.topSites()
            await MainActor.run { sites = found }
        }
    }

    /// Adds the site to Browsing's blocked list.
    private func block(_ domain: String) {
        guard var r = model.config.reward(browsingRewardId) else { return }
        r.domains.insert(domain)
        r.hardBlock = true
        model.store.save(reward: r)
        model.configChanged()
    }
}

/// Sites hidden from Block suggestions: for good, or until a date. Local to this Mac; not synced.
struct SuggestionHiding {
    var never: Set<String>
    var snoozed: [String: Date]

    static let snoozeDays = 7
    private static let neverKey = "suggestions.never"
    private static let snoozedKey = "suggestions.snoozed"

    static func load() -> SuggestionHiding {
        let d = UserDefaults.standard
        let never = Set(d.stringArray(forKey: neverKey) ?? [])
        let raw = d.dictionary(forKey: snoozedKey) as? [String: Double] ?? [:]
        return SuggestionHiding(never: never, snoozed: raw.mapValues { Date(timeIntervalSince1970: $0) })
    }

    func isHidden(_ domain: String, now: Date) -> Bool {
        never.contains(domain) || (snoozed[domain].map { $0 > now } ?? false)
    }

    mutating func neverSuggest(_ domain: String) { never.insert(domain); snoozed[domain] = nil }
    mutating func snooze(_ domain: String) {
        snoozed[domain] = Calendar.current.date(byAdding: .day, value: Self.snoozeDays, to: Date())
    }
    mutating func restore(_ domain: String) { never.remove(domain); snoozed[domain] = nil }

    func save() {
        let now = Date()
        let d = UserDefaults.standard
        d.set(Array(never).sorted(), forKey: Self.neverKey)
        d.set(snoozed.filter { $0.value > now }.mapValues { $0.timeIntervalSince1970 }, forKey: Self.snoozedKey)
    }
}

// ---- sheets -----------------------------------------------------------------------------------

struct EditorFrame<Content: View>: View {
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
                if let onDelete {
                    Button(role: .destructive) { onDelete(); dismiss() } label: { Text("Delete").foregroundStyle(.red) }
                }
                Spacer()
                Button("Cancel") { dismiss() }.keyboardShortcut(.cancelAction)
                Button("Save") { onSave(); dismiss() }.keyboardShortcut(.defaultAction).disabled(!canSave)
            }
        }
        .padding()
        .frame(minWidth: 420)
    }
}

struct ActivityEditor: View {
    let original: Activity?
    @EnvironmentObject var model: AppModel
    @State private var name = ""
    @State private var rate = "1"
    @State private var productive = true
    @State private var icon: String?
    @State private var color: Int64?
    @Environment(\.theme) private var theme

    private var isWork: Bool { original?.work == true }

    var body: some View {
        EditorFrame(title: original == nil ? "New activity" : "Edit activity",
                    canSave: !name.trimmingCharacters(in: .whitespaces).isEmpty && parseWholeRate(rate, min: isWork ? 0 : 1) != nil, onSave: save,
                    onDelete: original == nil || isWork ? nil : { delete() }) {
            TextField("Name", text: $name)
            TextField("Earns per minute", text: $rate)
            if !isWork { Toggle("Productive", isOn: $productive) }
            Section("Icon and colour") {
                StylePicker(icon: $icon, color: $color, defaultSymbol: symbolFor(name, reward: false, work: isWork), defaultTint: theme.earn)
            }
        }
        .onAppear {
            guard let a = original else { return }
            name = a.name; rate = String((a.earn.milliPerMinute + 500) / 1000); productive = a.countsProductive
            icon = a.style.icon; color = a.style.color
        }
    }

    private func save() {
        guard let earn = parseWholeRate(rate, min: isWork ? 0 : 1) else { return }
        var a = original ?? Activity(id: UUID().uuidString.lowercased(), name: "", earn: earn,
                                     style: Style(position: model.config.activities.count))
        a.name = name.trimmingCharacters(in: .whitespaces); a.earn = earn; a.countsProductive = productive
        a.style.icon = icon; a.style.color = color
        model.store.save(activity: a)
        model.configChanged()
    }

    /// Hidden everywhere; past sessions still count.
    private func delete() {
        guard var a = original else { return }
        a.archived = true
        model.store.save(activity: a)
        model.configChanged()
    }
}

struct RewardEditor: View {
    let original: Reward?
    @EnvironmentObject var model: AppModel
    @State private var name = ""
    @State private var cost = "1"
    @State private var sites: [String] = []
    @State private var newSite = ""
    @State private var hardBlock = true
    @State private var icon: String?
    @State private var color: Int64?
    @Environment(\.theme) private var theme

    private var isBrowsing: Bool { original?.id == browsingRewardId }

    /// What's typed in the add field as a website ("old.reddit.com", "https://x.com/home" -> "x.com").
    private var newHost: String? {
        DomainMatcher.host(of: newSite.trimmingCharacters(in: .whitespaces)).flatMap { $0.contains(".") ? $0 : nil }
    }

    private func addSite() {
        guard let h = newHost else { return }
        if !sites.contains(h) { sites.append(h); sites.sort() }
        newSite = ""
    }

    var body: some View {
        EditorFrame(title: original == nil ? "New reward" : "Edit reward",
                    canSave: !name.trimmingCharacters(in: .whitespaces).isEmpty && parseWholeRate(cost) != nil, onSave: save,
                    onDelete: original == nil || isBrowsing ? nil : { delete() }) {
            TextField("Name", text: $name)
            TextField("Cost per minute", text: $cost)
            if isBrowsing {
                Section {
                    ForEach(sites, id: \.self) { site in
                        HStack {
                            Text(site)
                            Spacer()
                            Button { sites.removeAll { $0 == site } } label: { Image(systemName: "minus.circle.fill") }
                                .buttonStyle(.borderless).foregroundStyle(.secondary)
                                .help("Stop blocking \(site)")
                        }
                    }
                    HStack {
                        // labelsHidden: in a grouped Form the title would take the row and leave no room to type.
                        TextField("Website", text: $newSite, prompt: Text("Add a website, e.g. old.reddit.com"))
                            .labelsHidden()
                            .textFieldStyle(.roundedBorder)
                            .onSubmit(addSite)
                        Button("Add", action: addSite).disabled(newHost == nil)
                    }
                    if let whole = newHost.flatMap(parentSite), !sites.contains(whole) {
                        // old.reddit.com typed: reddit.com covers it and every other subdomain.
                        Button("Block all of \(whole)") { sites.append(whole); sites.sort(); newSite = "" }
                    }
                } header: {
                    Text("Blocked websites")
                }
            } else {
                Toggle("Block", isOn: $hardBlock)
            }
            Section("Icon and colour") {
                StylePicker(icon: $icon, color: $color, defaultSymbol: symbolFor(name, reward: true), defaultTint: theme.spend)
            }
            if let r = original, !r.packages.isEmpty {
                Text("Android apps: \(r.packages.sorted().joined(separator: ", ")) (edit on the phone)")
                    .font(.caption).foregroundStyle(.secondary)
            }
        }
        .onAppear {
            guard let r = original else { return }
            name = r.name; cost = String(max(1, (r.cost.milliPerMinute + 500) / 1000)); sites = r.domains.sorted()
            hardBlock = r.hardBlock
            icon = r.style.icon; color = r.style.color
        }
    }

    private func save() {
        guard let price = parseWholeRate(cost) else { return }
        var r = original ?? Reward(id: UUID().uuidString.lowercased(), name: "", cost: price,
                                   style: Style(position: model.config.rewards.count))
        r.name = name.trimmingCharacters(in: .whitespaces); r.cost = price
        if isBrowsing { addSite() } // a site typed but not added yet still counts
        r.domains = isBrowsing ? Set(sites) : []
        r.hardBlock = hardBlock || isBrowsing
        r.style.icon = icon; r.style.color = color
        model.store.save(reward: r)
        model.configChanged()
    }

    /// Hidden everywhere; past sessions still count.
    private func delete() {
        guard var r = original, !isBrowsing else { return }
        r.archived = true
        model.store.save(reward: r)
        model.configChanged()
    }
}

struct GrantEditor: View {
    let original: DailyGrant?
    let rewards: [Reward]
    @EnvironmentObject var model: AppModel
    @State private var name = ""
    @State private var minutes = "30"
    @State private var rewardIds: Set<String> = []

    var body: some View {
        EditorFrame(title: original == nil ? "New daily allowance" : "Edit daily allowance",
                    canSave: !name.trimmingCharacters(in: .whitespaces).isEmpty && (Int(minutes) ?? 0) > 0 && !rewardIds.isEmpty,
                    onSave: save, onDelete: original.map { g in { model.store.deleteGrant(g.id); model.configChanged() } }) {
            TextField("Name", text: $name)
            TextField("Minutes per day", text: $minutes)
            Section("Rewards that can use it") {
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

struct WindowEditor: View {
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
        EditorFrame(title: original == nil ? "New sleep time" : original?.type == .FOCUS ? "Fixed break" : "Sleep", canSave: valid, onSave: save,
                    onDelete: original.map { w in { model.store.deleteWindow(w.id); model.configChanged() } }) {
            // New schedules are sleep only, as on the phone: the work break is a button now
            // (Unlock rules). Older fixed break windows can still be edited or deleted.
            if original?.type == .FOCUS {
                Picker("Type", selection: $type) {
                    Text("Sleep").tag(WindowType.BLACKOUT)
                    Text("Fixed break").tag(WindowType.FOCUS)
                }
            }
            DatePicker(type == .BLACKOUT ? "Bedtime" : "Starts", selection: timeBinding($start), displayedComponents: .hourAndMinute)
            DatePicker(type == .BLACKOUT ? "Wake up" : "Ends", selection: timeBinding($end), displayedComponents: .hourAndMinute)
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
struct RulesEditor: View {
    let saved: Rules
    @EnvironmentObject var model: AppModel
    /// Hours per ISO weekday (index 0 = Mon), as typed: "6:18" or "6.3".
    @State private var weekA: [String] = Array(repeating: "", count: 7)
    @State private var weekB: [String] = Array(repeating: "", count: 7)
    @State private var alternating = false
    @State private var thisWeekIsB = false
    @State private var productive = ""
    @State private var weeklyReset = false
    @State private var breakLength = ""
    /// Each rule's switch; off saves it as 0 and hides its fields.
    @State private var workOn = true
    @State private var productiveOn = true
    @State private var breakOn = true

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
        // Start from the saved rules so settings not edited here (prepaid, ...) are kept.
        var rules = saved
        rules.weeklyReset = weeklyReset
        if productiveOn {
            guard let p = Int(productive), (1...1440).contains(p) else { return nil }
            rules.productiveMinutesPerDay = p
        } else { rules.productiveMinutesPerDay = 0 }
        if breakOn && workOn {
            guard let b = Int(breakLength), (1...240).contains(b) else { return nil }
            rules.breakMinutes = b
        } else { rules.breakMinutes = 0 }
        guard workOn else {
            rules.workMinutes = [:]; rules.workMinutesB = [:]; rules.weekAMonday = nil
            return rules
        }
        guard let a = byDay(weekA) else { return nil }
        rules.workMinutes = a
        guard alternating else { rules.weekAMonday = nil; return rules }
        guard let b = byDay(weekB) else { return nil }
        // Keep the saved anchor if it already gives this week the chosen letter.
        rules.weekAMonday = {
            if let old = saved.weekAMonday, model.economy.isWeekB(thisMonday) == thisWeekIsB { return old }
            return thisWeekIsB ? model.economy.addingDays(thisMonday, 7) : thisMonday
        }()
        rules.workMinutesB = b
        return rules
    }

    private func total(_ texts: [String]) -> String {
        formatHours(texts.compactMap(parseHours).reduce(0, +))
    }

    var body: some View {
        Group {
            Toggle("Work hours", isOn: $workOn).font(.headline)
                .onChange(of: workOn) {
                    // Switching Work on with no hours typed starts from 7:30 Monday to Friday.
                    if workOn, weekA.allSatisfy({ (parseHours($0) ?? 0) == 0 }) {
                        weekA = (0..<7).map { $0 < 5 ? formatHours(450) : "" }
                        weekB = weekA
                    }
                }
            if workOn { workFields }
            Toggle("Productive time", isOn: $productiveOn).font(.headline)
            if productiveOn { minutesField("Minutes per day", $productive) }
            Toggle("Reset points every Monday", isOn: $weeklyReset)
            HStack {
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

    @ViewBuilder private var workFields: some View {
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
                    Text("")
                    Text(alternating ? "Week A" : "Every week").font(.caption).foregroundStyle(.secondary)
                    if alternating { Text("Week B").font(.caption).foregroundStyle(.secondary) }
                }
                ForEach(0..<7, id: \.self) { i in
                    GridRow {
                        Text(weekdayNames[i])
                        HoursStepper(text: $weekA[i])
                        if alternating { HoursStepper(text: $weekB[i]) }
                    }
                }
                GridRow {
                    Text("Week").font(.callout.weight(.semibold))
                    Text(total(weekA)).font(.callout.weight(.semibold))
                    if alternating { Text(total(weekB)).font(.callout.weight(.semibold)) }
                }
            }
            Toggle("Work break", isOn: $breakOn)
            if breakOn { minutesField("Break length", $breakLength) }
        }
    }

    private func load() {
        weekA = (1...7).map { formatHours(saved.workMinutes[$0] ?? 0) }
        weekB = (1...7).map { formatHours(saved.workMinutesB[$0] ?? 0) }
        alternating = saved.weekAMonday != nil
        thisWeekIsB = saved.weekAMonday != nil && model.economy.isWeekB(thisMonday)
        weeklyReset = saved.weeklyReset
        workOn = saved.workMinutesInWeek(weekB: false) + saved.workMinutesInWeek(weekB: true) > 0
        productiveOn = saved.productiveMinutesPerDay > 0
        productive = String(saved.productiveMinutesPerDay > 0 ? saved.productiveMinutesPerDay : 30)
        breakOn = saved.breakMinutes > 0
        breakLength = String(saved.breakMinutes > 0 ? saved.breakMinutes : 30)
    }
}

/// "37h 30m a week" for the Work row.
func workWeek(_ rules: Rules) -> String {
    let m = rules.workMinutesInWeek(weekB: false)
    return m > 0 ? "\(formatMinutes(Millis(m) * 60_000)) a week" : "No work hours set"
}

private let weekdayNames = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]

func parseHours(_ text: String) -> Int? { Hours.parse(text) }

func formatHours(_ minutes: Int) -> String { Hours.format(minutes) }

/// For a subdomain like old.reddit.com, the whole site (reddit.com), which blocks every subdomain.
/// Two-part endings such as co.uk keep three labels. Nil when it's already the whole site.
func parentSite(_ host: String) -> String? {
    let labels = host.split(separator: ".").map(String.init)
    let twoPart = labels.count >= 3 && ["co", "com", "org", "net", "ac", "gov"].contains(labels[labels.count - 2]) && labels.last!.count == 2
    let keep = twoPart ? 3 : 2
    return labels.count > keep ? labels.suffix(keep).joined(separator: ".") : nil
}

/// An "HH:MM" text as a Date today, for DatePicker; picking writes "HH:MM" back.
func timeBinding(_ text: Binding<String>) -> Binding<Date> {
    Binding(
        get: {
            let m = parseHM(text.wrappedValue) ?? 0
            return Calendar.current.date(bySettingHour: m / 60, minute: m % 60, second: 0, of: Date()) ?? Date()
        },
        set: { d in
            let c = Calendar.current.dateComponents([.hour, .minute], from: d)
            text.wrappedValue = hm((c.hour ?? 0) * 60 + (c.minute ?? 0))
        }
    )
}

/// Work hours for one day: hours and minutes steppers in 15-minute steps.
struct HoursStepper: View {
    @Binding var text: String
    var body: some View {
        let m = parseHours(text) ?? 0
        Stepper(value: Binding(get: { m }, set: { text = formatHours(max(0, min(24 * 60, $0))) }), in: 0...(24 * 60), step: 15) {
            Text(m == 0 ? "–" : formatHours(m)).monospacedDigit().frame(width: 44, alignment: .trailing)
                .foregroundStyle(parseHours(text) == nil ? .red : .primary)
        }
        .fixedSize()
    }
}

/// A labelled minutes field: in a List the TextField's own title is only a placeholder, so a
/// filled-in value would show without saying what it is.
func minutesField(_ title: String, _ text: Binding<String>) -> some View {
    LabeledContent(title) {
        HStack(spacing: 4) {
            TextField("0", text: text).frame(width: 60).multilineTextAlignment(.trailing)
            Text("min").foregroundStyle(.secondary)
        }
    }
}
