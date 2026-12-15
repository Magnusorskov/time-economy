import SwiftUI
import TimeEconomyKit

/// The popover under the menu bar item, in the "Soft hero" layout: points and the running
/// session on a tinted header, unlock rings, then earn and spend rows.
struct MenuContent: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var sync: SyncEngine
    @Environment(\.theme) private var theme

    var body: some View {
        let snap = model.snapshot
        let economy = model.economy
        VStack(alignment: .leading, spacing: 0) {
            // Hero
            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    Text("TODAY").font(.caption2.weight(.semibold)).kerning(0.8).foregroundStyle(theme.earn)
                    Spacer()
                    if sync.running { ProgressView().controlSize(.mini) }
                }
                // Centred, not on the baseline: the coin sat low next to the big digits.
                HStack(alignment: .center, spacing: 6) {
                    Text(formatPoints(snap.points).replacingOccurrences(of: " pts", with: ""))
                        .font(.system(size: 40, weight: .bold, design: .rounded)).monospacedDigit().foregroundStyle(theme.earn)
                    Image(systemName: coinSymbol).font(.system(size: 22)).foregroundStyle(theme.earn)
                        .accessibilityLabel("points")
                }
                Text([model.config.rules.weeklyReset ? "Resets Monday" : nil,
                      snap.blackout.map { "Sleep until \(formatTime($0.end))" }].compactMap { $0 }.joined(separator: " · "))
                    .font(.caption).foregroundStyle(.secondary)
                if let active = snap.active { ActiveRow(active: active, now: snap.now).padding(.top, 8) }
            }
            .padding(14)
            .background(UnevenRoundedRectangle(bottomLeadingRadius: 16, bottomTrailingRadius: 16).fill(theme.earn.opacity(0.12)))

            VStack(alignment: .leading, spacing: 10) {
                UnlockRings(unlock: snap.unlock)
                // The daily work break (rule 20), as on the phone.
                if let b = snap.onBreak, snap.blackout == nil {
                    HStack {
                        Label("On break until \(formatTime(b.end))", systemImage: "cup.and.saucer.fill")
                            .foregroundStyle(theme.night)
                        Spacer()
                        Button("End") { model.endBreak() }.controlSize(.small)
                    }
                    .font(.callout)
                } else if model.breakOffer > 0 {
                    Button { model.startBreak() } label: {
                        Label("Start \(model.breakOffer) min break", systemImage: "cup.and.saucer.fill")
                    }
                    .controlSize(.small)
                    .focusEffectDisabled()
                }
                ForEach(snap.focus, id: \.focus.id) { f in
                    Label("Break until \(formatTime(f.occurrence.end)) · \(formatMinutes(f.remainingMillis)) left",
                          systemImage: "briefcase").font(.caption).foregroundStyle(theme.night)
                }
                if let msg = model.message {
                    HStack {
                        Text(msg).font(.callout)
                        Spacer()
                        Button("OK") { model.message = nil }
                    }
                }

                SectionLabel("Earn")
                // With no work hours set (the Work rule switched off), Work isn't shown.
                let noWork = model.config.rules.workMinutesInWeek(weekB: false) + model.config.rules.workMinutesInWeek(weekB: true) == 0
                // The running activity is in the card at the top, so it isn't listed again.
                let runningId = snap.active.flatMap { $0.session.kind == .ACTIVITY ? $0.session.targetId : nil }
                ForEach(model.config.activities.filter { !$0.archived && !($0.work && noWork) && $0.id != runningId }) { a in
                    Row(symbol: symbolFor(a.style, a.name, reward: false, work: a.work), tint: tintFor(a.style, theme.earn), title: a.name,
                        subtitle: a.work ? workLeft(snap.unlock) : todayMinutes(a.id, snap), rate: a.earn.milliPerMinute, earning: true,
                        enabled: true) { model.startActivity(a.id) }
                }
                if model.config.activities.isEmpty {
                    Text("Sign in to sync with your phone.").font(.callout).foregroundStyle(.secondary)
                }

                SectionLabel("Spend")
                // Websites are unlocked all at once with Browsing, so per-site rewards aren't started here.
                // Time is bought upfront. Browsing is used automatically while a blocked site is in front;
                // other rewards (e.g. Reading) can't be seen on the Mac, so they get a play button, but only
                // once there is time to use.
                ForEach(model.config.rewards.filter { !$0.archived && ($0.domains.isEmpty || $0.id == browsingRewardId) }) { r in
                    let left = model.timeLeft(r.id)
                    let options = model.buyOptions(r.id)
                    let isBrowsing = r.id == browsingRewardId
                    // Time that the unlock rules still hold back (e.g. a daily allowance before work is done).
                    let waiting = left > 0 && economy.spendable(r.id, snap) == 0 && !snap.unlock.unlocked && snap.onBreak == nil && snap.blackout == nil
                    let subtitle = waiting ? "\(formatMinutes(left)) · after unlock"
                        : left > 0 ? "\(formatMinutes(left)) left" + (isBrowsing ? " · all sites" : "")
                        : snap.blackout != nil ? "Sleep" : options.isEmpty ? "Locked" : "Buy time"
                    Row(symbol: symbolFor(r.style, r.name, reward: true), tint: tintFor(r.style, theme.spend), title: r.name, subtitle: subtitle,
                        rate: r.cost.milliPerMinute, earning: false, enabled: left > 0 && economy.spendable(r.id, snap) > 0,
                        showPlay: !isBrowsing && left > 0, buyOptions: options, cost: r.cost,
                        onBuy: { model.buy(r.id, minutes: $0) }) { model.startReward(r.id) }
                }

                if !noWork, model.config.activities.contains(where: { $0.work && !$0.archived }) {
                    Button("Forgot to start Work? Add earlier work…") {
                        model.showLogWork = true
                        AppWindows.openMain()
                    }
                    .buttonStyle(.link).font(.callout)
                }

                Divider().padding(.top, 2)
                HStack {
                    Button("Open Time Economy") { AppWindows.openMain() }
                    Spacer()
                    Button("Quit") { NSApp.terminate(nil) }
                }
            }
            .padding(14)
        }
        .frame(width: 320)
    }
}

private struct SectionLabel: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View {
        Text(text.uppercased()).font(.caption2.weight(.semibold)).kerning(0.8).foregroundStyle(.secondary).padding(.top, 4)
    }
}

/// One activity or reward: badge, name, detail, rate and a play button.
private struct Row: View {
    let symbol: String
    let tint: Color
    let title: String
    let subtitle: String
    let rate: Int
    let earning: Bool
    let enabled: Bool
    var showPlay = true
    /// Minutes that can be bought now (spend rows only).
    var buyOptions: [Int] = []
    var cost: PointRate = .one
    var onBuy: ((Int) -> Void)? = nil
    let start: () -> Void

    var body: some View {
        HStack(spacing: 10) {
            IconBadge(symbol: symbol, tint: tint)
            VStack(alignment: .leading, spacing: 1) {
                Text(title).font(.callout.weight(.medium)).lineLimit(1).truncationMode(.tail)
                Text(subtitle).font(.caption).foregroundStyle(.secondary)
            }
            Spacer()
            RateChip(rate: rate, earning: earning)
            if let onBuy, !buyOptions.isEmpty {
                Menu {
                    ForEach(buyOptions, id: \.self) { m in
                        Button { onBuy(m) } label: { coinText("\(m) min · \(formatPoints(cost.points(for: Millis(m) * 60_000)))") }
                    }
                } label: {
                    Text("Buy").font(.caption.weight(.semibold))
                }
                .menuStyle(.borderlessButton)
                .menuIndicator(.hidden)
                .focusEffectDisabled()
                .fixedSize()
                .padding(.horizontal, 8).padding(.vertical, 3)
                .background(Capsule().fill(tint.opacity(0.15)))
                .accessibilityLabel("Buy \(title) time")
            }
            if showPlay {
                Button(action: start) {
                    Image(systemName: "play.fill").font(.system(size: 10)).foregroundStyle(.white)
                        .frame(width: 24, height: 24).background(Circle().fill(enabled ? tint : Color.secondary.opacity(0.4)))
                }
                .buttonStyle(.plain)
                // No keyboard focus ring: the menu opens with focus on the first button otherwise.
                .focusEffectDisabled()
                .disabled(!enabled)
                .accessibilityLabel("Start \(title)")
            }
        }
        .opacity(enabled || !buyOptions.isEmpty ? 1 : 0.55)
    }
}

private struct UnlockRings: View {
    let unlock: UnlockStatus
    @Environment(\.theme) private var theme

    var body: some View {
        let showWork = unlock.workDay
        let showProductive = unlock.productiveNeededMillis > 0
        if showWork || showProductive {
            HStack(spacing: 12) {
                if showWork {
                    item("Work",
                         unlock.coveredByEarlierWork ? "Covered" : unlock.workMet ? "Done" : "\(formatMinutes(unlock.workLeftMillis)) left",
                         unlock.workMet ? 1 : Double(unlock.workMillis) / Double(unlock.workNeededMillis))
                }
                if showProductive {
                    item("Productive",
                         unlock.productiveMet ? "Done" : "\(formatMinutes(unlock.productiveLeftMillis)) left",
                         Double(unlock.productiveMillis) / Double(unlock.productiveNeededMillis))
                }
            }
        }
    }

    private func item(_ label: String, _ detail: String, _ fraction: Double) -> some View {
        HStack(spacing: 8) {
            Ring(fraction: fraction, tint: theme.earn)
            VStack(alignment: .leading, spacing: 1) {
                Text(label).font(.callout.weight(.medium))
                Text(detail).font(.caption).foregroundStyle(.secondary)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct ActiveRow: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.theme) private var theme
    let active: ActiveStatus
    let now: Millis

    var body: some View {
        let isReward = active.session.kind == .REWARD
        let name = isReward ? model.config.reward(active.session.targetId)?.name : model.config.activity(active.session.targetId)?.name
        let tint = isReward ? theme.spend : theme.earn
        HStack(spacing: 10) {
            Circle().fill(tint).frame(width: 8, height: 8)
            VStack(alignment: .leading, spacing: 1) {
                coinText(isReward ? "\(name ?? "Session") · spending"
                         : active.soFar.earnedPoints == 0 && model.config.activity(active.session.targetId)?.earn.milliPerMinute == 0
                            ? (name ?? "Session") // Work earns nothing: no "+0".
                            : "\(name ?? "Session") · +\(formatPoints(active.soFar.earnedPoints))")
                    .font(.caption).foregroundStyle(.secondary)
                if let stop = active.mustStopAt {
                    Text("\(formatClock(stop - now)) left").font(.title3.weight(.semibold)).monospacedDigit()
                } else {
                    // Running time only: a pause freezes the clock.
                    HStack(alignment: .firstTextBaseline, spacing: 6) {
                        Text(formatClock(active.session.activeMillis(now))).font(.title3.weight(.semibold)).monospacedDigit()
                        if active.session.paused { Text("Paused").font(.caption.weight(.semibold)).foregroundStyle(.secondary) }
                    }
                }
            }
            Spacer()
            if !isReward {
                let paused = active.session.paused
                Button { paused ? model.resume() : model.pause() } label: {
                    Image(systemName: paused ? "play.fill" : "pause.fill").font(.callout.weight(.semibold)).foregroundStyle(tint)
                        .frame(width: 30, height: 26).background(Capsule().fill(tint.opacity(0.18)))
                }
                .buttonStyle(.plain)
                .help(paused ? "Resume" : "Pause")
            }
            Button { model.stop() } label: {
                Label("Stop", systemImage: "stop.fill").font(.callout.weight(.semibold)).foregroundStyle(.white)
                    .padding(.horizontal, 10).padding(.vertical, 5).background(Capsule().fill(tint))
            }
            .buttonStyle(.plain)
        }
        .padding(10)
        .background(RoundedRectangle(cornerRadius: 12).fill(Color(nsColor: .controlBackgroundColor)))
    }
}

struct MainWindow: View {
    @EnvironmentObject var model: AppModel

    var body: some View {
        TabView {
            HistoryView().tabItem { Label("History", systemImage: "clock") }
            SettingsView().tabItem { Label("Settings", systemImage: "slider.horizontal.3") }
            BlockingView().tabItem { Label("Website blocking", systemImage: "hand.raised") }
            AccountView().tabItem { Label("Account & sync", systemImage: "icloud") }
            AppearanceView().tabItem { Label("Appearance", systemImage: "paintpalette") }
        }
        .padding()
        .sheet(isPresented: $model.showLogWork) { LogWorkSheet().environmentObject(model) }
    }
}

/// "25m today" for an activity (finished sessions plus the running one); blank under a minute.
func todayMinutes(_ id: String, _ snap: Snapshot) -> String {
    var ms = snap.settlements.filter { $0.day == snap.today && ($0.session.kind == .ACTIVITY || $0.session.kind == .LOGGED_WORK) && $0.session.targetId == id }
        .reduce(Millis(0)) { $0 + $1.durationMillis }
    if let a = snap.active, a.session.kind == .ACTIVITY, a.session.targetId == id { ms += a.session.activeMillis(snap.now) }
    return ms >= 60_000 ? "\(formatMinutes(ms)) today" : ""
}

/// One line in History: a settled session or a work break.
struct HistoryRow: Identifiable {
    let id: String
    let start: Millis
    let title: String
    let subtitle: String
    let amount: String
    let symbol: String
    enum Tone { case earn, spend, night }
    let tone: Tone
    /// The activity's or reward's chosen colour for the icon, if any.
    var iconTint: Color? = nil
    let earned: Millis
    let spent: Millis
    let kind: SessionKind
}

enum HistoryFilter: String, CaseIterable { case all = "All", earned = "Earned", bought = "Bought", used = "Used" }

struct HistoryView: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.theme) private var theme
    @AppStorage("historyFilter") private var filter = HistoryFilter.all
    @State private var confirmDelete: HistoryRow?
    /// Deleted a moment ago: hidden, and really deleted once Undo goes away (as on the phone).
    @State private var undoDelete: HistoryRow?

    private func commitDelete() {
        guard let r = undoDelete else { return }
        undoDelete = nil
        model.deleteSession(r.id)
    }

    private func delete(_ r: HistoryRow) {
        commitDelete()
        undoDelete = r
        Task {
            try? await Task.sleep(nanoseconds: 8_000_000_000)
            if undoDelete?.id == r.id { commitDelete() }
        }
    }

    private func rows() -> [Day: [HistoryRow]] {
        let config = model.config
        var out: [Day: [HistoryRow]] = [:]
        for s in model.snapshot.settlements {
            let kind = s.session.kind
            // A purchase that got 0 minutes never happened as far as the user is concerned.
            if kind == .PURCHASE && s.purchasedMillis == 0 { continue }
            // A glance at a reward (under a minute, no points) is noise.
            if kind == .REWARD && s.durationMillis < 60_000 && s.spentPoints == 0 { continue }
            let isActivity = kind == .ACTIVITY || kind == .LOGGED_WORK
            let isPurchase = kind == .PURCHASE
            // Unused bought time handed back when sleep started.
            let isRefund = isPurchase && s.purchasedMillis < 0
            let rewardName = config.reward(s.session.targetId)?.name
            let name = isActivity ? config.activity(s.session.targetId)?.name
                : isRefund ? rewardName.map { "Refund \($0)" }
                : isPurchase ? rewardName.map { "Bought \($0)" } : rewardName
            let activity = isActivity ? config.activity(s.session.targetId) : nil
            let reward = isActivity ? nil : config.reward(s.session.targetId)
            let symbol = isRefund ? "arrow.uturn.backward"
                : isPurchase ? "bag.fill"
                : isActivity ? symbolFor(activity?.style ?? Style(), name ?? "", reward: false, work: activity?.work == true)
                : symbolFor(reward?.style ?? Style(), rewardName ?? "", reward: true)
            let style = isPurchase ? nil : (activity?.style ?? reward?.style)
            let subtitle = isRefund ? "\(formatTime(s.session.start)) · \(formatMinutes(-s.purchasedMillis)) unused at sleep"
                : isPurchase ? "\(formatTime(s.session.start)) · \(formatMinutes(s.purchasedMillis))"
                : "\(formatTime(s.session.start))–\(formatTime(s.effectiveEnd)) (\(formatMinutes(s.durationMillis)))"
            let amount = isActivity && s.earnedPoints == 0 ? formatMinutes(s.durationMillis)
                : isActivity || isRefund ? "+\(formatPoints(s.earnedPoints))"
                : isPurchase || s.spentPoints > 0 ? "-\(formatPoints(s.spentPoints))" : formatMinutes(s.durationMillis)
            out[s.day, default: []].append(HistoryRow(
                id: s.session.id, start: s.session.start, title: name ?? "Deleted", subtitle: subtitle, amount: amount,
                symbol: symbol, tone: isActivity || isRefund ? .earn : .spend,
                iconTint: style?.color.map(argbColor), earned: s.earnedPoints, spent: s.spentPoints, kind: kind))
        }
        for b in model.snapshot.breaks where b.start <= model.snapshot.now {
            out[model.economy.dayOf(b.start), default: []].append(HistoryRow(
                id: "break-\(b.start)", start: b.start, title: "Break",
                subtitle: "\(formatTime(b.start))–\(formatTime(b.end))", amount: formatMinutes(b.end - b.start),
                symbol: "cup.and.saucer.fill", tone: .night, earned: 0, spent: 0, kind: .BREAK))
        }
        return out
    }

    private func color(_ tone: HistoryRow.Tone) -> Color {
        switch tone {
        case .earn: return theme.earn
        case .spend: return theme.spend
        case .night: return theme.night
        }
    }

    private func keeps(_ r: HistoryRow) -> Bool {
        switch filter {
        case .all: return true
        case .earned: return r.tone == .earn
        case .bought: return r.kind == .PURCHASE && r.tone == .spend
        case .used: return r.kind == .REWARD
        }
    }

    var body: some View {
        let days = rows().mapValues { $0.filter { keeps($0) && $0.id != undoDelete?.id } }.filter { !$0.value.isEmpty }.sorted { $0.key > $1.key }
        List {
            HStack {
                Picker("Show", selection: $filter) {
                    ForEach(HistoryFilter.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                }
                .pickerStyle(.segmented).labelsHidden()
                Button("Add forgotten work…") { model.showLogWork = true }
            }
            if days.isEmpty { Text("No finished sessions yet.").foregroundStyle(.secondary) }
            ForEach(days, id: \.key) { day, list in
                Section {
                    ForEach(list.sorted { $0.start > $1.start }) { r in
                        HStack(spacing: 10) {
                            IconBadge(symbol: r.symbol, tint: r.iconTint ?? color(r.tone))
                            VStack(alignment: .leading) {
                                Text(r.title)
                                Text(r.subtitle).font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            coinText(r.amount).monospacedDigit().fontWeight(.medium).foregroundStyle(color(r.tone))
                            // Only earning can be deleted: deleting spending would hand the points back.
                            if r.kind == .ACTIVITY || r.kind == .LOGGED_WORK {
                                Button { confirmDelete = r } label: { Image(systemName: "trash") }
                                    .buttonStyle(.borderless).foregroundStyle(.secondary)
                                    .help("Delete this session")
                            }
                        }
                        .contextMenu {
                            if r.kind == .ACTIVITY || r.kind == .LOGGED_WORK { Button("Delete…", role: .destructive) { confirmDelete = r } }
                        }
                    }
                } header: {
                    coinText("\(dayTitle(day)) · +\(formatPoints(list.reduce(0) { $0 + $1.earned })) / -\(formatPoints(list.reduce(0) { $0 + $1.spent }))")
                }
            }
        }
        .confirmationDialog("Delete this session?", isPresented: Binding(get: { confirmDelete != nil }, set: { if !$0 { confirmDelete = nil } }),
                            titleVisibility: .visible, presenting: confirmDelete) { r in
            Button("Delete", role: .destructive) { delete(r) }
            Button("Cancel", role: .cancel) {}
        } message: { r in
            Text("\(r.title) · \(r.subtitle). Its points are taken back.")
        }
        .safeAreaInset(edge: .bottom) {
            if let r = undoDelete {
                HStack {
                    Text("Deleted \(r.title)")
                    Spacer()
                    Button("Undo") { undoDelete = nil }
                }
                .padding(10)
                .background(RoundedRectangle(cornerRadius: 10).fill(.regularMaterial))
                .padding(10)
            }
        }
        .onDisappear(perform: commitDelete)
    }
}

struct AccountView: View {
    @EnvironmentObject var sync: SyncEngine
    @EnvironmentObject var model: AppModel
    @State private var email = ""
    @State private var password = ""
    @State private var showPassword = false
    @State private var busy = false
    @State private var error: String?
    @State private var newPassword = ""
    @State private var passwordNote: String?

    var body: some View {
        Form {
            if let signedIn = sync.email {
                Text("Signed in as \(signedIn)")
                if let last = model.store.data.lastSyncedAt {
                    Text("Last synced: \(last.date.formatted(date: .abbreviated, time: .standard))")
                }
                if let e = sync.lastError { Text("Last error: \(e)").foregroundStyle(.red) }
                HStack {
                    Button("Sync now") { Task { await sync.syncNow() } }.disabled(sync.running)
                    Button("Sign out") { Task { await sync.signOut() } }
                }
                Section("Change password") {
                    SecureField("New password (at least 6 characters)", text: $newPassword)
                    if let passwordNote { Text(passwordNote).foregroundStyle(.secondary) }
                    Button("Set new password") { changePassword() }
                        .disabled(busy || newPassword.count < 6)
                }
            } else {
                TextField("Email", text: $email)
                HStack {
                    if showPassword {
                        TextField("Password", text: $password)
                    } else {
                        SecureField("Password", text: $password)
                    }
                    Button { showPassword.toggle() } label: { Image(systemName: showPassword ? "eye.slash" : "eye") }
                        .buttonStyle(.borderless)
                        .help(showPassword ? "Hide password" : "Show password")
                }
                if let error { Text(error).foregroundStyle(.red) }
                HStack {
                    Button("Sign in") { submit(create: false) }.keyboardShortcut(.defaultAction)
                    Button("Create account") { submit(create: true) }
                }
                .disabled(busy || !email.contains("@") || password.count < 6)
            }
        }
        .formStyle(.grouped)
    }

    private func changePassword() {
        busy = true
        passwordNote = nil
        let password = newPassword
        Task {
            do {
                try await sync.changePassword(password)
                newPassword = ""
                passwordNote = "Password changed. Use it to sign in on your phone."
            } catch {
                passwordNote = "Couldn't change it: \(error.localizedDescription)"
            }
            busy = false
        }
    }

    private func submit(create: Bool) {
        busy = true
        error = nil
        Task {
            do {
                try await sync.signIn(email: email.trimmingCharacters(in: .whitespaces), password: password, create: create)
                password = ""
            } catch {
                self.error = error.localizedDescription
            }
            busy = false
        }
    }
}

struct BlockingView: View {
    @EnvironmentObject var model: AppModel

    var body: some View {
        Form {
            if model.helperInstalled {
                Label("Website blocker on", systemImage: "checkmark.shield")
                Section("Blocked right now") {
                    if model.blockedDomains.isEmpty {
                        Text("Nothing").foregroundStyle(.secondary)
                    } else {
                        ForEach(model.blockedDomains.sorted(), id: \.self) { Text($0) }
                    }
                }
            } else {
                Label("Website blocker off", systemImage: "exclamationmark.shield")
                Button("Install website blocker") { model.installHelper() }
            }
            if let msg = model.message { Text(msg).foregroundStyle(.red) }
        }
        .formStyle(.grouped)
    }
}

/// Subtitle for the Work row: what's left of today's hours (the name already says Work).
func workLeft(_ u: UnlockStatus) -> String {
    if let why = u.dayOff { return why == DayOff.holiday ? "Holiday" : "Sick day" }
    if !u.workDay { return "Day off" }
    if u.workMet { return "Done today" }
    return "\(formatMinutes(u.workLeftMillis)) left"
}

/// "Wednesday 9 December", as on the phone.
func dayTitle(_ d: Day) -> String {
    guard let date = Calendar.current.date(from: DateComponents(year: d.year, month: d.month, day: d.day)) else { return d.description }
    return date.formatted(.dateTime.weekday(.wide).day().month(.wide))
}
