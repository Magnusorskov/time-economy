import SwiftUI
import TimeEconomyKit

/// The popover under the menu bar item: balance, running session, quick start.
struct MenuContent: View {
    @EnvironmentObject var model: AppModel
    @EnvironmentObject var sync: SyncEngine
    @Environment(\.openWindow) private var openWindow

    var body: some View {
        let snap = model.snapshot
        let economy = model.economy
        VStack(alignment: .leading, spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Text("Points").font(.caption).foregroundStyle(.secondary)
                Text(formatPoints(snap.points)).font(.system(size: 30, weight: .semibold, design: .rounded))
                if model.config.rules.weeklyReset {
                    Text("Expire Monday 00:00").font(.caption2).foregroundStyle(.secondary)
                }
            }
            if snap.focus.isEmpty, let text = unlockText(snap.unlock) {
                Label(text, systemImage: "lock").font(.callout)
            }
            if let blackout = snap.blackout {
                Label("Bedtime: rewards are locked until \(formatTime(blackout.end))", systemImage: "moon.zzz")
                    .font(.callout)
            }
            ForEach(snap.focus, id: \.focus.id) { f in
                Label("Focus window until \(formatTime(f.occurrence.end)): \(formatMinutes(f.remainingMillis)) of rewards left",
                      systemImage: "briefcase").font(.callout)
            }
            if let msg = model.message {
                HStack {
                    Text(msg).font(.callout)
                    Spacer()
                    Button("OK") { model.message = nil }
                }
            }
            if let active = snap.active { ActiveRow(active: active, now: snap.now) }

            Divider()
            Text("Earn").font(.headline)
            ForEach(model.config.activities.filter { !$0.archived }) { a in
                HStack {
                    VStack(alignment: .leading) {
                        Text(a.name)
                        Text("\(formatRate(a.earn)) pt/min\(a.work ? " · work" : "")").font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button { model.startActivity(a.id) } label: { Image(systemName: "play.fill") }
                }
            }
            if model.config.activities.isEmpty {
                Text("Sign in to sync your activities and rewards from your phone.").font(.callout).foregroundStyle(.secondary)
            }

            Text("Spend").font(.headline)
            ForEach(model.config.rewards.filter { !$0.archived }) { r in
                let grant = economy.eligibleGrants(r.id).reduce(Millis(0)) { $0 + economy.grantRemaining($1.id, snap) }
                let spendable = economy.spendable(r.id, snap)
                HStack {
                    VStack(alignment: .leading) {
                        Text(r.name)
                        Text(["\(formatRate(r.cost)) pt/min", grant > 0 ? "\(formatMinutes(grant)) free today" : nil, "\(formatMinutes(spendable)) available"]
                            .compactMap { $0 }.joined(separator: " · "))
                            .font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button { model.startReward(r.id) } label: { Image(systemName: "play.fill") }
                        .disabled(spendable <= 0)
                }
            }

            Divider()
            HStack {
                Button("Open Time Economy") {
                    openWindow(id: "main")
                    NSApp.activate(ignoringOtherApps: true)
                }
                Spacer()
                if sync.running { ProgressView().controlSize(.small) }
                Button("Quit") { NSApp.terminate(nil) }
            }
        }
        .padding(14)
        .frame(width: 320)
    }
}

struct ActiveRow: View {
    @EnvironmentObject var model: AppModel
    let active: ActiveStatus
    let now: Millis

    var body: some View {
        let isReward = active.session.kind == .REWARD
        let name = isReward ? model.config.reward(active.session.targetId)?.name : model.config.activity(active.session.targetId)?.name
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(isReward ? "Spending on" : "Earning with").font(.caption).foregroundStyle(.secondary)
                Text(name ?? "Session").font(.title3.weight(.semibold))
                if let stop = active.mustStopAt {
                    Text("\(formatClock(stop - now)) left").monospacedDigit()
                } else {
                    Text("\(formatClock(now - active.session.start)) · +\(formatPoints(active.soFar.earnedPoints))").monospacedDigit()
                }
            }
            Spacer()
            Button { model.stop() } label: { Image(systemName: "stop.fill") }.controlSize(.large)
        }
        .padding(10)
        .background(RoundedRectangle(cornerRadius: 8).fill(isReward ? Color.orange.opacity(0.15) : Color.accentColor.opacity(0.15)))
    }
}

struct MainWindow: View {
    var body: some View {
        TabView {
            HistoryView().tabItem { Label("History", systemImage: "clock") }
            RulesView().tabItem { Label("Rules", systemImage: "list.bullet") }
            BlockingView().tabItem { Label("Website blocking", systemImage: "hand.raised") }
            AccountView().tabItem { Label("Sync account", systemImage: "icloud") }
        }
        .padding()
    }
}

struct HistoryView: View {
    @EnvironmentObject var model: AppModel

    var body: some View {
        let days = Dictionary(grouping: model.snapshot.settlements, by: \.day).sorted { $0.key > $1.key }
        List {
            if days.isEmpty { Text("No finished sessions yet.").foregroundStyle(.secondary) }
            ForEach(days, id: \.key) { day, list in
                Section("\(day.description) · +\(formatPoints(list.reduce(0) { $0 + $1.earnedPoints })) / -\(formatPoints(list.reduce(0) { $0 + $1.spentPoints }))") {
                    ForEach(list.sorted { $0.session.start > $1.session.start }, id: \.session.id) { s in
                        let isActivity = s.session.kind == .ACTIVITY
                        let name = isActivity ? model.config.activity(s.session.targetId)?.name : model.config.reward(s.session.targetId)?.name
                        HStack {
                            VStack(alignment: .leading) {
                                Text(name ?? "Deleted")
                                Text("\(formatTime(s.session.start))–\(formatTime(s.effectiveEnd)) (\(formatMinutes(s.durationMillis)))")
                                    .font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            Text(isActivity ? "+\(formatPoints(s.earnedPoints))" : "-\(formatPoints(s.spentPoints))").monospacedDigit()
                        }
                    }
                }
            }
        }
    }
}

/// Read-only view of the rules; they are edited on the phone and arrive here by sync.
struct RulesView: View {
    @EnvironmentObject var model: AppModel

    var body: some View {
        let c = model.config
        List {
            Section("Activities") {
                ForEach(c.activities) { a in Text("\(a.name): \(formatRate(a.earn)) pt/min\(a.work ? " (work)" : "")") }
            }
            Section("Unlock") {
                Text("Work: \(formatMinutes(Millis(c.rules.workMinutesPerDay) * minuteMillis)) per work day, or \(formatMinutes(Millis(c.rules.workMinutesPerWeek) * minuteMillis)) per week")
                Text("Productive time: \(c.rules.productiveMinutesPerDay) min per day")
                Text(c.rules.weeklyReset ? "Points expire every Monday" : "Points never expire")
            }
            Section("Rewards") {
                ForEach(c.rewards) { r in
                    Text("\(r.name) (\(formatRate(r.cost)) pt/min)\(r.domains.isEmpty ? "" : ": " + r.domains.sorted().joined(separator: ", "))")
                }
            }
            Section("Daily free grants") {
                ForEach(c.grants) { g in Text("\(g.name): \(g.minutesPerDay) min/day") }
            }
            Section("Schedules") {
                ForEach(c.windows) { w in
                    let range = "\(hm(w.window.startMinute))–\(hm(w.window.endMinute))"
                    Text(w.type == .BLACKOUT ? "Sleep blackout \(range)" : "Focus window \(range), max \(w.capMinutes) min")
                }
            }
            Text("Edit rules in the Android app; changes sync here.").font(.caption).foregroundStyle(.secondary)
        }
    }

    private func hm(_ minute: Int) -> String { String(format: "%02d:%02d", minute / 60, minute % 60) }
}

struct AccountView: View {
    @EnvironmentObject var sync: SyncEngine
    @EnvironmentObject var model: AppModel
    @State private var email = ""
    @State private var password = ""
    @State private var busy = false
    @State private var error: String?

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
            } else {
                Text("Sign in with the same account as on your phone.")
                TextField("Email", text: $email)
                SecureField("Password", text: $password)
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
                Label("Website blocker is installed", systemImage: "checkmark.shield")
                Text("Reward websites are blocked system-wide whenever no session for them is running, you're out of time, or it's bedtime.")
                    .foregroundStyle(.secondary)
                Section("Blocked right now") {
                    if model.blockedDomains.isEmpty {
                        Text("Nothing").foregroundStyle(.secondary)
                    } else {
                        ForEach(model.blockedDomains.sorted(), id: \.self) { Text($0) }
                    }
                }
                Text("Open tabs may need a reload before a block or unblock takes effect.")
                    .font(.caption).foregroundStyle(.secondary)
            } else {
                Label("Website blocker isn't installed", systemImage: "exclamationmark.shield")
                Text("It installs a small helper that edits /etc/hosts. macOS will ask for your administrator password once.")
                    .foregroundStyle(.secondary)
                Button("Install website blocker") { model.installHelper() }
            }
            if let msg = model.message { Text(msg).foregroundStyle(.red) }
        }
        .formStyle(.grouped)
    }
}
