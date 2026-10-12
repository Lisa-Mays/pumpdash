import SwiftUI

/// The navigation bar over a tab never shows content through it. At rest it is
/// the page itself, so nothing separates it from the content. Once content
/// scrolls beneath, the page colour fills it, with the system hairline as the
/// only depth cue; on iOS 26 a hard scroll edge also cuts cards off cleanly
/// under the bar instead of blurring them behind its buttons.
struct CompactBarEdge: ViewModifier {
    @ViewBuilder
    func body(content: Content) -> some View {
        let barred = content.toolbarBackground(Palette.page, for: .navigationBar)
        if #available(iOS 26.0, *) {
            barred.scrollEdgeEffectStyle(.hard, for: .top)
        } else {
            barred
        }
    }
}
