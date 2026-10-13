import SwiftUI

/// Nothing to show yet, said plainly, with the one action that would change
/// that when there is one.
struct EmptyStateView: View {
    let systemImage: String
    let title: String
    let message: String
    var actionTitle: String? = nil
    var action: (() -> Void)? = nil

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            Image(systemName: systemImage)
                .font(.title3)
                .foregroundStyle(Palette.accent)
                .frame(width: 44, height: 44)
                .background(Palette.elevated, in: RoundedRectangle(cornerRadius: Metrics.chipRadius + 4, style: .continuous))
                .accessibilityHidden(true)
            Text(title)
                .textRole(.title)
            Text(message)
                .textRole(.callout)
                .fixedSize(horizontal: false, vertical: true)
            if let actionTitle, let action {
                Button(action: action) {
                    // Page-coloured (near-black) label on the accent fill: ~8:1,
                    // where the system's white-on-accent is only ~2.6:1.
                    Text(actionTitle)
                        .fontWeight(.semibold)
                        .foregroundStyle(Palette.page)
                }
                .buttonStyle(.borderedProminent)
                .tint(Palette.accent)
                // Large: a full 44-point-plus target for the one action on the card.
                .controlSize(.large)
                .padding(.top, Spacing.xxs)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(Metrics.cardPadding)
        .surface(.card)
        .accessibilityElement(children: .contain)
    }
}

/// Waiting for the first data. A spinner and one word; nothing animates beyond it.
struct LoadingStateView: View {
    var message: String = "Loading"

    var body: some View {
        VStack(spacing: Spacing.s) {
            ProgressView()
                .tint(Palette.accent)
            Text(message)
                .textRole(.caption)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, Spacing.xxl * 2)
        .accessibilityElement(children: .combine)
    }
}

/// A full screen that is only waiting: the page colour and the loading state.
struct LoadingScreen: View {
    var message: String = "Loading"

    var body: some View {
        LoadingStateView(message: message)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Palette.page)
    }
}
