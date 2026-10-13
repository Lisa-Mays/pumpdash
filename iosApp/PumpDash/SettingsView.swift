import SwiftUI

struct SettingsView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss

    @State private var showMmol = PumpDashConfig.showMmol
    @State private var tandemRegion = PumpDashConfig.tandemRegion
    @State private var showDeleteConfirm = false

    private static let units: [SegmentOption<Bool>] = [
        SegmentOption(value: false, label: "mg/dL", spoken: "milligrams per deciliter"),
        SegmentOption(value: true, label: "mmol/L", spoken: "millimoles per liter"),
    ]

    private var unitsPicker: some View {
        SegmentedPicker(title: "Units", options: Self.units, selection: $showMmol)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    if model.tandemSignedIn {
                        LabeledContent("Signed in as") {
                            Text(model.demoMode ? "Hidden in Demo Mode" : model.tandemEmail ?? "Tandem account").textRole(.callout)
                        }
                        Button("Sign out", role: .destructive) { model.signOutTandem() }
                            .foregroundStyle(Palette.critical)
                            .disabled(model.demoMode)
                    } else {
                        Button("Sign in with Tandem") { dismiss(); model.showTandemSignIn = true }
                            .disabled(model.demoMode)
                    }
                    Picker("Region", selection: $tandemRegion) {
                        Text("United States").tag("US")
                        Text("Europe").tag("EU")
                    }
                    .onChange(of: tandemRegion) { _, v in model.setTandemRegion(v) }
                    // Compared with the region the app is running on, not the saved setting
                    // (which changes as soon as the picker does).
                    if tandemRegion != model.tandemRegionInUse {
                        Text("Region changes apply after the app restarts.")
                            .textRole(.caption)
                    }
                } header: {
                    ListHeader(text: "Tandem")
                }
                .clinicalRow()

                Section {
                    if model.dexcomConfigured {
                        LabeledContent("Account") {
                            Text(model.demoMode ? "Hidden in Demo Mode" : model.dexcomUsername ?? "Dexcom Share").textRole(.callout)
                        }
                        Button("Update password") { dismiss(); model.showDexcomSignIn = true }
                            .disabled(model.demoMode)
                        Button("Remove", role: .destructive) { model.removeDexcom() }
                            .foregroundStyle(Palette.critical)
                            .disabled(model.demoMode)
                    } else {
                        Button("Add Dexcom Share") { dismiss(); model.showDexcomSignIn = true }
                            .disabled(model.demoMode)
                    }
                } header: {
                    ListHeader(text: "Dexcom")
                }
                .clinicalRow()

                Section {
                    // Beside its label where it fits, under it at large text sizes.
                    ViewThatFits(in: .horizontal) {
                        LabeledContent("Units") { unitsPicker }
                        VStack(alignment: .leading, spacing: Spacing.xs) {
                            Text("Units").accessibilityHidden(true)
                            unitsPicker
                        }
                    }
                    .onChange(of: showMmol) { _, v in PumpDashConfig.setShowMmol(v) }
                    NavigationLink("Dashboard cards") { CardEditorView() }
                } header: {
                    ListHeader(text: "Display")
                }
                .clinicalRow()

                Section {
                    Toggle("Demo Mode", isOn: Binding(
                        get: { model.demoMode },
                        set: { model.setDemoMode($0) }
                    ))
                    .tint(Palette.demo)
                } header: {
                    ListHeader(text: "Demo")
                } footer: {
                    ListFooter(text: "Shows sample data so PumpDash can be explored or shown without a pump or CGM. While it is on, DEMO is shown on every screen, PumpDash does not contact Tandem or Dexcom, and account changes are paused. Your sign-ins and real data are kept and come back when you turn it off.")
                }
                .clinicalRow()

                Section {
                    LabeledContent("Next check") {
                        Text(model.demoMode ? "Paused in Demo Mode" : model.nextPollDate().formatted(date: .omitted, time: .shortened))
                            .textRole(.metricInline, color: Palette.textSecondary)
                    }
                } header: {
                    ListHeader(text: "Polling")
                } footer: {
                    ListFooter(text: "PumpDash refreshes every time you open it, and while it is open asks Tandem for the small status record every 15 minutes (downloading the event log only when a new upload appears) and reads Dexcom once per five-minute reading. Nothing runs while the app is closed. Failures slow it down, never speed it up.")
                }
                .clinicalRow()

                Section {
                    if let url = PumpDashConfig.privacyPolicyURL {
                        Link("Privacy policy", destination: url)
                    }
                    Button("Delete all data", role: .destructive) { showDeleteConfirm = true }
                        .foregroundStyle(Palette.critical)
                } header: {
                    ListHeader(text: "Data & privacy")
                } footer: {
                    ListFooter(text: "Your Tandem and Dexcom sign-ins and all glucose, insulin and pump data stay on this device and are sent only to Tandem and Dexcom. Deleting signs you out of both and erases everything stored here.")
                }
                .clinicalRow()

                Section {
                    Text("PumpDash is an independent project, not affiliated with Tandem Diabetes Care or Dexcom. Not a medical device. Never use it to make treatment decisions.")
                        .textRole(.caption)
                } header: {
                    ListHeader(text: "About")
                }
                .clinicalRow()
            }
            .confirmationDialog(
                "Delete all data?",
                isPresented: $showDeleteConfirm,
                titleVisibility: .visible
            ) {
                Button("Delete everything", role: .destructive) { model.deleteAllData() }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("Signs out of Tandem and Dexcom and erases all stored readings and pump data on this device. This cannot be undone.")
            }
            .clinicalList()
            .demoBanner()
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
            }
        }
        .tint(Palette.accent)
    }
}
