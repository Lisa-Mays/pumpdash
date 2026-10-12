import SwiftUI

/// An error or warning state, on an opaque tinted surface. With an action, it
/// is something only the user can fix, such as signing in again.
struct StatusBanner: View {
    enum Kind {
        /// Needs attention: an expired sign-in, delayed data.
        case caution
        /// Something failed: a refresh error, a rejected sign-in.
        case critical
    }

    let systemImage: String
    let text: String
    var kind: Kind = .caution
    var actionTitle: String? = nil
    var action: (() -> Void)? = nil

    @Environment(\.dynamicTypeSize) private var typeSize

    private var ink: Color { kind == .critical ? Palette.critical : Palette.caution }
    private var fill: Color { kind == .critical ? Palette.criticalSurface : Palette.cautionSurface }

    var body: some View {
        if let actionTitle, let action {
            // The whole banner is the button, so the target is never smaller than
            // the banner; the pill only shows what tapping does.
            Button(action: action) {
                layout(actionTitle: actionTitle)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(text)
            .accessibilityHint(actionTitle)
        } else {
            layout(actionTitle: nil)
                .accessibilityElement(children: .combine)
        }
    }

    @ViewBuilder
    private func layout(actionTitle: String?) -> some View {
        let message = HStack(alignment: .center, spacing: Spacing.s) {
            Image(systemName: systemImage)
                .font(.body.weight(.medium))
                .foregroundStyle(ink)
                .accessibilityHidden(true)
            Text(text)
                .textRole(.callout, color: Palette.textPrimary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
        }
        Group {
            if let actionTitle {
                // The action moves under the message at accessibility text sizes.
                if typeSize.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: Spacing.s) {
                        message
                        pill(actionTitle)
                    }
                } else {
                    HStack(alignment: .center, spacing: Spacing.s) {
                        message
                        pill(actionTitle)
                    }
                }
            } else {
                message
            }
        }
        .padding(Spacing.s)
        .frame(minHeight: 44)
        .background(fill, in: RoundedRectangle(cornerRadius: Metrics.tileRadius, style: .continuous))
    }

    private func pill(_ title: String) -> some View {
        Text(title)
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(Palette.page)
            .padding(.horizontal, Spacing.s)
            .padding(.vertical, Spacing.xs)
            .background(Palette.accent, in: Capsule())
            .fixedSize()
            .accessibilityHidden(true)
    }
}
