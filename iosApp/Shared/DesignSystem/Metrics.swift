import CoreGraphics

/// The spacing scale: 4-point steps. Use these names, never raw numbers.
enum Spacing {
    /// Optical only: between stacked lines of text and inside small tags.
    static let tight: CGFloat = 2
    static let xxs: CGFloat = 4
    static let xs: CGFloat = 8
    static let s: CGFloat = 12
    static let m: CGFloat = 16
    static let l: CGFloat = 20
    static let xl: CGFloat = 24
    static let xxl: CGFloat = 32
}

/// Layout decisions built from the spacing scale.
enum Metrics {
    /// Left and right margin of every screen.
    static let pageInset: CGFloat = Spacing.m
    /// Inside every card.
    static let cardPadding: CGFloat = Spacing.m
    /// Between cards and between related components.
    static let cardSpacing: CGFloat = Spacing.s
    /// Between tiles or columns inside a card.
    static let tileSpacing: CGFloat = Spacing.xs
    /// Between a card's heading and its content.
    static let headerSpacing: CGFloat = Spacing.s
    /// Between a section heading and the cards under it.
    static let sectionSpacing: CGFloat = Spacing.xl

    /// Cards.
    static let cardRadius: CGFloat = 20
    /// Banners and inner panels.
    static let tileRadius: CGFloat = 16
    /// Chips and tags.
    static let chipRadius: CGFloat = 8
    /// The desktop board's pills: the top and bottom bars and the chart window.
    static let pillRadius: CGFloat = 10
    /// Hairline card edge.
    static let hairline: CGFloat = 0.5
}
