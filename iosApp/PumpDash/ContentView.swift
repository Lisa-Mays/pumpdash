import SwiftUI
import PumpDashCore

struct ContentView: View {
    @EnvironmentObject private var model: AppModel

    var body: some View {
        NavigationStack {
            List {
                switch model.phase {
                case .loading:
                    ProgressView("Starting")
                case .signedOut:
                    signInSection(title: "Connect your Tandem account",
                                  detail: "You sign in on Tandem's own page. PumpDash never sees your password.")
                case .needsSignIn(let reason):
                    signInSection(title: "Sign in again", detail: reason)
                    pumpSection
                case .signedIn:
                    pumpSection
                    accountSection
                }
                if let err = model.lastError {
                    Section {
                        Label(err, systemImage: "exclamationmark.triangle")
                            .foregroundStyle(.orange)
                    }
                }
            }
            .navigationTitle("PumpDash")
            .refreshable { await model.refresh(force: true) }
            .sheet(isPresented: $model.showSignIn) {
                TandemSignInView().environmentObject(model)
            }
        }
    }

    // MARK: sections

    @ViewBuilder
    private func signInSection(title: String, detail: String) -> some View {
        Section {
            VStack(alignment: .leading, spacing: 8) {
                Text(title).font(.headline)
                Text(detail).font(.subheadline).foregroundStyle(.secondary)
                Button("Sign in with Tandem") { model.showSignIn = true }
                    .buttonStyle(.borderedProminent)
                    .padding(.top, 4)
            }
            .padding(.vertical, 4)
        }
    }

    private var pumpSection: some View {
        Section("Pump") {
            if let s = model.summary {
                row("Model", s.modelNumber ?? "---")
                row("Serial", s.serialNumber ?? "---")
                row("Last upload", relative(epochSeconds: s.lastUploadEpochSeconds))
                row("Events held", "\(s.eventCount)")
                row("Polling", polling(s))
            } else if model.refreshing {
                HStack { ProgressView(); Text("Fetching from Tandem Source").padding(.leading, 8) }
            } else {
                Text("No data yet").foregroundStyle(.secondary)
            }
        }
    }

    private var accountSection: some View {
        Section("Account") {
            if let id = model.identity {
                row("Signed in as", id.email ?? id.name ?? id.pumperId)
            }
            Button("Sign out", role: .destructive) { model.signOut() }
        }
    }

    // MARK: helpers

    private func row(_ label: String, _ value: String) -> some View {
        HStack {
            Text(label)
            Spacer()
            Text(value).foregroundStyle(.secondary).multilineTextAlignment(.trailing)
        }
    }

    private func relative(epochSeconds: Int64) -> String {
        guard epochSeconds > 0 else { return "---" }
        let date = Date(timeIntervalSince1970: TimeInterval(epochSeconds))
        let f = RelativeDateTimeFormatter()
        f.unitsStyle = .short
        return f.localizedString(for: date, relativeTo: Date())
    }

    private func polling(_ s: PumpSummary) -> String {
        switch s.policyState {
        case "Active":
            if let next = s.nextPollIso, let d = ISO8601DateFormatter().date(from: next) {
                return "next " + RelativeDateTimeFormatter().localizedString(for: d, relativeTo: Date())
            }
            return "active"
        case "BackingOff": return "backing off"
        case "Open": return "paused after errors"
        case "NeedsSignIn": return "sign in required"
        default: return s.policyState
        }
    }
}
