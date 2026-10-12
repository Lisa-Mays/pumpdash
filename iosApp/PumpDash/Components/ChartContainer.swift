import SwiftUI

/// A chart's card: a label and an optional control on top, the plot, then an
/// optional footer (a lane label or legend). The plot sits on the opaque card
/// surface, never on a material.
struct ChartContainer<Accessory: View, Content: View, Footer: View>: View {
    private let title: String
    /// Read by VoiceOver on the heading, ahead of the plot; the plot itself keeps the system's audio graph.
    private let summary: String?
    private let accessory: Accessory
    private let content: Content
    private let footer: Footer

    init(
        _ title: String,
        summary: String? = nil,
        @ViewBuilder accessory: () -> Accessory,
        @ViewBuilder content: () -> Content,
        @ViewBuilder footer: () -> Footer
    ) {
        self.title = title
        self.summary = summary
        self.accessory = accessory()
        self.content = content()
        self.footer = footer()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            // Title and control side by side where they fit, stacked at large text sizes.
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .center, spacing: Spacing.xs) {
                    titleText
                    Spacer(minLength: Spacing.xs)
                    accessory
                }
                VStack(alignment: .leading, spacing: Spacing.xs) {
                    titleText
                    accessory
                }
            }
            content
            footer
        }
        .padding(Metrics.cardPadding)
        .frame(maxWidth: .infinity, alignment: .leading)
        .surface(.card)
    }

    private var titleText: some View {
        Text(title)
            .textRole(.label)
            .accessibilityAddTraits(.isHeader)
            .accessibilityValue(summary ?? "")
    }
}

extension ChartContainer where Footer == EmptyView {
    init(
        _ title: String,
        summary: String? = nil,
        @ViewBuilder accessory: () -> Accessory,
        @ViewBuilder content: () -> Content
    ) {
        self.init(title, summary: summary, accessory: accessory, content: content) { EmptyView() }
    }
}
