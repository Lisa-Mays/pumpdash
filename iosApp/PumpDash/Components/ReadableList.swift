import SwiftUI

/// Keeps a list's rows from running the full width of a wide screen: on a
/// tablet, an open foldable or a phone on its side the rows stay at a width
/// that reads well, centred, with the page colour either side.
struct ReadableList: ViewModifier {
    func body(content: Content) -> some View {
        GeometryReader { geo in
            let screen = ScreenLayout(size: geo.size)
            content
                .frame(maxWidth: screen.readableWidth)
                .frame(maxWidth: .infinity)
                .background(Palette.page)
        }
    }
}
