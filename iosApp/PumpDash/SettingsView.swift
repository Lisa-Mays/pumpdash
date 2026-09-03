import SwiftUI

struct SettingsView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss

    @State private var showMmol = PumpDashConfig.showMmol
    @State private var tandemRegion = PumpDashConfig.tandemRegion

    var body: some View {
        NavigationStack {
            Form {
                Section("Tandem") {
                    if model.tandemSignedIn {
                        LabeledContent("Signed in as", value: model.tandemEmail ?? "Tandem account")
                        Button("Sign out", role: .destructive) { model.signOutTandem() }
                    } else {
                        Button("Sign in with Tandem") { dismiss(); model.showTandemSignIn = true }
                    }
                    Picker("Region", selection: $tandemRegion) {
                        Text("United States").tag("US")
                        Text("Europe").tag("EU")
                    }
                    .onChange(of: tandemRegion) { _, v in model.setTandemRegion(v) }
                    if tandemRegion != PumpDashConfig.tandemRegion {
                        Text("Region changes apply after the app restarts.").font(.footnote).foregroundStyle(.secondary)
                    }
                }

                Section("Dexcom") {
                    if model.dexcomConfigured {
                        LabeledContent("Account", value: model.dexcomUsername ?? "Dexcom Share")
                        Button("Update password") { dismiss(); model.showDexcomSignIn = true }
                        Button("Remove", role: .destructive) { model.removeDexcom() }
                    } else {
                        Button("Add Dexcom Share") { dismiss(); model.showDexcomSignIn = true }
                    }
                }

                Section("Display") {
                    Toggle("Show mmol/L", isOn: $showMmol)
                        .onChange(of: showMmol) { _, v in PumpDashConfig.setShowMmol(v) }
                }

                Section("Polling") {
                    LabeledContent("Next check", value: model.nextPollDate().formatted(date: .omitted, time: .shortened))
                    Text("PumpDash refreshes every time you open it, and while it is open asks Tandem for the small status record every 15 minutes (downloading the event log only when a new upload appears) and reads Dexcom once per five-minute reading. Nothing runs while the app is closed. Failures slow it down, never speed it up.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }

                Section("About") {
                    Text("PumpDash is an independent project, not affiliated with Tandem Diabetes Care or Dexcom. Not a medical device. Never use it to make treatment decisions.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
            }
        }
    }
}
