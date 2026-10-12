import SwiftUI

/// Colour decisions come from the shared module as zone / level names; this
/// maps them to colours in one place. The colours themselves live in Palette.
enum Theme {
    /// Text in a zone's colour: the big number, the zone word. 4.5:1 or better on cards.
    static func zoneColor(_ zone: String) -> Color {
        Palette.zone(zone).ink
    }

    /// Marks in a zone's colour: chart points, the range band, bars.
    static func zoneFill(_ zone: String) -> Color {
        Palette.zone(zone).fill
    }

    static func levelColor(_ level: String) -> Color {
        Palette.level(level)
    }

    // Event markers: see EventMarkerGlyph, shared by the chart and History.
}
