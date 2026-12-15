import SwiftUI
import TimeEconomyKit

/// Adds today's Work that ran without the timer (rule 23): today only, from the workday start
/// set on the phone until now, behind the phone's emergency password, and it earns no points.
struct LogWorkSheet: View {
    @EnvironmentObject var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var from = Date()
    @State private var to = Date()
    @State private var password = ""
    @State private var error: String?

    private var earliest: Date {
        let now = Millis.now()
        let ms = WorkLog.earliest(now: now, startMinuteOfDay: model.store.todayStartMinute(now: now))
        return Date(timeIntervalSince1970: TimeInterval(ms) / 1000)
    }

    private static let clock: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "HH:mm"
        return f
    }()

    private func millis(_ d: Date) -> Millis {
        // Whole minutes, as picked.
        let cal = Calendar.current
        let m = cal.date(bySetting: .second, value: 0, of: d) ?? d
        return Millis((m.timeIntervalSince1970 * 1000).rounded()) / 60_000 * 60_000
    }

    private func text(_ p: WorkLog.Problem) -> String {
        switch p {
        case .tooShort: return "Pick at least a minute."
        case .tooEarly: return "Not before \(Self.clock.string(from: earliest))."
        case .inFuture: return "Not later than now."
        case .overlaps: return "Overlaps time already in the log."
        case .noWork: return "There's no Work activity."
        }
    }

    var body: some View {
        let shared = model.store.data.sharedSettings
        VStack(alignment: .leading, spacing: 14) {
            Text("Add forgotten work").font(.title2).bold()
            Form {
                DatePicker("From", selection: $from, in: earliest...Date(), displayedComponents: .hourAndMinute)
                DatePicker("To", selection: $to, in: earliest...Date(), displayedComponents: .hourAndMinute)
                if shared?.passwordHash != nil {
                    SecureField("Password", text: $password)
                }
            }
            HStack(spacing: 8) {
                let minutes = max(0, millis(to) - millis(from))
                if minutes > 0 { Text(formatMinutes(minutes)).padding(.horizontal, 8).padding(.vertical, 3).background(.quaternary, in: Capsule()) }
                coinText("+0 pts").foregroundStyle(.secondary)
            }
            if shared == nil {
                Text("Open Time Economy on your phone once, so it shares its password and start times.")
                    .foregroundStyle(.secondary)
            }
            if let error { Text(error).foregroundStyle(.red) }
            HStack {
                Spacer()
                Button("Cancel") { dismiss() }.keyboardShortcut(.cancelAction)
                Button("Add work") {
                    switch model.logWork(start: millis(from), end: millis(to), password: password) {
                    case .added: dismiss()
                    case .wrongPassword: error = "Wrong password."
                    case .notShared: error = "Your phone hasn't shared its password yet."
                    case .problem(let p): error = text(p)
                    }
                }
                .keyboardShortcut(.defaultAction)
                .disabled(shared == nil || (shared?.passwordHash != nil && password.isEmpty) || millis(to) <= millis(from))
            }
        }
        .padding(20)
        .frame(width: 360)
        // A problem found on Add (e.g. an overlap) is about those times: picking others clears it.
        .onChange(of: from) { _, _ in error = nil }
        .onChange(of: to) { _, _ in error = nil }
        .onAppear {
            // Suggest from where the log has a gap: after the last thing today, never before the workday start.
            let snap = model.snapshot
            let start = Millis((earliest.timeIntervalSince1970 * 1000).rounded())
            let ends = snap.settlements.filter { $0.session.kind != .PURCHASE }.map(\.effectiveEnd) + snap.breaks.map(\.end)
            let last = ends.filter { $0 > start && $0 <= snap.now }.max()
            let suggested = last.map { ($0 + 59_999) / 60_000 * 60_000 } ?? start
            from = Date(timeIntervalSince1970: TimeInterval(min(suggested, snap.now)) / 1000)
            to = Date()
        }
    }
}
