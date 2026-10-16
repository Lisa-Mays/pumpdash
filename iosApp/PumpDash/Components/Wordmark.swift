import SwiftUI

/// The PumpDash wordmark (Assets: Wordmark, a vector), standing in for the word
/// PumpDash in a title or bar. It is sized by its capital letters, so it
/// matches text of a given size, and it reports its baseline, so it lines up
/// with text in an `HStack(alignment: .firstTextBaseline)`. VoiceOver reads it
/// as "PumpDash".
struct Wordmark: View {
    /// The height of the capital P: the cap height of the text it stands beside.
    let capHeight: CGFloat

    /// Measured from the artwork: the capitals are 0.77 of its height, and the
    /// baseline is 0.774 of the way down (the tail of the p hangs below).
    static let capFraction: CGFloat = 0.77
    static let baselineFraction: CGFloat = 0.774
    static let aspectRatio: CGFloat = 2115.0 / 429.0

    /// The cap height of the system font at `size` points (SF Pro: 0.705 of the size).
    static func capHeight(forFontSize size: CGFloat) -> CGFloat { size * 0.705 }

    private var height: CGFloat { capHeight / Self.capFraction }

    var body: some View {
        Image("Wordmark")
            .resizable()
            .aspectRatio(Self.aspectRatio, contentMode: .fit)
            // Its size follows the cap height; never wider than the space it is
            // given, keeping its shape as it narrows.
            .frame(idealWidth: height * Self.aspectRatio, maxWidth: height * Self.aspectRatio)
            .alignmentGuide(.firstTextBaseline) { d in d.height * Self.baselineFraction }
            .alignmentGuide(.lastTextBaseline) { d in d.height * Self.baselineFraction }
            .accessibilityLabel("PumpDash")
    }
}
