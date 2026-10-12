import SwiftUI

/// The two surfaces medical data may sit on. Both are opaque; depth comes
/// from the step in tone and a hairline edge lit from above, never from
/// shadows, glow or blur.
enum SurfaceLevel {
    /// Primary surface: cards.
    case card
    /// Elevated surface: tags, meter tracks, overlays on a card.
    case elevated

    var fill: Color {
        switch self {
        case .card: return Palette.card
        case .elevated: return Palette.elevated
        }
    }
}

private struct SurfaceStyle: ViewModifier {
    let level: SurfaceLevel
    let radius: CGFloat

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: radius, style: .continuous)
        content
            .background(level.fill, in: shape)
            .overlay {
                shape.strokeBorder(
                    LinearGradient(
                        colors: [Palette.edgeHighlight, Palette.edgeShade],
                        startPoint: .top,
                        endPoint: .bottom
                    ),
                    // A full point: on true black a hairline edge all but disappears.
                    lineWidth: 1
                )
            }
    }
}

extension View {
    /// An opaque surface with the shared corner radius and lit edge.
    func surface(_ level: SurfaceLevel = .card, radius: CGFloat = Metrics.cardRadius) -> some View {
        modifier(SurfaceStyle(level: level, radius: radius))
    }
}

/// Motion: short, smooth and only for state changes. Nothing loops, pulses
/// or moves on its own. With Reduce Motion on, changes are immediate.
enum Motion {
    static func state(reduceMotion: Bool) -> Animation? {
        reduceMotion ? nil : .smooth(duration: 0.3)
    }
}
