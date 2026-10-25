import SwiftUI
import PumpDashCore

/// Home pump card: how old the pump data is, then reservoir, battery and site
/// change, with Control-IQ and a running extended bolus on smaller lines.
/// Insulin on board and the pump's report time sit in the glucose card above.
/// Tapping opens the Pump tab with every pump value. What it says is decided
/// in PumpStatusContent.
struct PumpCardsView: View {
    let display: DisplayModel
    /// Selects the Pump tab.
    let onOpen: () -> Void

    var body: some View {
        let c = PumpStatusContent(PumpStatusContent.Input(display))
        Button(action: onOpen) {
            DataCard {
                header(c)
                Divider().overlay(Palette.gridLine)
                ViewThatFits(in: .horizontal) {
                    HStack(alignment: .top, spacing: Spacing.s) {
                        ForEach(c.summary) { item in
                            SummaryColumn(item: item, muted: c.isStale)
                        }
                    }
                    VStack(alignment: .leading, spacing: Spacing.s) {
                        ForEach(c.summary) { item in
                            SummaryColumn(item: item, muted: c.isStale)
                        }
                    }
                }
                if let control = c.controlNote {
                    Label(control, systemImage: "point.3.filled.connected.trianglepath.dotted")
                        .textRole(.caption)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if let note = c.summaryNote {
                    Label(note, systemImage: "timer")
                        .textRole(.caption)
                        .fixedSize(horizontal: false, vertical: true)
                }
                if let notice = c.staleNotice {
                    Label(notice, systemImage: "clock.badge.exclamationmark")
                        .textRole(.caption, color: Palette.caution)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        // A Button is already one VoiceOver element; only its label is replaced.
        .accessibilityLabel(c.spokenSummary)
        .accessibilityHint("Opens the Pump tab.")
    }

    private func header(_ c: PumpStatusContent) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: Spacing.xs) {
            Text("Pump")
                .textRole(.title)
            Spacer(minLength: Spacing.xs)
            FreshnessTag(content: c)
            Image(systemName: "chevron.right")
                .font(.footnote.weight(.semibold))
                .foregroundStyle(Palette.textTertiary)
        }
    }
}

/// Pump data freshness, from PumpStatusContent, in the shared freshness look.
struct FreshnessTag: View {
    let content: PumpStatusContent
    /// Trailing in the Home header, leading on the Pump screen.
    var alignment: TextAlignment = .trailing

    private var kind: FreshnessLabel.Kind {
        if !content.hasData { return .unavailable }
        switch content.freshnessLevel {
        case .danger: return .late(critical: true)
        case .warn: return .late(critical: false)
        case .ok: return content.isStale ? .stale : .current
        }
    }

    var body: some View {
        FreshnessLabel(text: content.freshness, kind: kind, alignment: alignment)
    }
}

/// One summary value: icon and label, the value, then its tier in words and
/// a secondary fact. Last-known values are secondary, never faded.
private struct SummaryColumn: View {
    let item: PumpStatusContent.Item
    let muted: Bool

    private var valueColor: Color {
        if item.valueIsMuted || muted { return Palette.textSecondary }
        return item.level == .ok ? Palette.textPrimary : Palette.level(item.level.rawValue)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.xxs) {
            Label {
                Text(item.label)
            } icon: {
                Image(systemName: item.symbol)
            }
            .textRole(.caption)
            HStack(alignment: .firstTextBaseline, spacing: Spacing.xxs) {
                Text(item.value)
                    .textRole(.metricCompact, color: valueColor)
                    .fixedSize(horizontal: false, vertical: true)
                if item.estimated {
                    TagBadge(text: "Est.")
                }
            }
            if let word = item.levelWord {
                LevelTag(word: word, level: item.level)
            }
            if let detail = item.detail {
                Text(detail)
                    .textRole(.caption)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

extension PumpStatusContent.Input {
    /// The pump fields of a DisplayModel, as they come.
    init(_ d: DisplayModel) {
        self.init(
            batteryText: d.batteryText,
            batteryLevel: d.batteryLevel,
            lastChargeText: d.lastChargeText,
            insulinText: d.insulinText,
            insulinLevel: d.insulinLevel,
            insulinIsEstimated: d.insulinIsEstimated,
            iobText: d.iobText,
            iobAgeTier: d.iobAgeTier,
            iobAgeText: d.iobAgeText,
            basalText: d.basalText,
            controlIqText: d.controlIqText,
            userModeText: d.userModeText,
            lastBolusText: d.lastBolusText,
            lastBolusType: d.lastBolusType,
            extendedBolusText: d.extendedBolusText,
            siteAgeText: d.siteAgeText,
            cgmSessionAgeText: d.cgmSessionAgeText,
            lastUploadText: d.lastUploadText,
            lastUploadLevel: d.lastUploadLevel,
            pumpDataText: d.pumpDataText,
            pumpDataLevel: d.pumpDataLevel,
            pumpFreshness: d.pumpFreshness,
            pumpDataClockText: d.pumpDataClockText,
            pumpDataTimeIsUpload: d.pumpDataTimeIsUpload,
            lastUploadClockText: d.lastUploadClockText,
            pumpCheckedText: d.pumpCheckedText,
            insulinAtFloor: d.insulinAtFloor,
            insulinRoundsToZero: d.insulinRoundsToZero,
            lastBolusDayText: d.lastBolusDayText,
            uploadCadenceText: d.pumpUploadCadenceText,
            uploadIntervalMinutes: Int(d.pumpUploadCadenceMinutes),
            siteDueText: d.siteDueText,
            siteDueLevel: d.siteDueLevel,
            siteDueClockText: d.siteDueClockText,
            sensorDueText: d.sensorDueText,
            sensorDueLevel: d.sensorDueLevel,
            sensorDueClockText: d.sensorDueClockText,
            siteChangeDays: Int(d.siteChangeDays),
            sensorDays: Int(d.sensorDays),
            iobClockText: d.iobClockText,
            checkedClockText: d.checkedClockText,
            pumpDataAgeTier: d.pumpDataAgeTier,
            basalIsZero: d.basalIsZero
        )
    }
}
