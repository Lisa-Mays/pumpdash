import SwiftUI

/// Where the app opens: a blank page for the moment it takes to read the
/// saved sign-in, the first-run steps until the medical-use notice is agreed
/// and Tandem Source is connected (or Demo Mode is on), the Connect Dexcom
/// step once after that, then the dashboard.
enum AppEntry: Equatable {
    case launching, onboarding, connectDexcom, dashboard
}

/// The app's root. The Tandem sign-in and Settings sheets are presented here,
/// so the first-run steps and the dashboard can both open them.
struct RootView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Group {
            switch model.entry {
            case .launching:
                Palette.page.ignoresSafeArea()
            case .onboarding:
                // OnboardingView itself goes back to Welcome when the agreement is
                // cleared (Delete all data), and keeps its step when the user agrees.
                OnboardingView()
            case .connectDexcom:
                ConnectDexcomView()
            case .dashboard:
                ContentView()
            }
        }
        .animation(Motion.state(reduceMotion: reduceMotion), value: model.entry)
        .sheet(isPresented: $model.showTandemSignIn) { TandemSignInView().environmentObject(model) }
        .sheet(isPresented: $model.showDexcomSignIn) { DexcomSignInView().environmentObject(model) }
        .sheet(isPresented: $model.showSettings, onDismiss: { model.settingsDismissed() }) {
            SettingsView().environmentObject(model)
        }
        // Silent sign-in: the web view runs here, full size but held behind the
        // app and all but invisible, so Tandem's page lays out and its script
        // runs while the user only sees the note below.
        .background {
            if model.backgroundSignIn {
                BackgroundTandemSignIn()
                    .environmentObject(model)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .opacity(0.02)
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
            }
        }
        .overlay(alignment: .top) {
            if model.backgroundSignIn { SigningBackInNote() }
        }
        .animation(Motion.state(reduceMotion: reduceMotion), value: model.backgroundSignIn)
    }
}

/// First run: Welcome, the not-for-medical-use notice the user must agree to,
/// how often PumpDash updates (and how Sugarmate makes it faster), then Tandem
/// Source sign-in. Once the notice is agreed it is not shown again (until
/// Delete all data), so signing out later lands on the sign-in step.
struct OnboardingView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    enum Step: Int, CaseIterable { case welcome, notice, updates, connect }

    /// Nil until the user moves: then the step they moved to.
    @State private var chosen: Step?
    @State private var agreed = false

    private var step: Step { chosen ?? (model.agreedToNotice ? .connect : .welcome) }

    /// The steps a swipe reaches: not past the notice until its box is ticked
    /// (or it was agreed before).
    private var steps: [Step] {
        agreed || model.agreedToNotice ? Step.allCases : [.welcome, .notice]
    }

    /// The step on screen. Swiping on from the ticked notice agrees to it, as
    /// Agree and Continue does.
    private var page: Binding<Step> {
        Binding(
            get: { step },
            set: { next in
                if next.rawValue > Step.notice.rawValue && !model.agreedToNotice {
                    model.agreeToNotice()
                }
                chosen = next
            }
        )
    }

    var body: some View {
        VStack(spacing: 0) {
            // Back, the step dots and Settings stay in place while the steps slide under them.
            OnboardingHeader(
                step: step.rawValue,
                showsBack: step == .notice,
                onBack: { go(.welcome) },
                showsSettings: step == .connect
            )
            TabView(selection: page) {
                ForEach(steps, id: \.self) { item in
                    stepView(item).tag(item)
                }
            }
            .tabViewStyle(.page(indexDisplayMode: .never))
        }
        .background(Palette.page.ignoresSafeArea())
        // The notice's box is already ticked when it was agreed before.
        .onAppear {
            if model.agreedToNotice { agreed = true }
        }
        // Delete all data clears the agreement: start over at Welcome, unticked.
        .onChange(of: model.agreedToNotice) { _, isAgreed in
            if !isAgreed {
                chosen = nil
                agreed = false
            }
        }
    }

    @ViewBuilder
    private func stepView(_ item: Step) -> some View {
        switch item {
        case .welcome:
            WelcomeStep { go(.notice) }
        case .notice:
            NoticeStep(agreed: $agreed) {
                model.agreeToNotice()
                go(.updates)
            }
        case .updates:
            UpdatesStep { go(.connect) }
        case .connect:
            ConnectTandemStep()
        }
    }

    private func go(_ next: Step) {
        withAnimation(Motion.state(reduceMotion: reduceMotion)) { chosen = next }
    }
}

// MARK: - Steps

private struct WelcomeStep: View {
    let onContinue: () -> Void

    var body: some View {
        OnboardingPage(buttonTitle: "Get Started", action: onContinue) {
            WelcomeTitle()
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
    let onAgree: () -> Void

    var body: some View {
        OnboardingPage(buttonTitle: "Agree and Continue", buttonEnabled: agreed, action: onAgree) {
            NoticeTitle()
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

/// How often PumpDash updates: hourly on the pump's own schedule, about every
/// 5 minutes once Sugarmate is linked to Tandem Source. Informational only;
/// PumpDash learns the upload rhythm from the uploads themselves.
private struct UpdatesStep: View {
    let onContinue: () -> Void

    var body: some View {
        OnboardingPage(
            buttonTitle: "Continue",
            buttonNote: "Press Continue after you've linked Tandem Source in the Sugarmate app to finish setting up PumpDash.",
            action: onContinue
        ) {
            UpdatesTitle()
            Text("PumpDash shows the data your pump uploads to Tandem Source. On its own, a Tandem pump uploads about once an hour, so PumpDash updates roughly hourly.")
                .textRole(.body, color: Palette.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
            Text("To get faster updates")
                .textRole(.label)
                .accessibilityAddTraits(.isHeader)
                .padding(.top, Spacing.xs)
            VStack(alignment: .leading, spacing: Spacing.m) {
                NumberedStep(number: 1, title: "Install Sugarmate",
                             detail: "Download Sugarmate by Tandem from the App Store and sign in.")
                NumberedStep(number: 2, title: "Link Tandem Source",
                             detail: "In Sugarmate, link your Tandem Source account.")
                NumberedStep(number: 3, title: "Updates around every 5 minutes",
                             detail: "Once linked, your pump uploads around every 5 minutes, and PumpDash shows new data just as often. This app doesn't depend on Sugarmate to function. This step is optional if you want faster updates.")
            }
            // Get Sugarmate opens Sugarmate by Tandem's page in the App Store app;
            // How to link it opens Sugarmate's help inside PumpDash.
            HStack(spacing: Spacing.m) {
                if let url = PumpDashConfig.sugarmateDownloadURL { Link("Get Sugarmate", destination: url) }
                if let url = PumpDashConfig.sugarmateHelpURL { WebPageLink("How to link it", destination: url) }
            }
            .font(.body.weight(.semibold))
            .tint(Palette.accent)
            .frame(minHeight: 44)
            Text("PumpDash checks for new data around every 5 minutes. Without Sugarmate linked, the pump uploads only about once an hour, so Home will often show the pump data's age in red to reflect the stale data. Settings > Updates has these links too.")
                .textRole(.caption)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}

private struct ConnectTandemStep: View {
    @EnvironmentObject private var model: AppModel
    @State private var showDemoAccount = false

    var body: some View {
        OnboardingPage(buttonTitle: "Sign in with Tandem Source™", action: {
            model.showTandemSignIn = true
        }) {
            PageTitle("Connect Tandem Source™")
            Text("PumpDash reads the data your Tandem pump uploads to your Tandem Source™ account.")
                .textRole(.body, color: Palette.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
            VStack(alignment: .leading, spacing: Spacing.m) {
                FeatureRow(symbol: "person.badge.key", title: "Sign in on Tandem's own page",
                           detail: "Your password goes only to Tandem. With Stay signed in (on by default, Settings), it is kept in this iPhone's secure storage, on this device only, so PumpDash can sign back in for you when Tandem's session ends.")
                FeatureRow(symbol: "iphone", title: "Kept on this phone",
                           detail: "PumpDash keeps Tandem's sign-in information on this iPhone so you stay signed in. It and your pump data are sent only to Tandem, never to us.")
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

/// After the Tandem sign-in, once: offers Dexcom Share for fresher glucose.
/// Optional. "Not now" goes to the dashboard, and Settings can connect it later.
struct ConnectDexcomView: View {
    @EnvironmentObject private var model: AppModel

    var body: some View {
        OnboardingPage(
            buttonTitle: "Sign in to Dexcom",
            action: { model.showDexcomSignIn = true },
            secondaryTitle: "Not now",
            secondaryAction: { model.finishDexcomStep() }
        ) {
            PageTitle("Connect Dexcom®")
            Text("With Dexcom Share™ enabled, glucose readings update every 5 minutes. If left disabled, readings from the pump can sometimes be up to 10 minutes old.")
                .textRole(.body, color: Palette.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
            VStack(alignment: .leading, spacing: Spacing.m) {
                FeatureRow(symbol: "person.crop.circle.badge.checkmark", title: "The sensor wearer's account",
                           detail: "Sign in with the Dexcom account the sensor is linked to, not a follower account. In the Dexcom app, Share must be on with at least one follower.")
                FeatureRow(symbol: "iphone", title: "Kept on this phone",
                           detail: "Your Dexcom username and password are stored only on this iPhone and sent only to Dexcom, never to us.")
                FeatureRow(symbol: "arrow.triangle.2.circlepath", title: "The pump stays the backup",
                           detail: "If Dexcom is unavailable, PumpDash shows the readings your pump uploads to Tandem Source™.")
            }
            .padding(.top, Spacing.xs)
            Text("PumpDash is an independent app. It is not affiliated with, endorsed by or sponsored by Dexcom, Inc.")
                .textRole(.caption)
                .fixedSize(horizontal: false, vertical: true)
            PolicyLinks()
        }
        .padding(.top, Spacing.s)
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
/// Each opens inside PumpDash, with Done to come back to the step.
private struct PolicyLinks: View {
    var body: some View {
        HStack(spacing: Spacing.m) {
            if let url = PumpDashConfig.privacyPolicyURL { WebPageLink("Privacy Policy", destination: url) }
            if let url = PumpDashConfig.termsURL { WebPageLink("Terms of Use", destination: url) }
            if let url = PumpDashConfig.supportURL { WebPageLink("Support", destination: url) }
        }
        .font(.footnote.weight(.semibold))
        .tint(Palette.accent)
    }
}

// MARK: - Building blocks

/// The bar above the steps: Back on the notice, the step dots, and Settings
/// on the sign-in step.
private struct OnboardingHeader: View {
    @EnvironmentObject private var model: AppModel
    let step: Int
    let showsBack: Bool
    let onBack: () -> Void
    let showsSettings: Bool

    var body: some View {
        // Back and Settings each get an equal side, so the dots stay centred.
        HStack(spacing: Spacing.xs) {
            Group {
                if showsBack {
                    Button(action: onBack) {
                        Label("Back", systemImage: "chevron.left").labelStyle(.titleAndIcon)
                    }
                } else {
                    Color.clear.frame(width: 0, height: 0)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            StepDots(current: step, count: 4)
            Group {
                if showsSettings {
                    Button { model.showSettings = true } label: {
                        Image(systemName: "gearshape").imageScale(.large)
                    }
                    .accessibilityLabel("Settings")
                    .frame(minWidth: 44, minHeight: 44)
                } else {
                    Color.clear.frame(width: 0, height: 0)
                }
            }
            .frame(maxWidth: .infinity, alignment: .trailing)
        }
        .padding(.horizontal, Metrics.pageInset)
        .frame(minHeight: 44)
    }
}

/// One step's page: the content scrolling, and the main button pinned at the
/// bottom. A button note is pinned directly above the button, so it stays in
/// view however far the content scrolls.
private struct OnboardingPage<Content: View>: View {
    let buttonTitle: String
    let buttonEnabled: Bool
    let buttonNote: String?
    let action: () -> Void
    /// A plain button under the main one ("Not now"), or nil.
    let secondaryTitle: String?
    let secondaryAction: (() -> Void)?
    let content: Content

    init(
        buttonTitle: String,
        buttonEnabled: Bool = true,
        buttonNote: String? = nil,
        action: @escaping () -> Void,
        secondaryTitle: String? = nil,
        secondaryAction: (() -> Void)? = nil,
        @ViewBuilder content: () -> Content
    ) {
        self.buttonTitle = buttonTitle
        self.buttonEnabled = buttonEnabled
        self.buttonNote = buttonNote
        self.action = action
        self.secondaryTitle = secondaryTitle
        self.secondaryAction = secondaryAction
        self.content = content()
    }

    var body: some View {
        VStack(spacing: 0) {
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

            if let buttonNote {
                Text(buttonNote)
                    .textRole(.callout)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: 560)
                    .padding(.horizontal, Spacing.xl)
                    .padding(.top, Spacing.s)
            }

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
            .padding(.bottom, secondaryTitle == nil ? Spacing.m : 0)

            if let secondaryTitle, let secondaryAction {
                Button(action: secondaryAction) {
                    Text(secondaryTitle)
                        .font(.body.weight(.semibold))
                        .frame(maxWidth: .infinity, minHeight: 44)
                }
                .tint(Palette.accent)
                .frame(maxWidth: 560)
                .padding(.horizontal, Spacing.xl)
                .padding(.bottom, Spacing.s)
            }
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

/// Welcome's title: "Welcome to" over the PumpDash wordmark, which stands in
/// for the word. One heading for VoiceOver.
private struct WelcomeTitle: View {
    @ScaledMetric(relativeTo: .largeTitle) private var cap: CGFloat = Wordmark.capHeight(forFontSize: 34)

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text("Welcome to")
                .font(.largeTitle.weight(.bold))
                .foregroundStyle(Palette.textPrimary)
                .fixedSize(horizontal: false, vertical: true)
            Wordmark(capHeight: cap)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Welcome to PumpDash")
        .accessibilityAddTraits(.isHeader)
    }
}

/// The updates step's title: "How often", then the PumpDash wordmark and
/// "updates" on their own line, or on two lines when they do not fit side by side.
private struct UpdatesTitle: View {
    @ScaledMetric(relativeTo: .largeTitle) private var cap: CGFloat = Wordmark.capHeight(forFontSize: 34)

    private func word(_ text: String) -> some View {
        Text(text)
            .font(.largeTitle.weight(.bold))
            .foregroundStyle(Palette.textPrimary)
            .lineLimit(1)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            word("How often")
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline, spacing: cap * 0.4) {
                    Wordmark(capHeight: cap)
                    word("updates")
                }
                VStack(alignment: .leading, spacing: 2) {
                    Wordmark(capHeight: cap)
                    word("updates")
                }
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("How often PumpDash updates")
        .accessibilityAddTraits(.isHeader)
    }
}

/// The notice's title beside its warning symbol: the largest of three title
/// sizes that fits on one line there, else the smallest, wrapping.
private struct NoticeTitle: View {
    private let text = "Not for medical use"

    private func title(_ font: Font, lines: Int?) -> some View {
        Text(text)
            .font(font)
            .foregroundStyle(Palette.textPrimary)
            .lineLimit(lines)
            .fixedSize(horizontal: false, vertical: lines == nil)
    }

    var body: some View {
        HStack(spacing: Spacing.m) {
            Emblem(symbol: "exclamationmark.triangle.fill", tint: Palette.caution)
            ViewThatFits(in: .horizontal) {
                title(.title.weight(.bold), lines: 1)
                title(.title2.weight(.bold), lines: 1)
                title(.title3.weight(.bold), lines: 1)
                title(.title3.weight(.bold), lines: nil)
            }
            .accessibilityAddTraits(.isHeader)
        }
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

/// One numbered instruction: the number on a tinted disc, a title and a line under it.
private struct NumberedStep: View {
    let number: Int
    let title: String
    let detail: String
    /// 32 points at the standard text size, larger with Dynamic Type so the number stays inside it.
    @ScaledMetric(relativeTo: .subheadline) private var disc: CGFloat = 32

    var body: some View {
        HStack(alignment: .top, spacing: Spacing.s) {
            Text("\(number)")
                .font(.subheadline.weight(.semibold).monospacedDigit())
                .foregroundStyle(Palette.accent)
                .frame(width: disc, height: disc)
                .background(Palette.accentSurface, in: Circle())
                .overlay(Circle().strokeBorder(Palette.accentEdge, lineWidth: 1))
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: Spacing.tight) {
                Text(title).textRole(.title)
                Text(detail).textRole(.callout)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel("Step \(number), \(title). \(detail)")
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
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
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
        .animation(Motion.state(reduceMotion: reduceMotion), value: current)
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
