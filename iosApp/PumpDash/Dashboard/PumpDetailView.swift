import SwiftUI
import PumpDashCore

/// The Pump tab: every pump value, grouped into Device, Insulin delivery and
/// Consumables. Reads the live DisplayModel from AppModel, so ages keep
/// counting while it is open. Informational only: nothing here can change the pump.
struct PumpDetailView: View {
    @EnvironmentObject private var model: AppModel

    /// Same rule as Home's pump section.
    private var pumpConnected: Bool {
        (model.display?.pumpConfigured ?? false) || model.tandemSignedIn
    }

    var body: some View {
        Group {
            if let d = model.display, pumpConnected {
                list(PumpStatusContent(PumpStatusContent.Input(d)), disclaimer: d.disclaimer)
            } else if model.display != nil {
                ScrollView {
                    TandemSetupCard()
                        .padding(.horizontal, Metrics.pageInset)
                        .padding(.top, Spacing.xs)
                }
                .background(Palette.page)
                .modifier(CompactBarEdge())
            } else {
                LoadingScreen(message: "Loading pump data")
            }
        }
        .navigationTitle("Pump")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                SettingsButton()
            }
        }
    }

    private func list(_ c: PumpStatusContent, disclaimer: String) -> some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: Spacing.xs) {
                    if c.showsFreshness {
                        FreshnessTag(content: c, alignment: .leading)
                    }
                    ForEach(c.timeLines, id: \.self) { line in
                        Text(line)
                            .textRole(.callout)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .padding(.vertical, Spacing.tight)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(c.spokenFreshness)
                .clinicalRow()
                if let notice = c.staleNotice {
                    Label(notice, systemImage: "clock.badge.exclamationmark")
                        .textRole(.callout, color: Palette.caution)
                        .fixedSize(horizontal: false, vertical: true)
                        .listRowBackground(Palette.cautionSurface)
                }
            }

            ForEach(c.groups) { group in
                Section {
                    ForEach(group.items) { item in
                        row(item, muted: c.isStale)
                            .clinicalRow()
                    }
                } header: {
                    ListHeader(text: group.title)
                } footer: {
                    ListFooter(text: group.footer)
                }
            }

            Section {
                Text(disclaimer)
                    .textRole(.caption)
                    .frame(maxWidth: .infinity)
                    .multilineTextAlignment(.center)
                    .listRowBackground(Color.clear)
            }
        }
        .clinicalList()
        .modifier(ReadableList())
    }

    /// Last-known values are secondary, never faded; tiers are the shared module's.
    /// A value with an age tier (IOB) is drawn in that colour instead: it says how old it is.
    private func row(_ item: PumpStatusContent.Item, muted: Bool) -> InfoRow {
        let color: Color
        if let tier = item.ageTier {
            color = Palette.age(tier)
        } else if item.valueIsMuted || (muted && !item.keepsLevelWhenStale) {
            color = Palette.textSecondary
        } else {
            color = item.level == .ok ? Palette.textPrimary : Palette.level(item.level.rawValue)
        }
        return InfoRow(
            symbol: item.symbol,
            title: item.label,
            value: item.value,
            valueColor: color,
            badge: item.estimated ? "Est." : nil,
            levelWord: item.levelWord,
            levelIsCritical: item.level == .danger,
            valueDetail: item.detail,
            spokenLabel: item.spoken
        )
    }
}
