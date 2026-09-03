# PumpDash for iOS

SwiftUI app over the shared Kotlin module. Everything that talks to Tandem lives in
`../shared`; this folder is UI plus the sign-in web view.

## First build (Mac)

Requires Xcode 15 or newer, a JDK 17 or newer, and XcodeGen.

```bash
brew install xcodegen
cd iosApp
xcodegen            # writes PumpDash.xcodeproj from project.yml
open PumpDash.xcodeproj
```

Or double-click `generate.command`, which does the same.

In Xcode: select the PumpDash target, set your Team under Signing & Capabilities,
pick a device or simulator, Run. The first build runs Gradle to compile the Kotlin
framework, which takes a few minutes; later builds are incremental.

`PumpDash.xcodeproj` is generated output and is not committed. Edit `project.yml`
instead and rerun `xcodegen`.

## How sign-in works

`TandemSignInView` loads Tandem's authorize URL in a `WKWebView` with a non-persistent
cookie store. The user signs in on Tandem's page. When the IdP redirects to Tandem's
callback URL with an authorization code, `SignInFlow.onNavigation` (shared Kotlin)
recognises it, the navigation is cancelled before it loads, and the code is exchanged
for tokens over TLS using the PKCE verifier that never left the device. Tokens go in
the Keychain; the cookie store is discarded with the sheet.

If Tandem refuses the `offline_access` scope the flow retries once without it. The
first real sign-in tells us whether Tandem issues refresh tokens; if it does not, the
app will ask the user to sign in again whenever the access token expires.

## What to verify on first run

1. Sign-in sheet reaches Tandem's page and completes without a second password prompt.
2. `Signed in as` shows the account email.
3. `Last upload` matches what Tandem Source shows in a browser.
4. In Settings > PumpDash there is nothing to configure yet; that is expected.

Report failures with the text shown in the orange banner. Never include tokens.

## Next

- App Group + Keychain access group, so a widget can read the same tokens.
- Widget extension and Live Activity.
- Event decoding in `shared` so the dashboard shows IOB, basal and boluses.
