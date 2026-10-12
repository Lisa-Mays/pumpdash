import SwiftUI

/// The opaque surface every piece of medical data sits on: the primary
/// surface, the shared padding and radius, and the lit hairline edge. No
/// material, blur or gradient fill, so contrast is the same whatever is
/// behind it and whatever Reduce Transparency is set to.
struct DataCard<Content: View>: View {
    private let padding: CGFloat
    private let alignment: HorizontalAlignment
    private let content: Content

    init(
        padding: CGFloat = Metrics.cardPadding,
        alignment: HorizontalAlignment = .leading,
        @ViewBuilder content: () -> Content
    ) {
        self.padding = padding
        self.alignment = alignment
        self.content = content()
    }

    var body: some View {
        VStack(alignment: alignment, spacing: Metrics.headerSpacing) {
            content
        }
        .frame(maxWidth: .infinity, alignment: Alignment(horizontal: alignment, vertical: .center))
        .padding(padding)
        .surface(.card)
    }
}
