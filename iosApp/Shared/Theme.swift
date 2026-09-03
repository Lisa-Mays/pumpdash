import SwiftUI

/// Colour decisions come from the shared module as zone / level names; this
/// maps them to colours in one place.
enum Theme {
    static func zoneColor(_ zone: String) -> Color {
        switch zone {
        case "UrgentLow": return Color(red: 0.86, green: 0.15, blue: 0.15)
        case "Low": return Color(red: 0.93, green: 0.45, blue: 0.20)
        case "InRange": return Color(red: 0.20, green: 0.66, blue: 0.40)
        case "High": return Color(red: 0.93, green: 0.70, blue: 0.20)
        case "UrgentHigh": return Color(red: 0.86, green: 0.30, blue: 0.15)
        default: return .secondary
        }
    }

    static func levelColor(_ level: String) -> Color {
        switch level {
        case "Danger": return Color(red: 0.86, green: 0.15, blue: 0.15)
        case "Warn": return Color(red: 0.93, green: 0.60, blue: 0.20)
        default: return .primary
        }
    }

    static func markerColor(_ type: String) -> Color {
        switch type {
        case "Food": return .blue
        case "Correction": return .purple
        case "AutoCorrection": return .teal
        case "Suspend": return .gray
        case "SiteChange": return .orange
        default: return .secondary
        }
    }

    static func markerSymbol(_ type: String) -> String {
        switch type {
        case "Food": return "fork.knife"
        case "Correction": return "syringe"
        case "AutoCorrection": return "wand.and.stars"
        case "Suspend": return "pause.circle"
        case "SiteChange": return "bandage"
        default: return "circle"
        }
    }
}
