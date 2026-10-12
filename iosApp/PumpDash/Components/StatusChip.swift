import SwiftUI

/// A compact status word with an icon. Colour is never the only signal: the
/// word says the state, and the icon and fill style differ between states.
struct StatusChip: View {
    let text: String
    let systemImage: String
    let foreground: Color
    let background: Color

    var body: some View {
        Label {
            Text(text)
        } icon: {
            Image(systemName: systemImage)
        }
        .labelStyle(.titleAndIcon)
        .font(.caption.weight(.semibold))
        .textCase(.uppercase)
        .tracking(0.4)
        .lineLimit(1)
        .foregroundStyle(foreground)
        .padding(.horizontal, Spacing.xs)
        .padding(.vertical, Spacing.xxs)
        .background(background, in: RoundedRectangle(cornerRadius: Metrics.chipRadius, style: .continuous))
        .fixedSize()
    }
}

extension StatusChip {
    /// The hero's chip for a decided state, or nil when there is nothing to say.
    static func glucose(_ chip: GlucoseHeroContent.Chip, zoneName: String) -> StatusChip? {
        let zone = Palette.zone(zoneName)
        switch chip {
        case .none:
            return nil
        case .notLive:
            return StatusChip(text: "Not live", systemImage: "clock.badge.exclamationmark",
                              foreground: Palette.caution, background: Palette.cautionSurface)
        case .inRange:
            return StatusChip(text: "In range", systemImage: "checkmark.circle.fill",
                              foreground: zone.ink, background: zone.fill.opacity(0.16))
        case .outOfRange(let label, let urgent):
            if urgent {
                // Urgent zones: a solid chip, so they differ by fill and not only by hue.
                return StatusChip(text: label, systemImage: "exclamationmark.triangle.fill",
                                  foreground: zone.onSolid, background: zone.solid)
            }
            return StatusChip(text: label, systemImage: "exclamationmark.circle.fill",
                              foreground: zone.ink, background: zone.fill.opacity(0.16))
        }
    }
}
