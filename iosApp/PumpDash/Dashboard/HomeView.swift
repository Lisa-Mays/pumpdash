import SwiftUI
import PumpDashCore

/// Home: current glucose, the chart, the day's metrics and the pump summary.
/// No app name and no large title: the reading leads. The bar carries only
/// data freshness (centre) and Settings.
struct HomeView: View {
    /// Selects the Pump tab; the summary card opens it.
    let openPump: () -> Void

    @EnvironmentObject private var model: AppModel

    var body: some View {
        ScrollView {
            VStack(spacing: Metrics.cardSpacing) {
                if let d = model.display {
                    dashboard(d)
                } else {
                    LoadingStateView(message: "Starting")
                }
            }
            .padding(.horizontal, Metrics.pageInset)
            .padding(.top, Spacing.xs)
            .padding(.bottom, Spacing.xl)
        }
        .background(Palette.page)
        .refreshable { await model.refresh(force: true) }
        // "Home" is never drawn (the principal item takes the title's place);
        // it names the screen for VoiceOver, matching its tab.
        .navigationTitle("Home")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                FreshnessLine(display: model.display, refreshing: model.refreshing,
                              sourceName: model.dexcomConfigured ? "Dexcom" : "Tandem")
            }
            ToolbarItem(placement: .topBarTrailing) {
                SettingsButton()
            }
        }
        .modifier(CompactBarEdge())
    }

    private var pumpConnected: Bool {
        guard let d = model.display else { return model.tandemSignedIn }
        return d.pumpConfigured || model.tandemSignedIn
    }

    /// With nothing connected yet, setup leads; once anything is live, the data
    /// leads and setup for the other source waits below it.
    private var nothingConnected: Bool {
        !pumpConnected && !model.dexcomConfigured
    }

    /// Anything that needs the user first; then glucose with insulin on board and
    /// the pump's report time; then the pump consumables; then the chart and the day.
    @ViewBuilder
    private func dashboard(_ d: DisplayModel) -> some View {
        banners
        if nothingConnected {
            setupCards
        }
        let pump = PumpStatusContent(PumpStatusContent.Input(d))
        DataCard {
            GlucoseHeroView(display: d)
            if pumpConnected {
                Divider().overlay(Palette.gridLine)
                PumpStripView(content: pump)
            }
        }
        if pumpConnected {
            PumpCardsView(display: d, onOpen: openPump)
        }
        GlucoseChartView(display: d, hours: model.chartHours) { model.changeWindow(hours: $0) }
        // Insulin on board is in the glucose card, so the day grid leaves it out.
        DayStatsCard(display: d, excluding: [.iob])
        if !nothingConnected {
            setupCards
        }
        Text(d.disclaimer)
            .textRole(.caption)
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .padding(.horizontal, Spacing.m)
            .padding(.top, Spacing.xs)
    }

    @ViewBuilder
    private var banners: some View {
        if model.tandemNeedsSignIn {
            StatusBanner(
                systemImage: "person.crop.circle.badge.exclamationmark",
                text: "Your Tandem sign-in has expired.",
                actionTitle: "Sign in"
            ) { model.showTandemSignIn = true }
        }
        if model.dexcomNeedsSignIn {
            StatusBanner(
                systemImage: "person.crop.circle.badge.exclamationmark",
                text: "Dexcom rejected the saved password.",
                actionTitle: "Update"
            ) { model.showDexcomSignIn = true }
        }
        ForEach(model.problems, id: \.self) { p in
            StatusBanner(systemImage: "exclamationmark.triangle", text: p, kind: .critical)
        }
    }

    @ViewBuilder
    private var setupCards: some View {
        if !pumpConnected {
            TandemSetupCard()
        }
        if !model.dexcomConfigured {
            SetupCard(
                title: "Connect Dexcom Share",
                detail: "Real-time readings use Dexcom Share, the same feed the Follow app reads.",
                buttonTitle: "Add Dexcom"
            ) { model.showDexcomSignIn = true }
        }
    }
}

/// The one Tandem setup card, used on Home, Pump and History.
struct TandemSetupCard: View {
    @EnvironmentObject private var model: AppModel

    var body: some View {
        SetupCard(
            title: "Connect your Tandem pump",
            detail: "Sign in on Tandem's own page. PumpDash never sees your password.",
            buttonTitle: "Sign in with Tandem"
        ) { model.showTandemSignIn = true }
    }
}
