import SwiftUI
import UIKit

/// Every colour PumpDash draws with. Nothing outside this file names a hex value.
///
/// Clinical futurism on OLED black, matching the desktop board: a true-black
/// page, near-black opaque surfaces with thin neutral edges, and three accents
/// with fixed jobs.
///   data blue      things that can be tapped, and non-glucose data (basal)
///   clinical teal  glucose in range
///   caution amber  delayed or old data, a high reading, a low battery
///   critical red   urgent low, a very low battery or reservoir, failures
/// Glucose zones keep their meaning; their colours are derived from these
/// accents and separated for red-green colour vision, and urgent zones also
/// differ by shape (a solid chip), never by colour alone.
///
/// The app runs in dark mode. Light values are kept so it still renders if
/// that is ever turned off. Increase Contrast gets its own variants. Data never
/// sits on a material, blur or gradient fill: only navigation does.
enum Palette {

    // MARK: brand tokens

    /// Data blue: interactive tint, selection, basal.
    static let accent = dynamic(light: 0x0A6FC2, dark: 0x40A9F5, lightHighContrast: 0x075A9E, darkHighContrast: 0x6BBDF8)
    /// Clinical teal.
    static let teal = dynamic(light: 0x0B7564, dark: 0x35BFA4, lightHighContrast: 0x075A4D, darkHighContrast: 0x5ED3BB)
    /// Caution amber: old or delayed data, warnings that are not glucose zones.
    static let caution = dynamic(light: 0x8A5800, dark: 0xF0B65B, lightHighContrast: 0x6B4400, darkHighContrast: 0xF6C97D)
    /// Critical red: failures and danger tiers that are not glucose zones.
    static let critical = dynamic(light: 0xA10F1B, dark: 0xE66C75, lightHighContrast: 0x7F0A14, darkHighContrast: 0xF08A92)

    // MARK: surfaces

    /// The page behind everything, and behind the navigation and status bars.
    static let page = dynamic(light: 0xF2F2F7, dark: 0x000000, lightHighContrast: 0xE5E5EA, darkHighContrast: 0x000000)
    /// Primary surface: every card that holds medical data. Opaque.
    static let card = dynamic(light: 0xFFFFFF, dark: 0x0B0C0F, lightHighContrast: 0xFFFFFF, darkHighContrast: 0x111317)
    /// Elevated surface: tags, badges, meter tracks, overlays on a card.
    static let elevated = dynamic(light: 0xF2F2F7, dark: 0x1A1C21, lightHighContrast: 0xE5E5EA, darkHighContrast: 0x24272D)
    /// Card edge, lit from above: a little brighter at the top, fading down.
    /// This is the only "light" in the interface.
    static let edgeHighlight = dynamic(light: 0xDADCE3, dark: 0x232428, lightHighContrast: 0xB8B8C0, darkHighContrast: 0x45484F)
    static let edgeShade = dynamic(light: 0xE8E9EE, dark: 0x1A1B1F, lightHighContrast: 0xC6C6CC, darkHighContrast: 0x34363C)
    /// Chart grid lines and dividers.
    static let gridLine = dynamic(light: 0xE3E3E8, dark: 0x1C1F24, lightHighContrast: 0xC6C6CC, darkHighContrast: 0x34373E)

    /// A surface tinted toward data blue, and its edge: the IOB pill and the
    /// selected chart window, as on the desktop board.
    static let accentSurface = dynamic(light: 0xE6F1FA, dark: 0x0B161D, lightHighContrast: 0xD6E8F6, darkHighContrast: 0x0F1D27)
    static let accentEdge = dynamic(light: 0x9CC6E8, dark: 0x1D4459, lightHighContrast: 0x5E9CCF, darkHighContrast: 0x2E6A8A)

    // MARK: text

    static let textPrimary = dynamic(light: 0x111418, dark: 0xF1F5F9, lightHighContrast: 0x000000, darkHighContrast: 0xFFFFFF)
    static let textSecondary = dynamic(light: 0x5A6472, dark: 0x95A4B7, lightHighContrast: 0x3E4651, darkHighContrast: 0xB4C1D1)
    /// Decorative only (chevrons, separators): never the only carrier of meaning.
    static let textTertiary = dynamic(light: 0x8A93A0, dark: 0x6E7D90, lightHighContrast: 0x6B7380, darkHighContrast: 0x8D9BAE)

    // MARK: status surfaces

    /// Caution banner surface: the card tinted 14% toward caution amber. Opaque.
    static let cautionSurface = dynamic(light: 0xFFF3D6, dark: 0x2B241A, lightHighContrast: 0xFFE9B3, darkHighContrast: 0x312C25)
    /// Critical banner surface: the card tinted 14% toward critical red. Opaque.
    static let criticalSurface = dynamic(light: 0xFDE7E9, dark: 0x2A191D, lightHighContrast: 0xFAD3D7, darkHighContrast: 0x302428)

    // MARK: chart

    /// Basal lane: data blue, as non-glucose data.
    static let basal = accent
    /// Event markers in History and the Events card: monochrome, told apart by
    /// symbol. The chart tints the same symbols from the accents (EventMarkerGlyph).
    static let marker = textSecondary
    /// The glucose line between zone-coloured points.
    static let glucoseLine = dynamic(light: 0x5A6472, dark: 0x8C9BAE, lightHighContrast: 0x3E4651, darkHighContrast: 0xB4C1D1)

    // MARK: Demo Mode

    /// Demo Mode's bar and tag: violet, a colour nothing else in the app uses,
    /// so sample data can never be read as a glucose zone, a warning or a
    /// failure. Text on it is [onDemo]: 10.4:1 in dark mode, 7.7:1 in light.
    static let demo = dynamic(light: 0x5B32C7, dark: 0xC4A8FF, lightHighContrast: 0x45229F, darkHighContrast: 0xD7C4FF)
    static let onDemo = dynamic(light: 0xFFFFFF, dark: 0x000000)

    // MARK: Tip Jar art

    /// The Tip Jar's four characters (TipIcons.swift). Decorative only: they
    /// appear on the Tip Jar screen and nowhere near health data, so they
    /// borrow none of the accents' meanings and stay the same in light and
    /// dark mode. Same values as the Android app's TipArtColors.
    enum TipArt {
        static let ink = Palette.fixed(0x3A2418)
        static let cheek = Palette.fixed(0xFF8FA3)
        static let shine = Palette.fixed(0xFFFFFF)
        static let steam = Palette.fixed(0xD7DEE8)
        static let cupBody = Palette.fixed(0xF3E6D3)
        static let cupSleeve = Palette.fixed(0xC98A55)
        static let cupLid = Palette.fixed(0xFFFDF8)
        static let mugBody = Palette.fixed(0x9DB8FF)
        static let mugRim = Palette.fixed(0xC9D7FF)
        static let coffee = Palette.fixed(0x6B4226)
        static let bunTop = Palette.fixed(0xF2B45A)
        static let bunBottom = Palette.fixed(0xE9A445)
        static let seed = Palette.fixed(0xFFF4D6)
        static let lettuce = Palette.fixed(0x7ED957)
        static let tomato = Palette.fixed(0xFF6F61)
        static let cheese = Palette.fixed(0xFFD24D)
        static let patty = Palette.fixed(0x7A4A2E)
        static let heart = Palette.fixed(0xFF7A9A)
        static let heartShine = Palette.fixed(0xFFC2D1)
        static let heartCheek = Palette.fixed(0xFF4F7B)
        static let sparkle = Palette.fixed(0xFFE27A)
        /// A faint patch of floor under the burger as it hops.
        static let ground = Color.white.opacity(0.07)
    }

    // MARK: glucose zones

    /// The colours for one glucose zone.
    struct Zone {
        /// Chart points, bars, chip tint.
        let fill: Color
        /// Text in the zone's colour (the big number, the zone word).
        let ink: Color
        /// Background of a solid chip, used for urgent zones.
        let solid: Color
        /// Text on [solid].
        let onSolid: Color
        /// Urgent zones get a solid chip rather than a tinted one, so they
        /// differ by shape and fill as well as by hue.
        let isUrgent: Bool
    }

    /// Zone by the name the shared module sends ("UrgentLow" ... "UrgentHigh", or "Unknown").
    static func zone(_ name: String) -> Zone {
        switch name {
        case "UrgentLow": return urgentLow
        case "Low": return low
        case "InRange": return inRange
        case "High": return high
        case "UrgentHigh": return urgentHigh
        default: return unknown
        }
    }

    private static let onSolidDark = dynamic(light: 0xFFFFFF, dark: 0x000000)

    /// Critical red.
    static let urgentLow = zoneColors(light: (0xB8121F, 0xA10F1B), dark: 0xE66C75, darkHC: 0xF08A92, lightHC: 0x7F0A14, urgent: true)
    /// A lighter red: the same family as urgent low, clearly apart from it.
    static let low = zoneColors(light: (0xE0353B, 0xC42127), dark: 0xF59AA0, darkHC: 0xF9B5B9, lightHC: 0x9A1218, urgent: false)
    /// Clinical teal.
    static let inRange = zoneColors(light: (0x12957F, 0x0B7564), dark: 0x35BFA4, darkHC: 0x5ED3BB, lightHC: 0x075A4D, urgent: false)
    /// Caution amber.
    static let high = zoneColors(light: (0xE9A800, 0x8A5800), dark: 0xF0B65B, darkHC: 0xF6C97D, lightHC: 0x6B4400, urgent: false)
    /// Deep orange: apart from amber in lightness as well as hue.
    static let urgentHigh = zoneColors(light: (0xD46A00, 0xA04E00), dark: 0xE8792F, darkHC: 0xF08F4C, lightHC: 0x7D3C00, urgent: true)

    /// No reading, or a zone name this build does not know.
    static let unknown = Zone(fill: textSecondary, ink: textSecondary, solid: elevated, onSolid: textPrimary, isUrgent: false)

    private static func zoneColors(light: (fill: UInt32, ink: UInt32), dark: UInt32, darkHC: UInt32, lightHC: UInt32, urgent: Bool) -> Zone {
        Zone(
            fill: dynamic(light: light.fill, dark: dark, lightHighContrast: light.ink, darkHighContrast: darkHC),
            ink: dynamic(light: light.ink, dark: dark, lightHighContrast: lightHC, darkHighContrast: darkHC),
            solid: dynamic(light: light.ink, dark: dark, lightHighContrast: lightHC, darkHighContrast: darkHC),
            onSolid: onSolidDark,
            isUrgent: urgent
        )
    }

    // MARK: device and data-age levels

    /// Level by the name the shared module sends ("Ok", "Warn", "Danger").
    static func level(_ name: String) -> Color {
        switch name {
        case "Danger": return critical
        case "Warn": return caution
        default: return textPrimary
        }
    }

    /// An AgeTier as a colour: the app's green (the in-range teal) while fresh,
    /// caution yellow while aging, critical red once old.
    static func age(_ tier: AgeTier) -> Color {
        switch tier {
        case .fresh: return teal
        case .aging: return caution
        case .old: return critical
        }
    }

    // MARK: construction

    /// A colour that is the same in every appearance.
    fileprivate static func fixed(_ rgb: UInt32) -> Color {
        Color(uiColor: UIColor(rgb: rgb))
    }

    /// A colour that follows light/dark mode and Increase Contrast.
    static func dynamic(light: UInt32, dark: UInt32, lightHighContrast: UInt32? = nil, darkHighContrast: UInt32? = nil) -> Color {
        Color(uiColor: UIColor { traits in
            let highContrast = traits.accessibilityContrast == .high
            if traits.userInterfaceStyle == .dark {
                return UIColor(rgb: highContrast ? (darkHighContrast ?? dark) : dark)
            }
            return UIColor(rgb: highContrast ? (lightHighContrast ?? light) : light)
        })
    }
}

private extension UIColor {
    convenience init(rgb: UInt32) {
        self.init(
            red: CGFloat((rgb >> 16) & 0xFF) / 255,
            green: CGFloat((rgb >> 8) & 0xFF) / 255,
            blue: CGFloat(rgb & 0xFF) / 255,
            alpha: 1
        )
    }
}
