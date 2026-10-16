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

    private static let siteDayOptions: [SegmentOption<Int>] = PumpDashConfig.siteChangeDayChoices.map {
        SegmentOption(value: $0, label: PumpStatusContent.days($0))
    }

    private static let sensorDayOptions: [SegmentOption<Int>] = PumpDashConfig.sensorDayChoices.map {
        SegmentOption(value: $0, label: PumpStatusContent.days($0))
    }

    private var siteDaysPicker: some View {
        SegmentedPicker(title: "Site change", options: Self.siteDayOptions, selection: Binding(
            get: { model.siteChangeDays },
            set: { model.setSiteChangeDays($0) }
        ))
    }

    private var sensorDaysPicker: some View {
        SegmentedPicker(title: "Sensor life", options: Self.sensorDayOptions, selection: Binding(
            get: { model.sensorDays },
            set: { model.setSensorDays($0) }
        ))
    }

    /// A picker beside its label where it fits, under it at large text sizes.
    private func choiceRow<Content: View>(_ label: String, _ picker: Content) -> some View {
        ViewThatFits(in: .horizontal) {
            LabeledContent(label) { picker }
            VStack(alignment: .leading, spacing: Spacing.xs) {
                Text(label).accessibilityHidden(true)
                picker
            }
        }
    }

    /// How often the pump uploads, as PumpDash has learned it.
    private var uploadRhythm: String {
        if model.demoMode { return "Every 5 minutes (demo)" }
        // What the uploads themselves show, so the user can see whether linking worked.
        let text = model.stack.learnedUploadText()
        return text.prefix(1).uppercased() + text.dropFirst()
    }

    private static var appVersion: String {
        let info = Bundle.main.infoDictionary
        let version = info?["CFBundleShortVersionString"] as? String ?? "?"
        let build = info?["CFBundleVersion"] as? String ?? "?"
        return "\(version) (\(build))"
    }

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
                        Button("Sign in with Tandem") { model.signInFromSettings() }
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
                        LabeledContent("Signed in as") {
                            Text(model.demoMode ? "Hidden in Demo Mode" : model.dexcomUsername ?? "Dexcom account").textRole(.callout)
                        }
                        if model.dexcomNeedsSignIn && !model.demoMode {
                            Label("Dexcom refused the saved password.", systemImage: "exclamationmark.triangle")
                                .textRole(.callout, color: Palette.critical)
                                .fixedSize(horizontal: false, vertical: true)
                            Button("Sign in again") { model.dexcomSignInFromSettings() }
                        }
                        Button("Sign out of Dexcom", role: .destructive) { model.removeDexcom() }
                            .foregroundStyle(Palette.critical)
                            .disabled(model.demoMode)
                    } else {
                        Button("Connect Dexcom") { model.dexcomSignInFromSettings() }
                            .disabled(model.demoMode)
                    }
                } header: {
                    ListHeader(text: "Dexcom")
                } footer: {
                    ListFooter(text: "Optional. Through Tandem Source alone, glucose can be about 10 minutes behind; Dexcom Share brings each reading within about a minute, and the pump's readings stay the backup. Your Dexcom sign-in stays on this iPhone and is sent only to Dexcom. PumpDash is not affiliated with, endorsed by or sponsored by Dexcom, Inc.")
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
                    NavigationLink("Home layout") { BoardEditorView() }
                    NavigationLink("Dashboard cards") { CardEditorView() }
                } header: {
                    ListHeader(text: "Display")
                }
                .clinicalRow()

                Section {
                    choiceRow("Site change", siteDaysPicker)
                    choiceRow("Sensor life", sensorDaysPicker)
                } header: {
                    ListHeader(text: "Consumables")
                } footer: {
                    ListFooter(text: "What Home's Site and Sensor count down to. Tap Site or Sensor on Home to switch between the time since the last change and the time until the next. This does not change any reminder on your pump.")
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
                    ListFooter(text: "Shows sample data so PumpDash can be explored or shown without a pump. While it is on, DEMO is shown on every screen, PumpDash does not contact Tandem, and account changes are paused. Your sign-in and real data are kept and come back when you turn it off.")
                }
                .clinicalRow()

                Section {
                    LabeledContent("Pump uploads") {
                        Text(uploadRhythm).textRole(.metricInline, color: Palette.textSecondary)
                    }
                    if let url = PumpDashConfig.sugarmateDownloadURL { Link("Get Sugarmate", destination: url) }
                    if let url = PumpDashConfig.sugarmateHelpURL { WebPageLink("How to link Sugarmate to Tandem Source", destination: url) }
                    LabeledContent("Next check") {
                        Text(model.demoMode ? "Paused in Demo Mode" : model.nextPollDate().formatted(date: .omitted, time: .shortened))
                            .textRole(.metricInline, color: Palette.textSecondary)
                    }
                } header: {
                    ListHeader(text: "Updates")
                } footer: {
                    ListFooter(text: "With Sugarmate linked to your Tandem Source account, the pump uploads around every 5 minutes; on its own, about once an hour. PumpDash expects Sugarmate to be linked: it checks Tandem each time you open it and around every 5 minutes while it is open. Pump uploads shows what the uploads themselves show, so you can see whether linking worked. Nothing runs while the app is closed.")
                }
                .clinicalRow()

                Section {
                    if let url = PumpDashConfig.privacyPolicyURL {
                        WebPageLink("Privacy Policy", destination: url)
                    }
                    Button("Delete all data", role: .destructive) { showDeleteConfirm = true }
                        .foregroundStyle(Palette.critical)
                } header: {
                    ListHeader(text: "Data & privacy")
                } footer: {
                    ListFooter(text: "Your Tandem and Dexcom sign-ins and all glucose, insulin and pump data stay on this device and are sent only to Tandem and Dexcom. Deleting signs you out of both, erases everything stored here and returns PumpDash to its first-run screens.")
                }
                .clinicalRow()

                Section {
                    NavigationLink("About the numbers") { AboutNumbersView() }
                    NavigationLink("Acknowledgments") { AcknowledgmentsView() }
                    if let url = PumpDashConfig.termsURL { WebPageLink("Terms of Use", destination: url) }
                    if let url = PumpDashConfig.supportURL { WebPageLink("Support", destination: url) }
                    LabeledContent("Version") {
                        Text(Self.appVersion).textRole(.metricInline, color: Palette.textSecondary)
                    }
                    Text("PumpDash is an independent project, not affiliated with Tandem Diabetes Care or Dexcom. Not a medical device. Never use it to make treatment decisions.")
                        .textRole(.caption)
                } header: {
                    ListHeader(text: "About PumpDash")
                }
                .clinicalRow()

                #if DEBUG
                DebugEventsSection()
                #endif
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

#if DEBUG
/// Debug builds only: the Tandem Source upload log (how often the pump's uploads
/// arrive, and the spread) and the rhythm of the pump events held, the same text
/// the Android debug build shows. Reloaded after every check; makes no request.
private struct DebugEventsSection: View {
    @EnvironmentObject private var model: AppModel
    @State private var text = "Loading"

    var body: some View {
        Section {
            Text(text)
                .font(.system(.caption2, design: .monospaced))
                .foregroundStyle(Palette.textSecondary)
                .textSelection(.enabled)
                .fixedSize(horizontal: false, vertical: true)
        } header: {
            ListHeader(text: "Pump uploads and events (debug build only)")
        } footer: {
            ListFooter(text: "Updated after every check. Upload times are the phone's clock; event times are the pump's. Not in store builds.")
        }
        .clinicalRow()
        .task(id: model.display?.checkedEpochMillis ?? 0) {
            text = (try? await model.stack.debugEventSummary()) ?? "Not available"
        }
    }
}
#endif
