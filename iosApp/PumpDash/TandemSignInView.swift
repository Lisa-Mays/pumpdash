import SwiftUI
import WebKit
import PumpDashCore

/// Tandem's own sign-in page in a web view. The user's password goes to
/// Tandem and nowhere else; the app only sees the authorization code that
/// comes back on the redirect, which `SignInFlow` recognises and the model
/// exchanges for tokens.
struct TandemSignInView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var flow: SignInFlow?
    @State private var busy = false

    var body: some View {
        NavigationStack {
            Group {
                if let flow {
                    SignInWebView(flow: flow, onDecision: handle)
                        .ignoresSafeArea(edges: .bottom)
                } else {
                    ProgressView()
                }
            }
            .navigationTitle("Sign in to Tandem")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
            .overlay {
                if busy {
                    ZStack {
                        Color.black.opacity(0.2).ignoresSafeArea()
                        ProgressView("Finishing sign-in")
                            .padding()
                            .background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12))
                    }
                }
            }
        }
        .onAppear {
            if flow == nil { flow = model.stack.tandem.startSignIn(offlineAccess: true) }
        }
    }

    private func handle(_ decision: NavigationDecision) {
        guard let flow else { return }
        switch decision {
        case let done as NavigationDecisionComplete:
            busy = true
            Task {
                do {
                    try await model.stack.tandem.completeSignIn(flow: flow, code: done.code)
                    model.tandemSignInCompleted()
                } catch {
                    model.tandemSignInFailed("Tandem did not accept the sign-in: \(error.localizedDescription)")
                }
                busy = false
            }
        case let failed as NavigationDecisionFailed:
            if failed.retryWithoutOfflineAccess {
                // Tandem does not grant refresh tokens; try again with the
                // narrower scope. The user is already signed in on Tandem's
                // side so this completes without another password prompt.
                self.flow = model.stack.tandem.startSignIn(offlineAccess: false)
            } else {
                model.tandemSignInFailed(failed.description_ ?? failed.error)
            }
        default:
            break
        }
    }
}

private struct SignInWebView: UIViewRepresentable {
    let flow: SignInFlow
    let onDecision: (NavigationDecision) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(flow: flow, onDecision: onDecision) }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        // Non-persistent: Tandem's session cookie lives only as long as this
        // sheet. Tokens, not cookies, are what the app keeps.
        config.websiteDataStore = .nonPersistent()
        let web = WKWebView(frame: .zero, configuration: config)
        web.navigationDelegate = context.coordinator
        web.customUserAgent = nil // Tandem's page should see a normal Safari UA
        web.load(URLRequest(url: URL(string: flow.authorizeUrl)!))
        return web
    }

    func updateUIView(_ web: WKWebView, context: Context) {
        if context.coordinator.flow.state != flow.state {
            context.coordinator.flow = flow
            web.load(URLRequest(url: URL(string: flow.authorizeUrl)!))
        }
    }

    final class Coordinator: NSObject, WKNavigationDelegate {
        var flow: SignInFlow
        let onDecision: (NavigationDecision) -> Void

        init(flow: SignInFlow, onDecision: @escaping (NavigationDecision) -> Void) {
            self.flow = flow
            self.onDecision = onDecision
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction,
            decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
        ) {
            guard let url = navigationAction.request.url?.absoluteString else {
                decisionHandler(.allow); return
            }
            let decision = flow.onNavigation(url: url)
            switch decision {
            case is NavigationDecisionAllow:
                decisionHandler(.allow)
            case let redirect as NavigationDecisionRedirect:
                decisionHandler(.cancel)
                webView.load(URLRequest(url: URL(string: redirect.url)!))
            default:
                decisionHandler(.cancel)
                onDecision(decision)
            }
        }
    }
}
