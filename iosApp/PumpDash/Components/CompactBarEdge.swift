import SwiftUI

/// The navigation bar over a tab never shows content through it. At rest it is
/// the page itself, so nothing separates it from the content. Once content
/// scrolls beneath, the page colour fills it; on iOS 26 a soft scroll edge
/// fades content out as it reaches the bar instead of cutting it off.
struct CompactBarEdge: ViewModifier {
    @ViewBuilder
    func body(content: Content) -> some View {
        let barred = content.toolbarBackground(Palette.page, for: .navigationBar)
        if #available(iOS 26.0, *) {
            barred.scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            barred
        }
    }
}
