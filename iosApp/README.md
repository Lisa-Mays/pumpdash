# PumpDash for iOS

SwiftUI app over the shared Kotlin module. Everything that talks to Tandem, and
every formatted value on screen, comes from `../shared`; this folder is layout, navigation
and the sign-in web view.

```
project.yml              XcodeGen spec: one app target, shared scheme, no special entitlements
Resources/
  Assets.xcassets        app icon (1024 px, no transparency, as App Store Connect requires)
  PrivacyInfo.xcprivacy  privacy manifest: no tracking, no collected data, API reasons
Shared/
  PumpDashConfig.swift   user agent, small preferences
  Theme.swift            zone and level names -> colours
PumpDash/
  PumpDashApp.swift      entry point
  AppModel.swift         holds the shared PumpDashStack, publishes DisplayModel
  ContentView.swift      the four tabs: Home, Trends, Pump, History
  GlucoseChartView.swift Swift Charts line + range band + markers + basal
  PumpCardsView.swift    pump status grid
  TandemSignInView.swift WKWebView sign-in driven by shared SignInFlow
  Onboarding/            first run: Welcome, the medical-use notice, how often it updates, Tandem sign-in
  SettingsView.swift     accounts, units, region
```

## Building from Windows (no Mac)

This is the normal path. Expo's build service (EAS) compiles, signs and uploads the app on
its Macs, driven from `build.bat` on Windows, exactly like GigLedger.

1. Once: double-click `setup.bat`. It needs Node.js (`winget install OpenJS.NodeJS.LTS`),
   installs the one npm package EAS needs (`expo-modules-autolinking`, see the main
   README), signs in to Expo and links the folder to an EAS project (writes the project
   id into `app.json`; commit that).
2. `build.bat`, option 5 (TestFlight). Uncommitted changes go through `commit.bat` first.
   The first run asks for the Apple Developer sign-in; let EAS create the distribution
   certificate, the provisioning profile and the App Store Connect app. The build takes
   20-30 minutes, then the app appears in TestFlight on the phone 10-30 minutes later.
3. Option 6 re-sends the newest finished build to TestFlight without rebuilding.
4. Direct installs without TestFlight: option 7 registers the iPhone (once), option 8
   builds a link only registered phones can install. The phone needs Developer Mode on.

What the build Mac runs is in `../.eas/build/ios.yml`: install a JDK 17 and XcodeGen,
generate `PumpDash.xcodeproj`, link `iosApp/` as `ios/` (where EAS's signing and fastlane
steps look), compile the Kotlin framework, sign, set the version from `app.json` and the
build number from EAS, archive, upload.

If a build fails, open its page on expo.dev and read the failed step. "Build the shared
Kotlin framework" is the Kotlin/Native compile; "Run fastlane" is the Swift compile and
signing, and the Xcode log is attached to that step.

The bundle id is `com.hopes.pumpdash`, in both `project.yml` and `../app.json`
(`expo.ios.bundleIdentifier`). Change both together. The version shown in the App Store is
`expo.version` in `app.json`; the build number is kept by EAS and counts up on every
TestFlight build.

## Building on a Mac (optional)

Requires Xcode 26 or newer (App Store uploads need the iOS 26 SDK), a JDK 17 or newer, and XcodeGen.

Double-click `generate.command` (installs XcodeGen via Homebrew if missing, generates
`PumpDash.xcodeproj`, opens it). In Xcode:

1. Select the PumpDash target > Signing & Capabilities > pick your Team.
2. Pick a device or simulator and Run. The first build runs Gradle to compile the Kotlin
   framework, which takes a few minutes; later builds are incremental.

`PumpDash.xcodeproj` and `Info.plist` are generated and not committed. Edit `project.yml`
and rerun `xcodegen`.

## How sign-in works

Tandem: `TandemSignInView` loads Tandem's authorize URL in a `WKWebView` with a
non-persistent cookie store. The user signs in on Tandem's page. When the IdP redirects to
Tandem's callback with an authorization code, the shared `SignInFlow.onNavigation`
recognises it, the navigation is cancelled before it loads, and the code is exchanged for
tokens over TLS with the PKCE verifier that never left the device. Tokens go in the
Keychain. Tandem refuses `offline_access` for this client, so the flow retries once
without it and there is no refresh token. Instead, the moment the code arrives the view
reads Tandem's session cookies from the sheet's cookie store and hands them to the shared
module, which keeps them in the Keychain and renews the 30-minute token from them in the
background. The web view's own cookie store still dies with the sheet.

## Refresh behaviour

- Opening the app polls Tandem at once (unless it was polled in the last 45 s).
- While the app is open, Tandem's small status record is polled across the window each
  upload is learned to land in (about every 5 minutes, give or take, with Sugarmate
  connected; every 5 minutes until the rhythm is learned), with the event log only when a
  new upload appears. Glucose comes from the CGM readings the pump uploads.
- The navigation bar's "Checked 5 minutes ago" is Tandem's last successful check, in
  whole minutes ("just now", "1 minute ago", then hours past 59 minutes). It is green
  up to 10 minutes, yellow to 15 and red after, and it redraws as each minute passes,
  timed from the check itself. Once Tandem has missed more than two uploads in a row
  (nothing new for 17 minutes) it reads "Disconnected - Stale Data" in red until Tandem
  updates again.
- IOB is always the pump's own number, never estimated or hidden, coloured by the age
  of the report it came from by the same rule (green to 10 minutes, yellow to 15, red
  after). The reservoir is a calculation; once the pump's newest report is more than 10
  minutes old it is also run forward at the basal rate and marked "Est.".
- Nothing runs while the app is closed, and nothing leaves the phone except requests to
  Tandem itself.

## What to verify on first run

1. Tandem sign-in completes without a second password prompt and Settings shows the email.
2. Pump cards match Tandem Source in a browser (last upload, insulin, battery).
3. The glucose reading matches the CGM app within one pump upload (about 5 minutes).

Report failures with the text of the orange banner. Never include tokens or passwords.
