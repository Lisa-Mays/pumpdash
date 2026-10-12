import SwiftUI

/// One device or event fact in a list: icon, title (and a line under it),
/// then the value with its tag and detail. The value moves under the title
/// when the row is too narrow or the text too large, so nothing is cut off.
struct InfoRow: View {
    let symbol: String
    let title: String
    var subtitle: String? = nil
    var value: String? = nil
    var valueColor: Color = Palette.textPrimary
    var badge: String? = nil
    var levelWord: String? = nil
    var levelIsCritical: Bool = false
    var valueDetail: String? = nil
    let spokenLabel: String

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: Spacing.s) {
            Image(systemName: symbol)
                .foregroundStyle(Palette.marker)
                .frame(width: 24)
                .accessibilityHidden(true)
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline, spacing: Spacing.s) {
                    titleBlock
                    Spacer(minLength: Spacing.s)
                    valueBlock(alignment: .trailing)
                }
                VStack(alignment: .leading, spacing: Spacing.xxs) {
                    titleBlock
                    valueBlock(alignment: .leading)
                }
            }
        }
        .padding(.vertical, Spacing.tight)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spokenLabel)
    }

    private var titleBlock: some View {
        VStack(alignment: .leading, spacing: Spacing.tight) {
            Text(title)
                .textRole(.body)
                .fixedSize(horizontal: false, vertical: true)
            if let subtitle, !subtitle.isEmpty {
                Text(subtitle)
                    .textRole(.callout)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    @ViewBuilder
    private func valueBlock(alignment: HorizontalAlignment) -> some View {
        if value != nil || levelWord != nil || valueDetail != nil {
            VStack(alignment: alignment, spacing: Spacing.tight) {
                if let value {
                    HStack(alignment: .firstTextBaseline, spacing: Spacing.xxs) {
                        Text(value)
                            .textRole(.metricInline, color: valueColor)
                            .multilineTextAlignment(alignment == .trailing ? .trailing : .leading)
                            .fixedSize(horizontal: false, vertical: true)
                        if let badge {
                            TagBadge(text: badge)
                        }
                    }
                }
                if let levelWord {
                    LevelTag(word: levelWord, critical: levelIsCritical)
                }
                if let valueDetail {
                    Text(valueDetail)
                        .textRole(.caption)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
        }
    }
}
