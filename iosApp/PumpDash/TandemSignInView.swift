import SwiftUI
import WebKit
import PumpDashCore

/// The sign-in web view's own storage, kept across sheets so Tandem's
/// "Select your country" and cookie-consent screens are answered once.
enum TandemWebData {
    /// The app's standard persistent store (well-tested; a custom per-id store
    /// can leave the web view blank). Shared with other web views, but only
    /// Tandem's own records are ever cleared here, so nothing else is touched.
    static func store() -> WKWebsiteDataStore { .default() }

    /// Cookies that carry the signed-in session; clearing these (keeping the
    /// remembered country/consent) forces a fresh sign-in next time.
    private static func isSession(_ name: String) -> Bool {
        name == "idsrv.session" || name.hasPrefix(".AspNetCore.Identity")
            || name == "ASLBSA" || name == "ASLBSACORS" || name == "ai_session"
    }

    /// Debug End Tandem session, and a real expiry: drop just the session cookies.
    static func clearSession() {
        let cookies = store().httpCookieStore
        cookies.getAllCookies { list in
            for c in list where isSession(c.name) { cookies.delete(c) }
        }
    }

    /// Sign out / Delete all data: forget only Tandem's remembered web data.
    static func clearAll() {
        let store = store()
        store.fetchDataRecords(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes()) { records in
            let tandem = records.filter { $0.displayName.localizedCaseInsensitiveContains("tandemdiabetes") }
            store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), for: tandem) {}
        }
    }
}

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
    /// Signing back in by itself: Tandem's page is covered until it finishes or stalls.
    @State private var autoCover = false
    /// The sign-in-screen choices remembered from a past sign-in (country etc.),
    /// as cookies. Nil until loaded; the web view waits for it so they are set first.
    @State private var prefCookies: [String: String]?

    var body: some View {
        NavigationStack {
            Group {
                if let flow, let prefCookies {
                    SignInWebView(
                        flow: flow,
                        cookieUrls: model.stack.tandem.sessionCookieUrls(),
                        autoFill: model.autoSignIn ? model.autoSignInCredentials : nil,
                        prefCookies: prefCookies,
                        onLog: { message in Task { try? await model.stack.tandem.authLogNote(text: message) } },
                        onPrefs: savePrefs,
                        onDecision: handle
                    )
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
                if busy || autoCover {
                    ZStack {
                        // Opaque while signing back in by itself: Tandem's page stays
                        // hidden unless the automatic attempt stalls and it is revealed.
                        Palette.page.opacity(autoCover && !busy ? 1 : 0.6).ignoresSafeArea()
                        ProgressView(busy ? "Finishing sign-in" : "Signing back in")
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
            autoCover = model.autoSignIn
            if prefCookies == nil {
                Task {
                    let json = try? await model.stack.tandem.loadSignInPrefs()
                    let map = json.flatMap { $0.data(using: .utf8) }
                        .flatMap { try? JSONSerialization.jsonObject(with: $0) } as? [String: String]
                    prefCookies = map ?? [:]
                }
            }
        }
        // The automatic sign-in gets a dozen seconds. After that Tandem's page is
        // shown as it stands, usually already filled in, for the user to finish.
        .task(id: autoCover) {
            guard autoCover else { return }
            try? await Task.sleep(nanoseconds: 12_000_000_000)
            if autoCover && !busy { autoCover = false }
        }
        .onDisappear { model.tandemSignInDismissed() }
    }

    /// Keep the country/consent cookies Tandem set, so the next sign-in skips
    /// the "Select your country" screen. Not secret; no password.
    private func savePrefs(_ prefs: [String: String]) {
        guard !prefs.isEmpty,
              let data = try? JSONSerialization.data(withJSONObject: prefs),
              let json = String(data: data, encoding: .utf8) else { return }
        Task { try? await model.stack.tandem.saveSignInPrefs(json: json) }
    }

    // NavigationDecision is read through its Swift-facing accessors
    // (completionCode, failureMessage, ...) rather than by casting to the
    // nested Kotlin classes, whose exported names are not stable.
    private func handle(_ decision: NavigationDecision, sessionCookies: [String: String], credentials: [String: String]) {
        guard let flow else { return }
        if let code = decision.completionCode {
            busy = true
            Task {
                do {
                    // The session cookie goes to the Keychain so the 30-minute token
                    // renews in the background instead of asking to sign in again.
                    try await model.stack.tandem.completeSignIn(flow: flow, code: code, sessionCookies: sessionCookies)
                    // Stay signed in: keep what was typed, so the app can sign back
                    // in by itself after Tandem's hour-long session lapses.
                    if model.staySignedIn,
                       let user = credentials["username"], let pass = credentials["password"],
                       !user.isEmpty, !pass.isEmpty {
                        try? await model.stack.tandem.saveCredentials(username: user, password: pass)
                    }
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

struct SignInWebView: UIViewRepresentable {
    let flow: SignInFlow
    let cookieUrls: [String]
    /// Set when signing back in by itself: typed into Tandem's page for the user.
    let autoFill: TandemCredentials?
    /// Remembered sign-in-screen cookies (country, data centre, consent), set before loading.
    let prefCookies: [String: String]
    /// Debug: progress of the automatic fill, into the sign-in log.
    let onLog: (String) -> Void
    /// Hands back the country/consent cookies to remember for next time.
    let onPrefs: ([String: String]) -> Void
    let onDecision: (NavigationDecision, [String: String], [String: String]) -> Void

    static let prefCookieNames: Set<String> = ["td_origin_country", "td_data_center", "td_cookie_consent"]

    func makeCoordinator() -> Coordinator { Coordinator(flow: flow, cookieUrls: cookieUrls, onLog: onLog, onPrefs: onPrefs, onDecision: onDecision) }

    /// Reports what the user types to the coordinator (shared script, same on Android).
    static let captureSink = "function (u, p) { window.webkit.messageHandlers.pumpdashSignIn.postMessage({ username: u, password: p }); }"
    static let reportSink = "function (m) { window.webkit.messageHandlers.pumpdashSignIn.postMessage({ log: m }); }"

    func makeUIView(context: Context) -> WKWebView {
        let config = WKWebViewConfiguration()
        // Persistent, dedicated store: the web view remembers the country,
        // language and cookie consent the user chose the first time, so those
        // screens appear once and never again. The Tandem session cookie lives
        // here too (so within the hour sign-in is instant); after Tandem's hour
        // it is dead and re-login goes straight to email. Cleared on Sign out,
        // Delete all data, and End Tandem session (debug).
        config.websiteDataStore = TandemWebData.store()
        let content = WKUserContentController()
        content.add(context.coordinator, name: "pumpdashSignIn")
        let scripts = TandemSignInScripts.shared
        content.addUserScript(WKUserScript(source: scripts.captureScript(sink: Self.captureSink, report: Self.reportSink), injectionTime: .atDocumentEnd, forMainFrameOnly: true))
        content.addUserScript(WKUserScript(source: scripts.dismissCookiesScript(report: Self.reportSink), injectionTime: .atDocumentEnd, forMainFrameOnly: true))
        if let fill = autoFill {
            content.addUserScript(WKUserScript(
                source: scripts.autoFillScript(username: fill.username, password: fill.password, report: Self.reportSink),
                injectionTime: .atDocumentEnd, forMainFrameOnly: true
            ))
        }
        config.userContentController = content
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
        var cookies: [HTTPCookie] = []
        if let country = Self.countryCookie(for: flow.region) { cookies.append(country) }
        for (name, value) in prefCookies {
            if let c = Self.prefCookie(name: name, value: value, region: flow.region) { cookies.append(c) }
        }
        let store = config.websiteDataStore.httpCookieStore
        var loaded = false
        func loadOnce() { if !loaded { loaded = true; web.load(authorize) } }
        var remaining = cookies.count
        if remaining == 0 { loadOnce() }
        for c in cookies { store.setCookie(c) { remaining -= 1; if remaining == 0 { loadOnce() } } }
        // A missing cookie callback must never leave the page blank.
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { loadOnce() }
        return web
    }

    /// A remembered sign-in-screen cookie on Tandem's shared domain.
    static func prefCookie(name: String, value: String, region: TandemRegion) -> HTTPCookie? {
        HTTPCookie(properties: [
            .name: name,
            .value: value,
            .domain: "." + region.countryCookieDomain,
            .path: "/",
            .secure: "TRUE",
            .expires: Date().addingTimeInterval(365 * 24 * 60 * 60),
        ])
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

    static func dismantleUIView(_ web: WKWebView, coordinator: Coordinator) {
        web.configuration.userContentController.removeScriptMessageHandler(forName: "pumpdashSignIn")
    }

    final class Coordinator: NSObject, WKNavigationDelegate, WKScriptMessageHandler {
        var flow: SignInFlow
        let cookieUrls: [String]
        let onLog: (String) -> Void
        let onPrefs: ([String: String]) -> Void
        let onDecision: (NavigationDecision, [String: String], [String: String]) -> Void
        /// The latest email and password typed on Tandem's page. They live on
        /// separate steps, so each is kept from whichever step last reported it.
        private var typedUsername = ""
        private var typedPassword = ""

        init(flow: SignInFlow, cookieUrls: [String], onLog: @escaping (String) -> Void, onPrefs: @escaping ([String: String]) -> Void, onDecision: @escaping (NavigationDecision, [String: String], [String: String]) -> Void) {
            self.flow = flow
            self.cookieUrls = cookieUrls
            self.onLog = onLog
            self.onPrefs = onPrefs
            self.onDecision = onDecision
        }

        func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
            guard message.name == "pumpdashSignIn", let body = message.body as? [String: Any] else { return }
            if let u = body["username"] as? String, !u.isEmpty { typedUsername = u }
            if let p = body["password"] as? String, !p.isEmpty { typedPassword = p }
            if let m = body["log"] as? String { onLog("Auto-fill: \(m)") }
        }

        private var typedCredentials: [String: String] {
            ["username": typedUsername, "password": typedPassword]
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
                let typed = typedCredentials
                webView.configuration.websiteDataStore.httpCookieStore.getAllCookies { [weak self] cookies in
                    let prefs = Dictionary(cookies
                        .filter { SignInWebView.prefCookieNames.contains($0.name) && !$0.value.isEmpty }
                        .map { ($0.name, $0.value) }, uniquingKeysWith: { _, last in last })
                    self?.onPrefs(prefs)
                    self?.onDecision(decision, Coordinator.cookieHeaders(cookies, for: urls), typed)
                }
            } else {
                decisionHandler(.cancel)
                onDecision(decision, [:], [:])
            }
        }
    }
}


/// Signs back in without a sheet: the same web view as the sheet, held off-view
/// behind the app (full size so Tandem's page still lays out and its script
/// runs) with only a small note on screen. RootView mounts this while
/// `backgroundSignIn` is set; it hands back to the sheet if it stalls.
struct BackgroundTandemSignIn: View {
    @EnvironmentObject private var model: AppModel
    @State private var flow: SignInFlow?
    @State private var prefCookies: [String: String]?

    var body: some View {
        Group {
            if let flow, let prefCookies, let creds = model.autoSignInCredentials {
                SignInWebView(
                    flow: flow,
                    cookieUrls: model.stack.tandem.sessionCookieUrls(),
                    autoFill: creds,
                    prefCookies: prefCookies,
                    onLog: { message in Task { try? await model.stack.tandem.authLogNote(text: "Silent: \(message)") } },
                    onPrefs: savePrefs,
                    onDecision: handle
                )
            } else {
                Color.clear
            }
        }
        .onAppear {
            if flow == nil { flow = model.stack.tandem.startSignIn(offlineAccess: false) }
            if prefCookies == nil {
                Task {
                    let json = try? await model.stack.tandem.loadSignInPrefs()
                    let map = json.flatMap { $0.data(using: .utf8) }
                        .flatMap { try? JSONSerialization.jsonObject(with: $0) } as? [String: String]
                    prefCookies = map ?? [:]
                }
            }
        }
        .task {
            // The silent attempt gets a short window; if it has not finished,
            // hand off to the normal sheet so the user can complete it by hand.
            try? await Task.sleep(nanoseconds: 14_000_000_000)
            if !Task.isCancelled { model.backgroundSignInFailed("timed out") }
        }
    }

    private func savePrefs(_ prefs: [String: String]) {
        guard !prefs.isEmpty,
              let data = try? JSONSerialization.data(withJSONObject: prefs),
              let json = String(data: data, encoding: .utf8) else { return }
        Task { try? await model.stack.tandem.saveSignInPrefs(json: json) }
    }

    private func handle(_ decision: NavigationDecision, sessionCookies: [String: String], credentials: [String: String]) {
        guard let flow else { return }
        if let code = decision.completionCode {
            Task {
                do {
                    try await model.stack.tandem.completeSignIn(flow: flow, code: code, sessionCookies: sessionCookies)
                    if model.staySignedIn,
                       let user = credentials["username"], let pass = credentials["password"],
                       !user.isEmpty, !pass.isEmpty {
                        try? await model.stack.tandem.saveCredentials(username: user, password: pass)
                    }
                    model.backgroundSignInCompleted()
                } catch {
                    model.backgroundSignInFailed("Tandem refused: \(error.localizedDescription)")
                }
            }
        } else if let message = decision.failureMessage {
            if decision.retriesWithoutOfflineAccess {
                self.flow = model.stack.tandem.startSignIn(offlineAccess: false)
            } else {
                model.backgroundSignInFailed(message)
            }
        }
    }
}

/// The only thing on screen while the silent sign-in runs.
struct SigningBackInNote: View {
    var body: some View {
        HStack(spacing: Spacing.m) {
            ProgressView().tint(Palette.accent)
            Text("Signing back in").textRole(.callout, color: Palette.textPrimary)
        }
        .padding(Spacing.m)
        .surface(.elevated, radius: Metrics.tileRadius)
        .padding(.top, Spacing.m)
        .transition(.opacity)
        .accessibilityElement(children: .combine)
        .accessibilityLabel("Signing back in to Tandem")
    }
}
