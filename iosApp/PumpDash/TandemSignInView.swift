import SwiftUI
import WebKit
import PumpDashCore

/// Tandem's own sign-in page in a web view. The user's password goes to
/// Tandem and nowhere else; the app only sees the authorization code that
/// comes back on the redirect, which `SignInFlow` recognises and the model
/// exchanges for tokens, and Tandem's session cookie, which renews the token
/// later without the user.
struct TandemSignInView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var flow: SignInFlow?
    @State private var busy = false

    var body: some View {
        NavigationStack {
            Group {
                if let flow {
                    SignInWebView(flow: flow, cookieUrls: model.stack.tandem.sessionCookieUrls(), onDecision: handle)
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
                        Palette.page.opacity(0.6).ignoresSafeArea()
                        ProgressView("Finishing sign-in")
                            .tint(Palette.accent)
                            .textRole(.callout, color: Palette.textPrimary)
                            .padding(Spacing.m)
                            .surface(.elevated, radius: Metrics.tileRadius)
                    }
                }
            }
        }
        .onAppear {
            // No offline_access: Tandem refuses it for this client and shows its
            // "Link not working" page. Renewal uses the sign-in session instead.
            if flow == nil { flow = model.stack.tandem.startSignIn(offlineAccess: false) }
        }
    }

    // NavigationDecision is read through its Swift-facing accessors
    // (completionCode, failureMessage, ...) rather than by casting to the
    // nested Kotlin classes, whose exported names are not stable.
    private func handle(_ decision: NavigationDecision, sessionCookies: [String: String]) {
        guard let flow else { return }
        if let code = decision.completionCode {
            busy = true
            Task {
                do {
                    // The session cookie goes to the Keychain so the 30-minute token
                    // renews in the background instead of asking to sign in again.
                    try await model.stack.tandem.completeSignIn(flow: flow, code: code, sessionCookies: sessionCookies)
                    model.tandemSignInCompleted()
                } catch {
                    model.tandemSignInFailed("Tandem did not accept the sign-in: \(error.localizedDescription)")
                }
                busy = false
            }
        } else if let message = decision.failureMessage {
            if decision.retriesWithoutOfflineAccess {
                // Tandem does not grant refresh tokens; try again with the
                // narrower scope. The user is already signed in on Tandem's
                // side so this completes without another password prompt.
                self.flow = model.stack.tandem.startSignIn(offlineAccess: false)
            } else {
                model.tandemSignInFailed(message)
            }
        }
    }
}

private struct SignInWebView: UIViewRepresentable {
    let flow: SignInFlow
    let cookieUrls: [String]
    let onDecision: (NavigationDecision, [String: String]) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(flow: flow, cookieUrls: cookieUrls, onDecision: onDecision) }

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        // Non-persistent: the web view's own cookies die with this sheet. The
        // one copy of Tandem's session that survives is the Keychain item the
        // shared module writes when sign-in completes.
        config.websiteDataStore = .nonPersistent()
        let web = WKWebView(frame: .zero, configuration: config)
        web.navigationDelegate = context.coordinator
        web.customUserAgent = nil // Tandem's page should see a normal Safari UA
        // Tandem's sign-in page refuses to continue ("this Login page link is
        // not active") until it knows the user's country, which it keeps in a
        // cookie. This private web view starts with none, so set it first.
        // The authorize URL is built by the shared module from fixed endpoints,
        // so it is effectively always valid; guard anyway so a malformed URL
        // can never crash sign-in (the Cancel button remains).
        guard let authorizeUrl = URL(string: flow.authorizeUrl) else {
            web.loadHTMLString("", baseURL: nil)
            return web
        }
        let authorize = URLRequest(url: authorizeUrl)
        if let country = Self.countryCookie(for: flow.region) {
            config.websiteDataStore.httpCookieStore.setCookie(country) { web.load(authorize) }
        } else {
            web.load(authorize)
        }
        return web
    }

    static func countryCookie(for region: TandemRegion) -> HTTPCookie? {
        HTTPCookie(properties: [
            .name: region.countryCookieName,
            .value: region.countryCookieValue,
            .domain: "." + region.countryCookieDomain,
            .path: "/",
            .secure: "TRUE",
            .expires: Date().addingTimeInterval(365 * 24 * 60 * 60),
        ])
    }

    func updateUIView(_ web: WKWebView, context: Context) {
        if context.coordinator.flow.state != flow.state {
            context.coordinator.flow = flow
            if let url = URL(string: flow.authorizeUrl) { web.load(URLRequest(url: url)) }
        }
    }

    final class Coordinator: NSObject, WKNavigationDelegate {
        var flow: SignInFlow
        let cookieUrls: [String]
        let onDecision: (NavigationDecision, [String: String]) -> Void

        init(flow: SignInFlow, cookieUrls: [String], onDecision: @escaping (NavigationDecision, [String: String]) -> Void) {
            self.flow = flow
            self.cookieUrls = cookieUrls
            self.onDecision = onDecision
        }

        /// The Cookie header the web view would send to each URL, HttpOnly cookies included.
        static func cookieHeaders(_ cookies: [HTTPCookie], for urls: [String]) -> [String: String] {
            var out: [String: String] = [:]
            for s in urls {
                guard let url = URL(string: s), let host = url.host?.lowercased() else { continue }
                let path = url.path.isEmpty ? "/" : url.path
                let matching = cookies.filter { c in
                    let domain = (c.domain.hasPrefix(".") ? String(c.domain.dropFirst()) : c.domain).lowercased()
                    return (host == domain || host.hasSuffix("." + domain)) && path.hasPrefix(c.path)
                }
                if let header = HTTPCookie.requestHeaderFields(with: matching)["Cookie"], !header.isEmpty {
                    out[s] = header
                }
            }
            return out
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
            if decision.isAllow {
                decisionHandler(.allow)
            } else if let target = decision.redirectUrl, let targetUrl = URL(string: target) {
                decisionHandler(.cancel)
                webView.load(URLRequest(url: targetUrl))
            } else if decision.completionCode != nil {
                decisionHandler(.cancel)
                // Read the session before the sheet (and its cookie store) goes away.
                let urls = cookieUrls
                webView.configuration.websiteDataStore.httpCookieStore.getAllCookies { [weak self] cookies in
                    self?.onDecision(decision, Coordinator.cookieHeaders(cookies, for: urls))
                }
            } else {
                decisionHandler(.cancel)
                onDecision(decision, [:])
            }
        }
    }
}
