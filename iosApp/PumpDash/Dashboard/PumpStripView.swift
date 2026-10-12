import SwiftUI

/// The pump row in the glucose card: insulin on board and when the pump last
/// reported, the two pump facts read together with the glucose. Values and
/// tiers come from PumpStatusContent as they are; last-known values are
/// secondary, never faded, and the age is said in words once it is late.
struct PumpStripView: View {
    let content: PumpStatusContent

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .top, spacing: Spacing.m) {
                iobColumn
                updatedColumn
            }
            VStack(alignment: .leading, spacing: Spacing.s) {
                iobColumn
                updatedColumn
            }
        }
    }

    // MARK: insulin on board

    private var iobColumn: some View {
        let item = content.strip.iob
        let split = DayStatsContent.split(item.value)
        let color = item.valueIsMuted || content.isStale ? Palette.textSecondary : Palette.textPrimary
        return VStack(alignment: .leading, spacing: Spacing.xxs) {
            Text("Insulin on board")
                .textRole(.label)
            HStack(alignment: .firstTextBaseline, spacing: Spacing.xxs) {
                Text(split.value)
                    .textRole(.metricCompact, color: color)
                    .fixedSize(horizontal: false, vertical: true)
                if let unit = split.unit, item.available {
                    Text(unit)
                        .textRole(.unit)
                }
                if item.estimated {
                    TagBadge(text: "Est.")
                }
            }
            if let detail = item.detail {
                Text(detail)
                    .textRole(.caption)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        // The age beside it says why; spoken here too, so the value is never heard as current.
        .accessibilityLabel(content.isStale && item.available ? "\(item.spoken), last known" : item.spoken)
    }

    // MARK: pump updated

    private var updatedColumn: some View {
        let s = content.strip
        let color: Color
        if s.updatedValue == PumpStatusContent.noValue {
            color = Palette.textSecondary
        } else if s.updatedWord != nil {
            color = s.updatedCritical ? Palette.critical : Palette.caution
        } else {
            color = Palette.textPrimary
        }
        return VStack(alignment: .leading, spacing: Spacing.xxs) {
            Text("Pump updated")
                .textRole(.label)
            Text(s.updatedValue)
                .textRole(.metricCompact, color: color)
                .fixedSize(horizontal: false, vertical: true)
            if let word = s.updatedWord {
                LevelTag(word: word, critical: s.updatedCritical)
            }
            if let detail = s.updatedDetail {
                Text(detail)
                    .textRole(.caption)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(s.updatedSpoken)
    }
}
