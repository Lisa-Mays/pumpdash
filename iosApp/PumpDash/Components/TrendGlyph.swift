import SwiftUI

/// The trend arrow, drawn with SF Symbols from the shared module's trend
/// level name. "Unknown" draws nothing; a level this build does not know
/// shows the shared arrow character as it is, so a direction is never guessed.
struct TrendGlyph: View {
    let level: String
    let fallbackArrow: String
    let size: CGFloat

    var body: some View {
        Group {
            if let symbol = GlucoseHeroContent.trendSymbol(level) {
                // Double arrows overlap a little, as CGM apps draw them.
                HStack(spacing: -size * 0.32) {
                    Image(systemName: symbol.name)
                        .contentTransition(.symbolEffect(.replace))
                    if symbol.double {
                        Image(systemName: symbol.name)
                    }
                }
                .font(.system(size: size, weight: .semibold))
            } else if level != GlucoseHeroContent.unknownTrend && fallbackArrow != "?" {
                Text(fallbackArrow)
                    .font(.system(size: size, weight: .semibold))
            }
        }
        .accessibilityHidden(true)
    }
}
