import SwiftUI

/// A source that is not connected yet: the empty state with its sign-in action.
struct SetupCard: View {
    let title: String
    let detail: String
    let buttonTitle: String
    let action: () -> Void

    var body: some View {
        EmptyStateView(
            systemImage: "link.badge.plus",
            title: title,
            message: detail,
            actionTitle: buttonTitle,
            action: action
        )
    }
}
