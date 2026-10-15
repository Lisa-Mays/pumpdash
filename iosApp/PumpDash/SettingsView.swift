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
        // What the uploads show, not the switch, so the user can see whether linking worked.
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
                    Toggle("Tandem Source is linked with Sugarmate", isOn: Binding(
                        get: { model.fiveMinuteUploadsConfirmed },
                        set: { model.setFiveMinuteUploadsConfirmed($0) }
                    ))
                    .tint(Palette.accent)
                    .disabled(model.demoMode)
                    if let url = PumpDashConfig.sugarmateDownloadURL { Link("Get Sugarmate", destination: url) }
                    if let url = PumpDashConfig.sugarmateHelpURL { Link("How to link Sugarmate to Tandem Source", destination: url) }
                    LabeledContent("Next check") {
                        Text(model.demoMode ? "Paused in Demo Mode" : model.nextPollDate().formatted(date: .omitted, time: .shortened))
                            .textRole(.metricInline, color: Palette.textSecondary)
                    }
                } header: {
                    ListHeader(text: "Updates")
                } footer: {
                    ListFooter(text: "On its own a Tandem pump uploads to Tandem Source about once an hour. With Sugarmate linked to your Tandem Source account it uploads about every 5 minutes. PumpDash learns which from the first few uploads; turn this on once Sugarmate is linked and PumpDash checks every 5 minutes straight away. PumpDash refreshes each time you open it and, while it is open, checks Tandem in time for each expected upload. Nothing runs while the app is closed.")
                }
                .clinicalRow()

                Section {
                    if let url = PumpDashConfig.privacyPolicyURL {
                        Link("Privacy Policy", destination: url)
                    }
                    Button("Delete all data", role: .destructive) { showDeleteConfirm = true }
                        .foregroundStyle(Palette.critical)
                } header: {
                    ListHeader(text: "Data & privacy")
                } footer: {
                    ListFooter(text: "Your Tandem sign-in and all glucose, insulin and pump data stay on this device and are sent only to Tandem. Deleting signs you out, erases everything stored here and returns PumpDash to its first-run screens.")
                }
                .clinicalRow()

                TipJarSettingsSection()

                Section {
                    NavigationLink("About the numbers") { AboutNumbersView() }
                    if let url = PumpDashConfig.termsURL { Link("Terms of Use", destination: url) }
                    if let url = PumpDashConfig.supportURL { Link("Support", destination: url) }
                    LabeledContent("Version") {
                        Text(Self.appVersion).textRole(.metricInline, color: Palette.textSecondary)
                    }
                    Text("PumpDash is an independent project, not affiliated with Tandem Diabetes Care. Not a medical device. Never use it to make treatment decisions.")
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
                Text("Signs out of Tandem and erases all stored readings and pump data on this device. This cannot be undone.")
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
