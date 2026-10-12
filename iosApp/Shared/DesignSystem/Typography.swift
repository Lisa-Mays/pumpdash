import SwiftUI

/// One type scale, all SF Pro, all Dynamic Type text styles. Numbers that
/// change use tabular digits so they never shift sideways. Weight is used
/// sparingly: semibold for headings and metrics, medium for labels, regular
/// for everything else.
enum Typography {
    /// The glucose number where the card is wide enough, and where it is not.
    /// Both are larger than any Dynamic Type size, so the number is fixed and
    /// the text around it scales.
    static let heroLarge: CGFloat = 88
    static let heroCompact: CGFloat = 76

    /// A number in a stat, tile, row or readout.
    static func numeral(_ style: Font.TextStyle, weight: Font.Weight = .semibold) -> Font {
        .system(style, design: .default, weight: weight).monospacedDigit()
    }
}

/// The text roles. Each sets font, colour and case together, so a role reads
/// the same on every screen.
enum TextRole {
    /// Above a group of cards: "Pump".
    case heading
    /// A card or row title: "Meal bolus".
    case title
    /// Running text.
    case body
    /// Secondary running text: a trend line, an explanation.
    case callout
    /// The small uppercase label on a card or tile: "TIME IN RANGE".
    case label
    /// Notes, footers, ages: "As of pump data 26m ago."
    case caption
    /// A card's main number: "153".
    case metric
    /// A number in a compact summary: "62%".
    case metricCompact
    /// A number in a row: "0.85 u/h", "8:00 AM".
    case metricInline
    /// The unit beside a number: "mg/dL".
    case unit

    var font: Font {
        switch self {
        case .heading: return .title3.weight(.semibold)
        case .title: return .body.weight(.medium)
        case .body: return .body
        case .callout: return .subheadline.monospacedDigit()
        case .label: return .footnote.weight(.medium)
        case .caption: return .footnote.monospacedDigit()
        case .metric: return Typography.numeral(.title)
        case .metricCompact: return Typography.numeral(.title3)
        case .metricInline: return Typography.numeral(.body, weight: .regular)
        case .unit: return .subheadline.weight(.medium)
        }
    }

    var color: Color {
        switch self {
        case .heading, .title, .body, .metric, .metricCompact, .metricInline: return Palette.textPrimary
        case .callout, .label, .caption, .unit: return Palette.textSecondary
        }
    }

    var uppercase: Bool { self == .label }
}

private struct TextRoleStyle: ViewModifier {
    let role: TextRole
    let color: Color?

    func body(content: Content) -> some View {
        content
            .font(role.font)
            .foregroundStyle(color ?? role.color)
            .textCase(role.uppercase ? .uppercase : nil)
            .tracking(role.uppercase ? 0.6 : 0)
    }
}

extension View {
    /// Font, colour and case for a text role. Pass `color` for a state colour
    /// (a zone, a warning): a `.foregroundStyle` applied afterwards would not
    /// win, because the innermost style is the one text uses.
    func textRole(_ role: TextRole, color: Color? = nil) -> some View {
        modifier(TextRoleStyle(role: role, color: color))
    }

    /// The small uppercase card label.
    func instrumentLabel() -> some View {
        textRole(.label)
    }
}
