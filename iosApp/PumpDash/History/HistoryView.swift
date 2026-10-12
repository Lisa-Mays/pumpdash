import SwiftUI
import PumpDashCore

/// History: the pump's events of the last 24 hours, newest first, each at its
/// own time: meal and correction boluses, Control-IQ corrections, suspends and
/// site changes, plus a running extended bolus and the latest site, sensor and
/// charge. All of it comes from the shared event log; what it says is decided
/// in HistoryContent.
struct HistoryView: View {
    @EnvironmentObject private var model: AppModel

    private var pumpConnected: Bool {
        (model.display?.pumpConfigured ?? false) || model.tandemSignedIn
    }

    var body: some View {
        Group {
            if let d = model.display, pumpConnected {
                list(HistoryContent(HistoryContent.Input(d)))
            } else if model.display != nil {
                ScrollView {
                    TandemSetupCard()
                        .padding(.horizontal, Metrics.pageInset)
                        .padding(.top, Spacing.xs)
                }
                .background(Palette.page)
                .modifier(CompactBarEdge())
            } else {
                LoadingScreen(message: "Loading pump events")
            }
        }
        .navigationTitle("History")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                SettingsButton()
            }
        }
    }

    private func list(_ c: HistoryContent) -> some View {
        List {
            if let notice = c.staleNotice {
                Section {
                    Label(notice, systemImage: "clock.badge.exclamationmark")
                        .textRole(.callout, color: Palette.caution)
                        .fixedSize(horizontal: false, vertical: true)
                        .listRowBackground(Palette.cautionSurface)
                }
            }

            if let running = c.running {
                Section {
                    row(running).clinicalRow()
                } header: {
                    ListHeader(text: "Now")
                }
            }

            if c.isEmpty {
                Section {
                    EmptyStateView(
                        systemImage: "tray",
                        title: "No pump events",
                        message: "Nothing in the pump's log for the last 24 hours."
                    )
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets())
                }
            }

            ForEach(c.days) { day in
                Section {
                    ForEach(day.rows) { r in
                        row(r).clinicalRow()
                    }
                } header: {
                    ListHeader(text: day.title)
                }
            }

            if !c.latest.isEmpty {
                Section {
                    ForEach(c.latest) { r in
                        row(r).clinicalRow()
                    }
                } header: {
                    ListHeader(text: "Latest changes")
                }
            }

            Section {
                ListFooter(text: c.footer)
                    .listRowBackground(Color.clear)
            }
        }
        .clinicalList()
        .refreshable { await model.refresh(force: true) }
    }

    /// Event or change as an info row: what happened and its amounts, then when.
    private func row(_ r: HistoryContent.Row) -> InfoRow {
        InfoRow(
            symbol: r.symbol,
            title: r.title,
            subtitle: r.detail.isEmpty ? nil : r.detail,
            value: r.time.isEmpty ? nil : r.time,
            valueColor: Palette.textSecondary,
            spokenLabel: r.spoken
        )
    }
}

extension HistoryContent.Input {
    /// The event log and pump fields of a DisplayModel, as they come.
    init(_ d: DisplayModel) {
        self.init(
            events: d.eventLog.map {
                HistoryContent.Event(
                    epochSeconds: $0.epochSeconds,
                    type: $0.type,
                    timeText: $0.timeText,
                    dayText: $0.dayText,
                    unitsText: $0.unitsText,
                    carbsText: $0.carbsText
                )
            },
            extendedBolusText: d.extendedBolusText,
            siteAgeText: d.siteAgeText,
            cgmSessionAgeText: d.cgmSessionAgeText,
            lastChargeText: d.lastChargeText,
            pumpDataText: d.pumpDataText,
            pumpFreshness: d.pumpFreshness,
            pumpDataClockText: d.pumpDataClockText
        )
    }
}
