import SwiftUI

/// Demo Mode's bar: full width, solid violet, pinned under the navigation bar
/// of every screen while the app shows sample data. It never scrolls away and
/// cannot be dismissed; the only way to remove it is to turn Demo Mode off in
/// Settings. Violet is used for nothing else, so it cannot be read as a
/// glucose zone or a warning.
struct DemoBanner: View {
    var body: some View {
        // Side by side where it fits, stacked at large text sizes.
        ViewThatFits(in: .horizontal) {
            HStack(spacing: Spacing.s) { parts }
            VStack(spacing: Spacing.tight) { parts }
        }
        .foregroundStyle(Palette.onDemo)
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity, minHeight: 40)
        .padding(.horizontal, Metrics.pageInset)
        .padding(.vertical, Spacing.xxs)
        .background(Palette.demo)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Demo Mode. Every value shown is sample data, not a real reading.")
    }

    @ViewBuilder
    private var parts: some View {
        Text("DEMO")
            .font(.title3.weight(.heavy))
            .tracking(3)
            .fixedSize()
        Text("Sample data · not real readings")
            .font(.subheadline.weight(.semibold))
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// The DEMO chip beside the glucose number, so the hero alone (a screenshot,
/// a glance) still says the value is sample data.
struct DemoTag: View {
    var body: some View {
        StatusChip(text: "Demo", systemImage: "theatermasks.fill",
                   foreground: Palette.onDemo, background: Palette.demo)
    }
}

private struct DemoBannerInset: ViewModifier {
    @EnvironmentObject private var model: AppModel

    func body(content: Content) -> some View {
        content.safeAreaInset(edge: .top, spacing: 0) {
            if model.demoMode {
                DemoBanner()
            }
        }
    }
}

extension View {
    /// Pins the DEMO bar under this screen's navigation bar while Demo Mode is on.
    func demoBanner() -> some View {
        modifier(DemoBannerInset())
    }
}
