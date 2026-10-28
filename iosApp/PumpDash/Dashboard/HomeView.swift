import SwiftUI
import PumpDashCore

/// Home: one scrolling dashboard laid out like the desktop board in phone
/// form. The board stays together at the top (the top bar, the glucose
/// reading and chart, the bottom bar); the detail cards start right below it.
/// Tapping anything in the overview opens its card, scrolls to it and marks it
/// briefly, except Site and Sensor: a tap switches each between the time since
/// the last change and the time until the next, and a long press opens its
/// card. Cards open and close independently, and several can stay open.
/// The user arranges Home in place (Edit Home: remove and Add buttons on
/// every section, hold and drag to reorder, a tap for an item's other places)
/// or in Settings; a hidden card still opens from the overview, in a sheet.
/// On a wide or open screen the board and the cards sit side by side. Half
/// folded like a laptop, the values sit above the fold and the chart below it.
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
    /// Edit Home: arranging the board and the cards in place. Done leaves it.
    @State private var editing = false
    /// Edit Home's Reset to default is asking first.
    @State private var confirmReset = false
    /// A hidden card opened from the overview, shown in a sheet.
    @State private var sheetCard: DashboardContent.CardID?
    /// Set by "Show on Home" in that sheet: open the card on Home once the sheet is gone.
    @State private var revealAfterSheet: DashboardContent.CardID?

    private static let overviewID = "overview"
    private static let space = "dashboard"

    private var motion: Animation? { Motion.state(reduceMotion: reduceMotion) }
    private var layout: CardLayout { CardLayout(stored: cardsStored) }

    /// The board's editing hold while Edit Home is on, for one content.
    private func boardEdit(_ c: DashboardContent) -> BoardEditing? {
        guard editing else { return nil }
        return BoardEditing(content: c, layout: BoardLayout(stored: boardStored)) { next in
            withAnimation(motion) { boardStored = next.stored }
        }
    }

    /// The current arrangement, kept so a tap knows whether the cards are on screen.
    @State private var arrangement: ScreenLayout.Arrangement = .single

    var body: some View {
        GeometryReader { geo in
            let screen = ScreenLayout(size: geo.size, fold: foldFrame(geo))
            ScrollViewReader { proxy in
                Group {
                    switch screen.arrangement {
                    case .single: singleColumn(screen, proxy)
                    case .columns: columns(screen, proxy)
                    case .tabletop: tabletop(screen, proxy)
                    }
                }
                .animation(motion, value: screen)
                .onChange(of: screen.arrangement, initial: true) { _, next in
                    arrangement = next
                    if next != .single { showsReturn = false }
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
                .resetHomeDialog(isPresented: $confirmReset) {
                    withAnimation(motion) {
                        boardStored = BoardLayout.standard.stored
                        cardsStored = CardLayout.standard.stored
                    }
                }
            }
        }
        // Names the screen for VoiceOver; the bar itself shows the wordmark or the pump data line.
        .navigationTitle("Home")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                if editing {
                    Text("Edit Home")
                        .font(.body.weight(.semibold))
                        .foregroundStyle(Palette.textPrimary)
                        .accessibilityAddTraits(.isHeader)
                } else if model.demoMode {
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
            ToolbarItem(placement: .topBarLeading) {
                // Edit sits opposite the gear, clear of the tab bar at Home's first resting position.
                if !editing && model.display != nil && !nothingConnected {
                    Button("Edit") { withAnimation(motion) { editing = true } }
                        .tint(Palette.accent)
                        .accessibilityLabel("Edit Home")
                }
            }
            ToolbarItem(placement: .topBarTrailing) {
                if editing {
                    Button("Done") { withAnimation(motion) { editing = false } }
                        .font(.body.weight(.semibold))
                        .tint(Palette.accent)
                } else {
                    SettingsButton()
                }
            }
        }
        .modifier(CompactBarEdge())
        // Split: two scroll views sit under the bar, and only the first would colour
        // it, so the bar keeps its own background across the whole width.
        .toolbarBackground(arrangement == .single ? .automatic : .visible, for: .navigationBar)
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

    // MARK: arrangements

    /// Where a half-open foldable bends, from iOS 27.1. None while flat or closed.
    private func foldFrame(_ geo: GeometryProxy) -> CGRect? {
        if #available(iOS 27.1, *) {
            return geo.reservedRegions(kind: .division).first?.frame
        }
        return nil
    }

    /// A phone held upright: the board, then the cards, in one scroll.
    private func singleColumn(_ screen: ScreenLayout, _ proxy: ScrollViewProxy) -> some View {
        ScrollView {
            VStack(spacing: Metrics.cardSpacing) {
                if let d = model.display {
                    let content = DashboardContent(input(d))
                    lead(d, content, screen, proxy: proxy)
                    details(d, content, proxy: proxy)
                } else {
                    LoadingStateView(message: "Starting")
                }
            }
            .padding(.horizontal, Metrics.pageInset)
            .padding(.bottom, Spacing.xxl * 2)
            .frame(maxWidth: screen.readableWidth)
            .frame(maxWidth: .infinity)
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
    }

    /// Wide or open: the board stays on the left, the cards scroll on the right.
    private func columns(_ screen: ScreenLayout, _ proxy: ScrollViewProxy) -> some View {
        HStack(alignment: .top, spacing: screen.gap) {
            pane {
                if let d = model.display {
                    lead(d, DashboardContent(input(d)), screen, proxy: proxy)
                } else {
                    LoadingStateView(message: "Starting")
                }
            }
            .frame(width: screen.first)

            pane {
                if let d = model.display {
                    details(d, DashboardContent(input(d)), proxy: proxy)
                }
            }
            .frame(width: screen.second)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
    }

    /// Half open like a laptop: the values above the fold, the chart below it.
    /// The cards are off screen here, so a tap opens its card in a sheet.
    private func tabletop(_ screen: ScreenLayout, _ proxy: ScrollViewProxy) -> some View {
        VStack(spacing: 0) {
            pane {
                if let d = model.display {
                    let c = DashboardContent(input(d))
                    banners
                    glance(d, c, proxy: proxy)
                    bottomBar(c, proxy: proxy)
                } else {
                    LoadingStateView(message: "Starting")
                }
            }
            .frame(height: screen.first)

            Color.clear.frame(height: screen.gap)

            Group {
                if let d = model.display {
                    let c = DashboardContent(input(d))
                    chart(d, c, height: screen.chartHeight, proxy: proxy)
                        .padding(.horizontal, Metrics.pageInset)
                        .padding(.top, Spacing.xs)
                }
            }
            .frame(height: screen.second, alignment: .top)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
    }

    /// One scrolling pane of a split layout.
    private func pane<Content: View>(@ViewBuilder _ content: () -> Content) -> some View {
        ScrollView {
            VStack(spacing: Metrics.cardSpacing) {
                content()
            }
            .padding(.horizontal, Metrics.pageInset)
            .padding(.bottom, Spacing.xl)
        }
        .contentMargins(.top, Spacing.xs, for: .scrollContent)
        .coordinateSpace(.named(Self.space))
    }

    // MARK: the dashboard

    /// Banners, setup when nothing is connected, and the board.
    @ViewBuilder
    private func lead(_ d: DisplayModel, _ content: DashboardContent, _ screen: ScreenLayout, proxy: ScrollViewProxy) -> some View {
        banners
        if nothingConnected {
            setupCards
        }

        overview(d, content, chartHeight: screen.chartHeight, proxy: proxy)
            .id(Self.overviewID)
            .background {
                GeometryReader { g in
                    Color.clear.preference(key: OverviewBottomKey.self,
                                           value: g.frame(in: .named(Self.space)).maxY)
                }
            }
    }

    /// The detail cards, then setup and the disclaimer.
    @ViewBuilder
    private func details(_ d: DisplayModel, _ content: DashboardContent, proxy: ScrollViewProxy) -> some View {
        let present = content.cards.map(\.id)
        let shown = layout.shown(among: present).compactMap { id in content.cards.first { $0.id == id } }
        let hiddenCount = layout.hiddenCards(among: present).count

        Text("Details")
            .textRole(.label)
            .accessibilityAddTraits(.isHeader)
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)

        ForEach(shown) { card in
            let at = shown.firstIndex { $0.id == card.id } ?? 0
            if editing {
                // The header alone: hold to lift it, drop it on the card whose place it takes, tap for the other moves.
                let ids = shown.map(\.id)
                DetailCardView(card: card, expanded: false, highlighted: false, collapsible: false, editing: true) {}
                    .editingOnHome(
                        label: "\(card.title) card",
                        payload: HomeDrag.card + card.id.rawValue,
                        radius: Metrics.cardRadius,
                        canUp: at > 0,
                        canDown: at < shown.count - 1,
                        onUp: { changeLayout { $0.moveShown(card.id, to: at - 1, among: present) } },
                        onDown: { changeLayout { $0.moveShown(card.id, to: at + 1, among: present) } },
                        onRemove: { changeLayout { $0.setHidden(card.id, true) } },
                        accepts: { payload in
                            guard let raw = HomeDrag.id(payload, of: HomeDrag.card), let id = DashboardContent.CardID(rawValue: raw) else { return false }
                            return ids.contains(id) && id != card.id
                        },
                        onDrop: { payload in
                            guard let raw = HomeDrag.id(payload, of: HomeDrag.card), let id = DashboardContent.CardID(rawValue: raw) else { return }
                            changeLayout { $0.moveShown(id, to: at, among: present) }
                        }
                    ) {
                        Button("Move up", systemImage: "arrow.up") { changeLayout { $0.moveShown(card.id, to: at - 1, among: present) } }
                            .disabled(at == 0)
                        Button("Move down", systemImage: "arrow.down") { changeLayout { $0.moveShown(card.id, to: at + 1, among: present) } }
                            .disabled(at >= shown.count - 1)
                        Button("Hide from Home", systemImage: "minus.circle", role: .destructive) { changeLayout { $0.setHidden(card.id, true) } }
                    }
                    .id(card.id.rawValue)
            } else {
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
        }

        if editing {
            let choices = layout.hiddenCards(among: present).map { AddChoice(id: $0.rawValue, title: content.card($0)?.title ?? $0.title) }
            AddButton(what: "a card", choices: choices) { raw in
                if let id = DashboardContent.CardID(rawValue: raw) { changeLayout { $0.setHidden(id, false) } }
            }
            .frame(maxWidth: .infinity)

            Button("Reset to default") { confirmReset = true }
                .font(.callout)
                .tint(Palette.accent)
                .frame(maxWidth: .infinity, minHeight: 44)
                .disabled(layout.isStandard && BoardLayout(stored: boardStored).isStandard)
        } else if hiddenCount > 0 {
            Button { withAnimation(motion) { editing = true } } label: {
                Label(hiddenCount == 1 ? "1 card hidden · Edit Home" : "\(hiddenCount) cards hidden · Edit Home",
                      systemImage: "minus.circle")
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
    private func overview(_ d: DisplayModel, _ c: DashboardContent, chartHeight: Double, proxy: ScrollViewProxy) -> some View {
        VStack(spacing: 0) {
            glance(d, c, proxy: proxy)
            chart(d, c, height: chartHeight, proxy: proxy)
                .padding(.bottom, Spacing.s)
            bottomBar(c, proxy: proxy)
        }
    }

    /// The large tiles, the top bar and the glucose reading.
    private func glance(_ d: DisplayModel, _ c: DashboardContent, proxy: ScrollViewProxy) -> some View {
        let edit = boardEdit(c)
        return VStack(spacing: 0) {
            if !c.largeTiles.isEmpty {
                GlanceTiles(items: c.largeTiles, onOpen: { open($0, proxy) }, onToggle: switchTile, edit: edit)
                    .padding(.bottom, Spacing.xs)
            }
            if let edit {
                AddRow(title: "Large tiles", choices: edit.addable) { edit.add($0, to: .large) }
            }

            if !c.topBar.isEmpty {
                BarStack(items: c.topBar, onOpen: { open($0, proxy) }, onToggle: switchTile, edit: edit, place: .top)
                    .padding(.bottom, Spacing.xs)
                    .barRule(.bottom)
            }
            if let edit {
                AddRow(title: "Top bar", choices: edit.addable) { edit.add($0, to: .top) }
            }

            GlucoseHeroView(display: d) { open(.glucose, proxy) }
                .padding(.vertical, Spacing.s)
        }
    }

    private func chart(_ d: DisplayModel, _ c: DashboardContent, height: Double, proxy: ScrollViewProxy) -> some View {
        GlucoseChartView(
            display: d, hours: model.chartHours, chartHeight: CGFloat(height), showsTitle: false,
            showsKey: false, showMmol: showMmol,
            onWindowChange: { model.changeWindow(hours: $0) },
            onOpenEvents: c.card(.events) == nil ? nil : { open(.events, proxy) }
        )
    }

    @ViewBuilder
    private func bottomBar(_ c: DashboardContent, proxy: ScrollViewProxy) -> some View {
        let edit = boardEdit(c)
        if !c.bottomBar.isEmpty {
            BarStack(items: c.bottomBar, onOpen: { open($0, proxy) }, onToggle: switchTile, edit: edit, place: .bottom)
                .padding(.vertical, Spacing.xs)
                .barRule(.top)
                .barRule(.bottom)
        }
        if let edit {
            AddRow(title: "Bottom bar", choices: edit.addable) { edit.add($0, to: .bottom) }
                .padding(.top, Spacing.xs)
        }
    }

    // MARK: navigation within the page

    /// Opens a card (never closing another), brings its heading into view and marks it briefly.
    /// A card the user hid opens in a sheet instead, so a chip never leads nowhere.
    /// So does every card in tabletop, where the cards are not on screen.
    private func open(_ id: DashboardContent.CardID, _ proxy: ScrollViewProxy) {
        if editing { return }
        if layout.isHidden(id) || arrangement == .tabletop {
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

    /// Long-press on a card: move it among the shown cards, hide it, or edit Home in place.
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
        Button("Hide from Home", systemImage: "minus.circle", role: .destructive) {
            changeLayout { $0.setHidden(id, true) }
        }
        Divider()
        Button("Edit Home", systemImage: "slider.horizontal.3") { withAnimation(motion) { editing = true } }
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
                    if layout.isHidden(id) {
                        Button("Show on Home") {
                            changeLayout { $0.setHidden(id, false) }
                            revealAfterSheet = id
                            sheetCard = nil
                        }
                        .buttonStyle(.bordered)
                        .controlSize(.large)
                        .tint(Palette.accent)
                    }
                }
                .padding(.horizontal, Metrics.pageInset)
                .padding(.vertical, Spacing.s)
            }
            .background(Palette.page)
            .demoBanner()
            .navigationTitle(layout.isHidden(id) ? "Hidden from Home" : "Details")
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
        // Only once the app cannot sign back in by itself; while it is trying,
        // the small "Signing back in" note shows instead.
        if model.tandemNeedsSignIn && model.autoSignInFailed && !model.backgroundSignIn {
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
            detail: "Sign in on Tandem's own page. Your password goes only to Tandem, and is kept in this iPhone's secure storage so PumpDash can sign back in for you.",
            buttonTitle: "Sign in with Tandem"
        ) { model.showTandemSignIn = true }
    }
}
