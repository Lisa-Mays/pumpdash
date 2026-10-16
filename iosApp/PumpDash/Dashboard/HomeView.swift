import SwiftUI
import PumpDashCore

/// Home: one scrolling dashboard laid out like the desktop board in phone
/// form. The board stays together at the top (the top bar, the glucose
/// reading and chart, the bottom bar); the detail cards start right below it.
/// Tapping anything in the overview opens its card, scrolls to it and marks it
/// briefly, except Site and Sensor: a tap switches each between the time since
/// the last change and the time until the next, and a long press opens its
/// card. Cards open and close independently, and several can stay open.
/// The user picks the cards' order and which are shown (Edit cards); a hidden
/// card still opens from the overview, in a sheet. The board's items are
/// arranged in Settings > Home layout.
/// The bar carries only the app's check line (centre) and Settings.
struct HomeView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// Same key Settings writes; observed, so the Glucose card follows the unit at once.
    @AppStorage("units.mmol") private var showMmol = false
    /// Site and Sensor show the time until the next change rather than since the last. Each keeps its own choice.
    @AppStorage(PumpDashConfig.siteShowsDueKey) private var siteShowsDue = false
    @AppStorage(PumpDashConfig.sensorShowsDueKey) private var sensorShowsDue = false
    /// Where each board item goes (Settings > Home layout), saved on the phone.
    @AppStorage(BoardLayout.storageKey) private var boardStored = ""

    /// Cards the user has open. Kept across refreshes; never cleared by data arriving.
    @State private var expanded: Set<DashboardContent.CardID> = []
    /// The card an overview element just brought the user to.
    @State private var highlighted: DashboardContent.CardID?
    /// The overview has scrolled out of view: show the return-to-top button.
    @State private var showsReturn = false
    /// The user's card order and hidden cards, saved on the phone.
    @AppStorage(CardLayout.storageKey) private var cardsStored = ""
    @State private var showsEditor = false
    /// A hidden card opened from the overview, shown in a sheet.
    @State private var sheetCard: DashboardContent.CardID?
    /// Set by "Show on Home" in that sheet: open the card on Home once the sheet is gone.
    @State private var revealAfterSheet: DashboardContent.CardID?

    private static let overviewID = "overview"
    private static let space = "dashboard"

    private var motion: Animation? { Motion.state(reduceMotion: reduceMotion) }
    private var layout: CardLayout { CardLayout(stored: cardsStored) }

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                VStack(spacing: Metrics.cardSpacing) {
                    if let d = model.display {
                        dashboard(d, proxy: proxy)
                    } else {
                        LoadingStateView(message: "Starting")
                    }
                }
                .padding(.horizontal, Metrics.pageInset)
                .padding(.bottom, Spacing.xxl * 2)
            }
            // A margin the scroll view knows about, so a card brought to the top
            // lands just below the bar instead of flush against its edge.
            .contentMargins(.top, Spacing.xs, for: .scrollContent)
            .coordinateSpace(.named(Self.space))
            .onPreferenceChange(OverviewBottomKey.self) { bottom in
                MainActor.assumeIsolated {
                    let show = bottom < 0
                    if show != showsReturn {
                        withAnimation(motion) { showsReturn = show }
                    }
                }
            }
            .overlay(alignment: .bottomTrailing) {
                if showsReturn {
                    returnButton(proxy)
                        .transition(.opacity)
                }
            }
            .background(Palette.page)
            .sheet(item: $sheetCard, onDismiss: {
                if let id = revealAfterSheet {
                    revealAfterSheet = nil
                    open(id, proxy)
                }
            }) { id in
                hiddenCardSheet(id)
            }
        }
        .sheet(isPresented: $showsEditor) {
            NavigationStack { CardEditorView(showsDone: true) }
                .environmentObject(model)
        }
        // Names the screen for VoiceOver; the bar itself shows the wordmark or the pump data line.
        .navigationTitle("Home")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                if model.demoMode {
                    // No check runs in Demo Mode, so there is no check time to show.
                    Label("Sample data", systemImage: "theatermasks.fill")
                        .textRole(.callout, color: Palette.demo)
                        .lineLimit(1)
                        .accessibilityLabel("Demo Mode, sample data")
                } else if freshnessLine.shows {
                    freshnessLine
                } else {
                    // Recent pump data needs no line: the bar shows the PumpDash wordmark,
                    // as small as the bar's title text (17 pt, which does not change size).
                    Wordmark(capHeight: Wordmark.capHeight(forFontSize: 17))
                        .accessibilityAddTraits(.isHeader)
                }
            }
            ToolbarItem(placement: .topBarTrailing) {
                SettingsButton()
            }
        }
        .modifier(CompactBarEdge())
    }

    /// The check line follows Tandem, the app's one data source.
    private var sourceName: String { "Tandem" }

    /// The bar's pump data line, shown only once the data is over 15 minutes old.
    private var freshnessLine: FreshnessLine {
        FreshnessLine(display: model.display, refreshing: model.refreshing, sourceName: sourceName)
    }

    private var pumpConnected: Bool {
        guard let d = model.display else { return model.tandemSignedIn }
        return d.pumpConfigured || model.tandemSignedIn
    }

    /// With nothing connected yet, setup leads; once Tandem is live, the data leads.
    private var nothingConnected: Bool {
        !model.demoMode && !pumpConnected
    }

    // MARK: the dashboard

    @ViewBuilder
    private func dashboard(_ d: DisplayModel, proxy: ScrollViewProxy) -> some View {
        let content = DashboardContent(input(d))
        banners
        if nothingConnected {
            setupCards
        }

        overview(d, content, proxy: proxy)
            .id(Self.overviewID)
            .background {
                GeometryReader { g in
                    Color.clear.preference(key: OverviewBottomKey.self,
                                           value: g.frame(in: .named(Self.space)).maxY)
                }
            }

        let present = content.cards.map(\.id)
        let shown = layout.shown(among: present).compactMap { id in content.cards.first { $0.id == id } }
        let hiddenCount = layout.hiddenCards(among: present).count

        HStack(alignment: .center) {
            Text("Details")
                .textRole(.label)
                .accessibilityAddTraits(.isHeader)
            Spacer()
            Button { showsEditor = true } label: {
                Text("Edit")
                    .font(.subheadline.weight(.medium))
                    // The whole 44-point square is the target, not just the word.
                    .frame(minWidth: 44, minHeight: 44)
                    .contentShape(Rectangle())
            }
            .tint(Palette.accent)
        }

        ForEach(shown) { card in
            DetailCardView(
                card: card,
                expanded: expanded.contains(card.id),
                highlighted: highlighted == card.id
            ) { toggle(card.id) }
            // The lifted preview keeps the card's rounded corners.
            .contentShape(.contextMenuPreview, RoundedRectangle(cornerRadius: Metrics.cardRadius, style: .continuous))
            .contextMenu { cardMenu(card.id, present: present) }
            .id(card.id.rawValue)
        }

        if hiddenCount > 0 {
            Button { showsEditor = true } label: {
                Label(hiddenCount == 1 ? "1 card hidden · Edit cards" : "\(hiddenCount) cards hidden · Edit cards",
                      systemImage: "eye.slash")
                    .textRole(.callout, color: Palette.accent)
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }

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

    /// The board, as on the desktop in phone form: the large tiles (by default
    /// IOB, pump charge, cartridge insulin), the top bar (last bolus, pump
    /// data), the glucose reading and chart on black, then the bottom bar (site,
    /// sensor, pump mode) straight under the graph's time axis, with no
    /// colour key between. Settings > Home layout moves items between these or
    /// off the board. Thin full-width rules frame the bars. Every item opens its
    /// card, except Site and Sensor (a tap switches them, a long press opens the
    /// card); an event's bubble on the chart opens Events.
    private func overview(_ d: DisplayModel, _ c: DashboardContent, proxy: ScrollViewProxy) -> some View {
        VStack(spacing: 0) {
            if !c.largeTiles.isEmpty {
                GlanceTiles(items: c.largeTiles, onOpen: { open($0, proxy) }, onToggle: switchTile)
                    .padding(.bottom, Spacing.xs)
            }

            if !c.topBar.isEmpty {
                BarStack(items: c.topBar, onOpen: { open($0, proxy) }, onToggle: switchTile)
                    .padding(.bottom, Spacing.xs)
                    .barRule(.bottom)
            }

            GlucoseHeroView(display: d) { open(.glucose, proxy) }
                .padding(.vertical, Spacing.s)

            GlucoseChartView(
                display: d, hours: model.chartHours, chartHeight: 150, showsTitle: false,
                showsKey: false, showMmol: showMmol,
                onWindowChange: { model.changeWindow(hours: $0) },
                onOpenEvents: c.card(.events) == nil ? nil : { open(.events, proxy) }
            )
            .padding(.bottom, Spacing.s)

            if !c.bottomBar.isEmpty {
                BarStack(items: c.bottomBar, onOpen: { open($0, proxy) }, onToggle: switchTile)
                    .padding(.vertical, Spacing.xs)
                    .barRule(.top)
                    .barRule(.bottom)
            }
        }
    }

    // MARK: navigation within the page

    /// Opens a card (never closing another), brings its heading into view and marks it briefly.
    /// A card the user hid opens in a sheet instead, so a chip never leads nowhere.
    private func open(_ id: DashboardContent.CardID, _ proxy: ScrollViewProxy) {
        if layout.isHidden(id) {
            sheetCard = id
            return
        }
        withAnimation(motion) {
            expanded.insert(id)
            highlighted = id
            // The card's top does not move when it opens (it grows downward),
            // so anchoring to its top lands correctly whatever its new height.
            proxy.scrollTo(id.rawValue, anchor: .top)
        }
        Task { @MainActor in
            // Only the highlight fades on a timer; the scroll above needs none.
            try? await Task.sleep(for: .seconds(1.6))
            if highlighted == id {
                withAnimation(reduceMotion ? nil : .easeOut(duration: 0.6)) { highlighted = nil }
            }
        }
    }

    /// Site and Sensor: switch between since the last change and until the next.
    private func switchTile(_ id: String) {
        withAnimation(motion) {
            switch id {
            case "site": siteShowsDue.toggle()
            case "sensor": sensorShowsDue.toggle()
            default: break
            }
        }
    }

    private func toggle(_ id: DashboardContent.CardID) {
        withAnimation(motion) {
            if expanded.contains(id) { expanded.remove(id) } else { expanded.insert(id) }
        }
    }

    private func returnButton(_ proxy: ScrollViewProxy) -> some View {
        Button {
            withAnimation(motion) { proxy.scrollTo(Self.overviewID, anchor: .top) }
        } label: {
            Image(systemName: "arrow.up")
                .font(.body.weight(.semibold))
                .foregroundStyle(Palette.textPrimary)
                .frame(width: 44, height: 44)
                // Floating navigation control: the one material on this screen, never behind data.
                .background(.regularMaterial, in: Circle())
                .overlay(Circle().strokeBorder(Palette.edgeHighlight, lineWidth: Metrics.hairline))
        }
        .buttonStyle(.plain)
        .padding(.trailing, Metrics.pageInset)
        .padding(.bottom, Spacing.m)
        .accessibilityLabel("Back to top")
        .accessibilityHint("Scrolls to the glucose overview")
    }

    // MARK: card layout

    /// Long-press on a card: move it among the shown cards, hide it, or edit all.
    @ViewBuilder
    private func cardMenu(_ id: DashboardContent.CardID, present: [DashboardContent.CardID]) -> some View {
        Button("Move up", systemImage: "arrow.up") {
            changeLayout { $0.moveShown(id, by: -1, among: present) }
        }
        .disabled(!layout.canMove(id, by: -1, among: present))
        Button("Move down", systemImage: "arrow.down") {
            changeLayout { $0.moveShown(id, by: 1, among: present) }
        }
        .disabled(!layout.canMove(id, by: 1, among: present))
        Button("Hide card", systemImage: "eye.slash") {
            changeLayout { $0.setHidden(id, true) }
        }
        Divider()
        Button("Edit cards", systemImage: "slider.horizontal.3") { showsEditor = true }
    }

    private func changeLayout(_ edit: (inout CardLayout) -> Void) {
        var next = layout
        edit(&next)
        withAnimation(motion) { cardsStored = next.stored }
    }

    /// A hidden card, opened from its overview chip: the full card, always expanded.
    private func hiddenCardSheet(_ id: DashboardContent.CardID) -> some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: Metrics.cardSpacing) {
                    if let d = model.display, let card = DashboardContent(input(d)).cards.first(where: { $0.id == id }) {
                        DetailCardView(card: card, expanded: true, highlighted: false, collapsible: false) {}
                    } else {
                        Text("No data for this card yet.")
                            .textRole(.callout)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    Button("Show on Home") {
                        changeLayout { $0.setHidden(id, false) }
                        revealAfterSheet = id
                        sheetCard = nil
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.large)
                    .tint(Palette.accent)
                }
                .padding(.horizontal, Metrics.pageInset)
                .padding(.vertical, Spacing.s)
            }
            .background(Palette.page)
            .demoBanner()
            .navigationTitle("Hidden from Home")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Done") { sheetCard = nil } }
            }
        }
        .environmentObject(model)
        .tint(Palette.accent)
        .presentationDetents([.medium, .large])
        .presentationBackground(Palette.page)
    }

    // MARK: input

    private func input(_ d: DisplayModel) -> DashboardContent.Input {
        let check = CheckStatusContent(.init(
            checkedText: d.checkedText, checkedClockText: d.checkedClockText,
            checkFreshness: d.checkFreshness, refreshing: model.refreshing, sourceName: sourceName,
            checkAgeTier: d.checkAgeTier,
            pumpDataWords: d.pumpDataWords, pumpDataClockText: d.pumpDataClockText,
            pumpDataAgeTier: d.pumpDataAgeTier
        ))
        return DashboardContent.Input(
            hero: GlucoseHeroContent(GlucoseHeroContent.Input(d, showMmol: showMmol)),
            day: DayStatsContent(DayStatsContent.Input(d, showMmol: showMmol)),
            pump: PumpStatusContent(PumpStatusContent.Input(d)),
            pumpInput: PumpStatusContent.Input(d),
            history: HistoryContent(HistoryContent.Input(d)),
            readings: d.chartPoints.map {
                DashboardContent.Reading(
                    epochSeconds: $0.epochSeconds, value: $0.value, zoneName: $0.zoneName,
                    timeText: Date(timeIntervalSince1970: TimeInterval($0.epochSeconds)).formatted(date: .omitted, time: .shortened)
                )
            },
            lowLine: Int(d.lowLine), highLine: Int(d.highLine),
            urgentLowLine: Int(d.urgentLowLine), urgentHighLine: Int(d.urgentHighLine),
            statsCoverageHours: Int(d.statsCoverageHours),
            carbsText: d.carbsText,
            carbsCoverToday: d.carbsCoverToday,
            readingAgeText: d.readingAgeText, readingClockText: d.readingClockText,
            pumpDataAgeMinutes: Int(d.pumpDataAgeMinutes), lastBolusAgeText: d.lastBolusAgeText,
            glucoseSource: d.glucoseSource,
            cgmConfigured: d.cgmConfigured,
            checkLine: model.demoMode ? "Demo Mode · not checked" : check.text,
            problems: model.problems, showsPump: pumpConnected,
            showMmol: showMmol, rangeMmolText: d.rangeMmolText,
            siteShowsDue: siteShowsDue, sensorShowsDue: sensorShowsDue,
            board: BoardLayout(stored: boardStored)
        )
    }

    // MARK: banners and setup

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
                text: "Dexcom refused the saved password.",
                actionTitle: "Sign in"
            ) { model.showDexcomSignIn = true }
        }
        ForEach(model.problems, id: \.self) { p in
            StatusBanner(systemImage: "exclamationmark.triangle", text: p, kind: .critical)
        }
    }

    /// Never in Demo Mode: there is nothing to connect while showing sample data.
    @ViewBuilder
    private var setupCards: some View {
        if !model.demoMode && !pumpConnected {
            TandemSetupCard()
        }
    }
}

/// Lets a card be the item of a sheet.
extension DashboardContent.CardID: Identifiable {
    var id: String { rawValue }
}

/// Where the overview's bottom edge is, in the dashboard scroll view.
private struct OverviewBottomKey: PreferenceKey {
    static let defaultValue: CGFloat = .infinity
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = nextValue() }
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
