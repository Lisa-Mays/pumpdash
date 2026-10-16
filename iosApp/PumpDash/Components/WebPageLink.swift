import SafariServices
import SwiftUI

/// A link to one of the app's web pages: the Privacy Policy, Terms of Use,
/// Support and Sugarmate's help. The page opens inside PumpDash in Safari's own
/// viewer, and Done returns to the exact screen the user was on, instead of
/// switching to the Safari app. Store links stay `Link`s, so they open the App
/// Store app.
struct WebPageLink: View {
    let title: String
    let url: URL
    @State private var showing = false

    init(_ title: String, destination url: URL) {
        self.title = title
        self.url = url
    }

    var body: some View {
        Button(title) { showing = true }
            .accessibilityRemoveTraits(.isButton)
            .accessibilityAddTraits(.isLink)
            .fullScreenCover(isPresented: $showing) {
                SafariPage(url: url) { showing = false }
                    .ignoresSafeArea()
            }
    }
}

/// Safari's in-app viewer, with Done to close it.
private struct SafariPage: UIViewControllerRepresentable {
    let url: URL
    let onDone: () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onDone: onDone) }

    func makeUIViewController(context: Context) -> SFSafariViewController {
        let page = SFSafariViewController(url: url)
        page.dismissButtonStyle = .done
        page.preferredControlTintColor = UIColor(Palette.accent)
        page.preferredBarTintColor = .black
        page.delegate = context.coordinator
        return page
    }

    func updateUIViewController(_ page: SFSafariViewController, context: Context) {}

    final class Coordinator: NSObject, SFSafariViewControllerDelegate {
        let onDone: () -> Void

        init(onDone: @escaping () -> Void) {
            self.onDone = onDone
        }

        /// Done was tapped: close the cover, so the link can open it again.
        func safariViewControllerDidFinish(_ controller: SFSafariViewController) {
            onDone()
        }
    }
}
