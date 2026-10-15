import SwiftUI

/// A small neutral tag beside a value, such as "Est." for a value projected
/// from the pump's last report rather than reported by it.
struct TagBadge: View {
    let text: String

    var body: some View {
        Text(text)
            .font(.caption.weight(.semibold))
            .textCase(.uppercase)
            .tracking(0.4)
            .foregroundStyle(Palette.textPrimary)
            .padding(.horizontal, Spacing.xxs + Spacing.tight)
            .padding(.vertical, Spacing.tight)
            .background(Palette.elevated, in: RoundedRectangle(cornerRadius: Metrics.chipRadius - 2, style: .continuous))
            .fixedSize()
    }
}

/// A shared Warn/Danger tier in words with an icon, never colour alone.
struct LevelTag: View {
    let word: String
    /// Danger rather than Warn.
    let critical: Bool

    var body: some View {
        Label(word, systemImage: critical ? "exclamationmark.triangle.fill" : "exclamationmark.circle.fill")
            .font(.caption.weight(.semibold))
            .foregroundStyle(critical ? Palette.critical : Palette.caution)
            .fixedSize()
    }
}

extension LevelTag {
    init(word: String, level: PumpStatusContent.Level) {
        self.init(word: word, critical: level == .danger)
    }
}

/// An event marker: one symbol per event type, the same on the chart and in
/// History, so the shape alone tells the events apart. Lists draw it
/// monochrome; the chart tints it as the desktop board does (insulin in data
/// blue, a suspend in critical red, a site change in teal) so it reads at a
/// glance. The colour only repeats what the shape already says.
struct EventMarkerGlyph: View {
    let type: String
    var tinted = false

    var body: some View {
        Image(systemName: HistoryContent.symbol(for: type))
            .foregroundStyle(tinted ? Self.tint(for: type) : Palette.marker)
            .accessibilityHidden(true)
    }

    static func tint(for type: String) -> Color {
        switch type {
        case "Suspend": return Palette.critical
        case "SiteChange": return Palette.teal
        default: return Palette.accent
        }
    }
}
