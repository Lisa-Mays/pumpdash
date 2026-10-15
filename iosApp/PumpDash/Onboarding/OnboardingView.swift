import SwiftUI

/// Where the app opens: a blank page for the moment it takes to read the
/// saved sign-in, the first-run steps until the medical-use notice is agreed
/// and Tandem Source is connected (or Demo Mode is on), then the dashboard.
enum AppEntry: Equatable {
    case launching, onboarding, dashboard
}

/// The app's root. The Tandem sign-in and Settings sheets are presented here,
/// so the first-run steps and the dashboard can both open them.
struct RootView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.openURL) private var openURL

    var body: some View {
        Group {
            switch model.entry {
            case .launching:
                Palette.page.ignoresSafeArea()
            case .onboarding:
                // A fresh set of steps whenever the agreement changes (Delete all
                // data from the sign-in step goes back to Welcome, not the step it was on).
                OnboardingView().id(model.agreedToNotice)
            case .dashboard:
                ContentView()
            }
        }
        .animation(Motion.state(reduceMotion: reduceMotion), value: model.entry)
        .sheet(isPresented: $model.showTandemSignIn) { TandemSignInView().environmentObject(model) }
        .sheet(isPresented: $model.showSettings, onDismiss: { model.settingsDismissed() }) {
            SettingsView().environmentObject(model)
        }
        // The pump uploads hourly: suggest Sugarmate, which makes it upload every 5 minutes.
        .alert("Get updates every 5 minutes", isPresented: $model.showSugarmatePrompt) {
            Button("Get Sugarmate") {
                model.sugarmatePromptDismissed()
                if let url = PumpDashConfig.sugarmateDownloadURL { openURL(url) }
            }
            Button("How to Link It") {
                model.sugarmatePromptDismissed()
                if let url = PumpDashConfig.sugarmateHelpURL { openURL(url) }
            }
            Button("I've Linked Sugarmate") { model.setFiveMinuteUploadsConfirmed(true) }
            Button("Not Now", role: .cancel) { model.sugarmatePromptDismissed() }
        } message: {
            Text("Your pump is uploading to Tandem Source about once an hour, so PumpDash can only show new data hourly. Download Sugarmate and link it to your Tandem Source account, and your pump will upload about every 5 minutes.")
        }
    }
}

/// First run: Welcome, the not-for-medical-use notice the user must agree to,
/// then Tandem Source sign-in. Once the notice is agreed it is not shown
/// again (until Delete all data), so signing out later lands on the sign-in step.
struct OnboardingView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    enum Step: Int { case welcome, notice, connect }

    /// Nil until the user moves: then the first step not yet done.
    @State private var chosen: Step?
    @State private var agreed = false

    private var step: Step { chosen ?? (model.agreedToNotice ? .connect : .welcome) }

    var body: some View {
        Group {
            switch step {
            case .welcome:
                WelcomeStep { go(.notice) }
            case .notice:
                NoticeStep(agreed: $agreed, onBack: { go(.welcome) }) {
                    model.agreeToNotice()
                    go(.connect)
                }
            case .connect:
                ConnectTandemStep()
            }
        }
        .transition(.opacity)
        .background(Palette.page.ignoresSafeArea())
    }

    private func go(_ next: Step) {
        withAnimation(Motion.state(reduceMotion: reduceMotion)) { chosen = next }
    }
}

// MARK: - Steps

private struct WelcomeStep: View {
    let onContinue: () -> Void

    var body: some View {
        OnboardingPage(step: 0, buttonTitle: "Get Started", action: onContinue) {
            Emblem(symbol: "waveform.path.ecg")
            PageTitle("Welcome to PumpDash")
            Text("Caring for someone with diabetes means keeping track of a lot. PumpDash brings the pump and glucose information you check most into one place, so you can see how things are going at a glance.")
                .textRole(.body, color: Palette.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
            VStack(alignment: .leading, spacing: Spacing.m) {
                FeatureRow(symbol: "gauge.with.dots.needle.33percent", title: "Everything at a glance",
                           detail: "Glucose and its trend, insulin on board, reservoir, battery, and site and sensor age on one screen.")
                FeatureRow(symbol: "chart.xyaxis.line", title: "The day so far",
                           detail: "Boluses, carbs, basal and site changes on the chart, so it is easy to see what happened when.")
                FeatureRow(symbol: "lock.shield", title: "Private by design",
                           detail: "Your data stays on this phone. PumpDash has no servers and no accounts of its own.")
            }
            .padding(.top, Spacing.xs)
        }
    }
}

private struct NoticeStep: View {
    @Binding var agreed: Bool
    let onBack: () -> Void
    let onAgree: () -> Void

    var body: some View {
        OnboardingPage(step: 1, buttonTitle: "Agree and Continue", buttonEnabled: agreed, onBack: onBack, action: onAgree) {
            Emblem(symbol: "exclamationmark.triangle.fill", tint: Palette.caution)
            PageTitle("Not for medical use")
            Text("PumpDash shows a copy of information from Tandem Source to help you keep an eye on things. It is not a medical device and has not been reviewed or approved by the FDA or by Tandem Diabetes Care.")
                .textRole(.body, color: Palette.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
            VStack(alignment: .leading, spacing: Spacing.s) {
                NoticePoint("Values can be delayed, missing or estimated, and may not match the pump.")
                NoticePoint("Never use PumpDash to decide on insulin doses, treatment or any other medical decision.")
                NoticePoint("Always check the pump or CGM itself, and follow the advice of a healthcare professional.")
                NoticePoint("In an emergency, call your local emergency number.")
            }
            Toggle(isOn: $agreed) {
                Text("I understand PumpDash is not a medical device, and I agree not to rely on it for medical purposes or treatment decisions.")
                    .textRole(.body)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .toggleStyle(CheckboxToggleStyle())
            .padding(Spacing.m)
            .surface(.elevated, radius: Metrics.tileRadius)
            .padding(.top, Spacing.xs)
            PolicyLinks()
        }
    }
}

private struct ConnectTandemStep: View {
    @EnvironmentObject private var model: AppModel
    @State private var showDemoAccount = false

    var body: some View {
        OnboardingPage(step: 2, buttonTitle: "Sign in with Tandem Source", showsSettings: true, action: {
            model.showTandemSignIn = true
        }) {
            Emblem(symbol: "cross.vial.fill")
            PageTitle("Connect Tandem Source")
            Text("PumpDash reads the data your Tandem pump uploads to your Tandem Source account.")
                .textRole(.body, color: Palette.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
            VStack(alignment: .leading, spacing: Spacing.m) {
                FeatureRow(symbol: "person.badge.key", title: "Sign in on Tandem's own page",
                           detail: "Your password goes only to Tandem. PumpDash never sees or stores it.")
                FeatureRow(symbol: "iphone", title: "Kept on this phone",
                           detail: "PumpDash keeps Tandem's sign-in session on this iPhone so you stay signed in. It and your pump data are sent only to Tandem, never to us.")
                FeatureRow(symbol: "arrow.triangle.2.circlepath", title: "Updates by itself",
                           detail: "While PumpDash is open it checks Tandem every few minutes for new uploads.")
            }
            .padding(.top, Spacing.xs)
            if let problem = model.problems.first {
                Label {
                    Text(problem).textRole(.callout, color: Palette.critical)
                        .fixedSize(horizontal: false, vertical: true)
                } icon: {
                    Image(systemName: "exclamationmark.circle.fill").foregroundStyle(Palette.critical)
                }
                .padding(Spacing.s)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Palette.criticalSurface, in: RoundedRectangle(cornerRadius: Metrics.chipRadius, style: .continuous))
            }
            Button {
                showDemoAccount = true
            } label: {
                Label("Use a demo account", systemImage: "play.rectangle")
                    .font(.body.weight(.semibold))
            }
            .tint(Palette.accent)
            .frame(minHeight: 44)
            Text("PumpDash is an independent app. It is not made by or affiliated with Tandem Diabetes Care.")
                .textRole(.caption)
                .fixedSize(horizontal: false, vertical: true)
            PolicyLinks()
        }
        .sheet(isPresented: $showDemoAccount) { DemoAccountView().environmentObject(model) }
    }
}

/// The demo account: username demo, password demo. It opens Demo Mode, which
/// shows made-up sample data and never contacts Tandem.
private struct DemoAccountView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var username = ""
    @State private var password = ""
    @State private var failed = false
    @FocusState private var field: Field?

    private enum Field { case username, password }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Username", text: $username)
                        .textContentType(.username)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .focused($field, equals: .username)
                        .submitLabel(.next)
                        .onSubmit { field = .password }
                    SecureField("Password", text: $password)
                        .textContentType(.password)
                        .focused($field, equals: .password)
                        .submitLabel(.go)
                        .onSubmit(signIn)
                } footer: {
                    Text(failed
                         ? "That is not the demo account. The username is demo and the password is demo."
                         : "The demo account shows made-up sample data that updates every 5 minutes, so you can see how PumpDash works without a pump. Username: demo, password: demo. Turn it off any time in Settings.")
                        .foregroundStyle(failed ? Palette.critical : Palette.textSecondary)
                }
                Section {
                    Button("Open Demo", action: signIn)
                        .disabled(username.isEmpty || password.isEmpty)
                }
            }
            .navigationTitle("Demo account")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
            }
            .onAppear { field = .username }
        }
        .presentationDetents([.medium, .large])
    }

    private func signIn() {
        if model.signInDemoAccount(username: username, password: password) {
            dismiss()
        } else {
            failed = true
        }
    }
}

/// Privacy Policy, Terms of Use and Support links, shown on the first-run steps.
private struct PolicyLinks: View {
    var body: some View {
        HStack(spacing: Spacing.m) {
            if let url = PumpDashConfig.privacyPolicyURL { Link("Privacy Policy", destination: url) }
            if let url = PumpDashConfig.termsURL { Link("Terms of Use", destination: url) }
            if let url = PumpDashConfig.supportURL { Link("Support", destination: url) }
        }
        .font(.footnote.weight(.semibold))
        .tint(Palette.accent)
    }
}

// MARK: - Building blocks

/// One step's page: step dots and optional Back and Settings at the top, the
/// content scrolling under them, and the main button pinned at the bottom.
private struct OnboardingPage<Content: View>: View {
    @EnvironmentObject private var model: AppModel
    let step: Int
    let buttonTitle: String
    let buttonEnabled: Bool
    let onBack: (() -> Void)?
    let showsSettings: Bool
    let action: () -> Void
    let content: Content

    init(
        step: Int,
        buttonTitle: String,
        buttonEnabled: Bool = true,
        onBack: (() -> Void)? = nil,
        showsSettings: Bool = false,
        action: @escaping () -> Void,
        @ViewBuilder content: () -> Content
    ) {
        self.step = step
        self.buttonTitle = buttonTitle
        self.buttonEnabled = buttonEnabled
        self.onBack = onBack
        self.showsSettings = showsSettings
        self.action = action
        self.content = content()
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                if let onBack {
                    Button(action: onBack) {
                        Label("Back", systemImage: "chevron.left").labelStyle(.titleAndIcon)
                    }
                } else {
                    Color.clear.frame(width: 44, height: 44)
                }
                Spacer()
                StepDots(current: step, count: 3)
                Spacer()
                if showsSettings {
                    Button { model.showSettings = true } label: {
                        Image(systemName: "gearshape").imageScale(.large)
                    }
                    .accessibilityLabel("Settings")
                    .frame(minWidth: 44, minHeight: 44)
                } else {
                    Color.clear.frame(width: 44, height: 44)
                }
            }
            .padding(.horizontal, Metrics.pageInset)
            .frame(minHeight: 44)

            ScrollView {
                VStack(alignment: .leading, spacing: Spacing.l) {
                    content
                }
                .padding(.horizontal, Spacing.xl)
                .padding(.top, Spacing.l)
                .padding(.bottom, Spacing.xl)
                .frame(maxWidth: 560, alignment: .leading)
                .frame(maxWidth: .infinity)
            }
            .scrollBounceBehavior(.basedOnSize)

            Button(action: action) {
                Text(buttonTitle)
                    .font(.body.weight(.semibold))
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, Spacing.xs)
            }
            .buttonStyle(.borderedProminent)
            .buttonBorderShape(.roundedRectangle(radius: Metrics.tileRadius))
            .controlSize(.large)
            .tint(Palette.accent)
            .disabled(!buttonEnabled)
            .frame(maxWidth: 560)
            .padding(.horizontal, Spacing.xl)
            .padding(.top, Spacing.s)
            .padding(.bottom, Spacing.m)
        }
        .background(Palette.page.ignoresSafeArea())
    }
}

private struct PageTitle: View {
    let text: String
    init(_ text: String) { self.text = text }

    var body: some View {
        Text(text)
            .font(.largeTitle.weight(.bold))
            .foregroundStyle(Palette.textPrimary)
            .fixedSize(horizontal: false, vertical: true)
            .accessibilityAddTraits(.isHeader)
    }
}

/// A decorative symbol on a tinted tile at the top of each step.
private struct Emblem: View {
    let symbol: String
    var tint: Color = Palette.accent

    var body: some View {
        Image(systemName: symbol)
            .font(.system(size: 34, weight: .semibold))
            .foregroundStyle(tint)
            .frame(width: 76, height: 76)
            .background(tint.opacity(0.14), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 22, style: .continuous).strokeBorder(tint.opacity(0.35), lineWidth: 1))
            .accessibilityHidden(true)
    }
}

private struct FeatureRow: View {
    let symbol: String
    let title: String
    let detail: String

    var body: some View {
        HStack(alignment: .top, spacing: Spacing.s) {
            Image(systemName: symbol)
                .font(.title3)
                .foregroundStyle(Palette.accent)
                .frame(width: 32)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: Spacing.tight) {
                Text(title).textRole(.title)
                Text(detail).textRole(.callout)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .accessibilityElement(children: .combine)
    }
}

private struct NoticePoint: View {
    let text: String
    init(_ text: String) { self.text = text }

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: Spacing.xs) {
            Image(systemName: "circle.fill")
                .font(.system(size: 6))
                .foregroundStyle(Palette.textSecondary)
                .accessibilityHidden(true)
            Text(text).textRole(.body)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

private struct StepDots: View {
    let current: Int
    let count: Int

    var body: some View {
        HStack(spacing: Spacing.xs) {
            ForEach(0..<count, id: \.self) { i in
                Capsule()
                    .fill(i == current ? Palette.accent : Palette.textTertiary.opacity(0.5))
                    .frame(width: i == current ? 20 : 8, height: 8)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Step \(current + 1) of \(count)")
    }
}

/// A checkbox: the whole row toggles, and VoiceOver reads it as checked or not.
private struct CheckboxToggleStyle: ToggleStyle {
    func makeBody(configuration: Configuration) -> some View {
        Button {
            configuration.isOn.toggle()
        } label: {
            HStack(alignment: .top, spacing: Spacing.s) {
                Image(systemName: configuration.isOn ? "checkmark.square.fill" : "square")
                    .font(.title2)
                    .foregroundStyle(configuration.isOn ? Palette.accent : Palette.textSecondary)
                    .accessibilityHidden(true)
                configuration.label
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityValue(configuration.isOn ? "Checked" : "Not checked")
        .accessibilityHint("Double tap to \(configuration.isOn ? "uncheck" : "check").")
    }
}
