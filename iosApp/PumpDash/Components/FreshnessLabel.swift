import SwiftUI

/// How old a piece of data is. One look everywhere: grey with a clock while
/// current, caution amber once it is delayed, the shared upload tier's colour
/// and icon once uploads are late, and muted grey with a dash when there is
/// nothing to date. A refresh in progress adds a spinner and never hides the age.
struct FreshnessLabel: View {
    enum Kind: Equatable {
        case current
        /// Last known values, not current.
        case stale
        /// Uploads are late: the shared tier, Warn or Danger.
        case late(critical: Bool)
        /// Nothing to date: no data, or not checked yet.
        case unavailable
        /// Coloured by the shared AgeTier: green, yellow or red.
        case age(AgeTier)
    }

    let text: String
    var kind: Kind = .current
    var refreshing: Bool = false
    var alignment: TextAlignment = .leading

    private var color: Color {
        switch kind {
        case .current, .unavailable: return Palette.textSecondary
        case .stale: return Palette.caution
        case .late(let critical): return critical ? Palette.critical : Palette.caution
        case .age(let tier): return Palette.age(tier)
        }
    }

    private var symbol: String {
        switch kind {
        case .unavailable: return "minus.circle"
        case .current: return "clock"
        case .stale: return "clock.badge.exclamationmark"
        case .late(let critical): return critical ? "exclamationmark.triangle.fill" : "exclamationmark.circle.fill"
        case .age(.fresh): return "clock"
        case .age(.aging): return "clock.badge.exclamationmark"
        case .age(.old): return "exclamationmark.triangle.fill"
        }
    }

    /// With no age yet, a refresh in progress says so in words.
    private var shownText: String {
        text.isEmpty && refreshing ? "Refreshing" : text
    }

    var body: some View {
        HStack(spacing: Spacing.xxs) {
            if refreshing {
                ProgressView()
                    .controlSize(.small)
                    .tint(Palette.textSecondary)
                    .accessibilityLabel("Refreshing")
                    // The words already say it when there is no age yet.
                    .accessibilityHidden(text.isEmpty)
            } else if !shownText.isEmpty {
                Image(systemName: symbol)
                    .imageScale(.small)
                    .accessibilityHidden(true)
            }
            if !shownText.isEmpty {
                Text(shownText)
                    .multilineTextAlignment(alignment)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .textRole(.caption, color: color)
    }
}

extension FreshnessLabel.Kind {
    /// The shared module's per-source state, in this label's look.
    init(_ freshness: SourceFreshness) {
        switch freshness {
        case .fresh: self = .current
        case .delayed: self = .stale
        case .unavailable: self = .unavailable
        }
    }
}
