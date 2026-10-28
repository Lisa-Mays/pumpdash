import SwiftUI

struct SettingsView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss

    @State private var showMmol = PumpDashConfig.showMmol
    @State private var tandemRegion = PumpDashConfig.tandemRegion
    @State private var staySignedIn = PumpDashConfig.staySignedIn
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
                    Toggle("Stay signed in", isOn: $staySignedIn)
                        .onChange(of: staySignedIn) { _, v in model.setStaySignedIn(v) }
                        .disabled(model.demoMode)
                    Picker("Region", selection: $tandemRegion) {
                        Text("United States").tag("US")
                        Text("Europe").tag("EU")
                    }
                    .onChange(of: tandemRegion) { _, v in model.setTandemRegion(v) }
                    // Compared with the region the app is running on, not the saved setting
                    // (which changes as soon as the picker does).
                    if tandemRegion != model.tandemRegionInUse {
                        Text("Region changes apply after PumpDash restarts.")
                            .textRole(.caption)
                        Button("Restart now") { model.restartForRegion() }
                    }
                } header: {
                    ListHeader(text: "Tandem")
                } footer: {
                    ListFooter(text: "PumpDash reads your pump's data from your Tandem Source account. Stay signed in keeps your Tandem sign-in in this iPhone's Keychain, on this device only, so PumpDash can sign back in by itself when Tandem's session ends. Turning it off forgets it.")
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
                    ListFooter(text: "Optional: Dexcom Share brings each reading within about a minute instead of about 10, and your sign-in stays on this iPhone.")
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
                    NavigationLink("Home") { HomeEditorView() }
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
                    ListFooter(text: "What Home's Site and Sensor count down to; your pump's own reminders are not changed.")
                }
                .clinicalRow()

                Section {
                    LabeledContent("Pump uploads") {
                        Text(uploadRhythm).textRole(.metricInline, color: Palette.textSecondary)
                    }
                    if let url = PumpDashConfig.sugarmateDownloadURL {
                        // Leaves PumpDash for the App Store, so it carries the outbound arrow.
                        Link(destination: url) {
                            HStack {
                                Text("Get Sugarmate")
                                Spacer()
                                Image(systemName: "arrow.up.right")
                                    .font(.footnote.weight(.semibold))
                                    .accessibilityHidden(true)
                            }
                        }
                    }
                    if let url = PumpDashConfig.sugarmateHelpURL { WebPageLink("How to link Sugarmate to Tandem Source", destination: url) }
                    LabeledContent("Next check") {
                        Text(model.demoMode ? "Paused in Demo Mode" : model.nextPollDate().formatted(date: .omitted, time: .shortened))
                            .textRole(.metricInline, color: Palette.textSecondary)
                    }
                    NavigationLink("How updates work") { HowUpdatesWorkView() }
                } header: {
                    ListHeader(text: "Updates")
                } footer: {
                    ListFooter(text: "With Sugarmate linked, the pump uploads about every 5 minutes and PumpDash checks while it is open.")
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
                    ListFooter(text: "Your sign-ins and data stay on this device and are sent only to Tandem and Dexcom.")
                }
                .clinicalRow()

                Section {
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

                Section {
                    Toggle("Demo Mode", isOn: Binding(
                        get: { model.demoMode },
                        set: { model.setDemoMode($0) }
                    ))
                    .tint(Palette.demo)
                } header: {
                    ListHeader(text: "Demo")
                } footer: {
                    ListFooter(text: "Shows sample data without contacting Tandem; your sign-in and real data come back when you turn it off.")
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
                Button("Delete all data", role: .destructive) { model.deleteAllData() }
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
            Button("Test direct token (password grant)") { model.debugTestPasswordGrant() }
                .disabled(model.demoMode)
            Button("End Tandem session now (test signing back in)") { model.debugEndTandemSession() }
                .disabled(model.demoMode || !model.tandemSignedIn)
            Text(text)
                .font(.system(.caption2, design: .monospaced))
                .foregroundStyle(Palette.textSecondary)
                .textSelection(.enabled)
                .fixedSize(horizontal: false, vertical: true)
        } header: {
            ListHeader(text: "Sign-in, pump uploads and events (debug build only)")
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

/// How updates work: the longer story behind the Updates section, where the
/// footer has room for one line.
struct HowUpdatesWorkView: View {
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.s) {
                ForEach(Self.paragraphs, id: \.self) { text in
                    Text(text)
                        .textRole(.body, color: Palette.textPrimary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .padding(.horizontal, Metrics.pageInset)
            .padding(.vertical, Spacing.m)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .background(Palette.page)
        .navigationTitle("How updates work")
        .navigationBarTitleDisplayMode(.inline)
    }

    /// The same text as Android's How updates work.
    static let paragraphs = [
        "Your pump sends its data to Tandem Source. With Sugarmate linked to your Tandem Source account, the pump uploads around every 5 minutes; on its own, about once an hour.",
        "PumpDash checks Tandem each time you open it and around every 5 minutes while it is open. Nothing runs while the app is closed.",
        "Pump uploads in Settings shows how often the uploads have actually been arriving, so you can see whether linking Sugarmate worked.",
        "Through Tandem Source alone, glucose can be about 10 minutes behind. Connecting Dexcom brings each reading within about a minute, and the pump's readings stay the backup.",
    ]
}
