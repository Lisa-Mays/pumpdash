# PumpDash for iOS

SwiftUI app over the shared Kotlin module. Everything that talks to Tandem or Dexcom, and
every formatted value on screen, comes from `../shared`; this folder is layout, navigation
and the sign-in web view.

```
project.yml              XcodeGen spec: one app target, no special entitlements
Shared/
  PumpDashConfig.swift   user agent, small preferences
  Theme.swift            zone and level names -> colours
PumpDash/
  PumpDashApp.swift      entry point
  AppModel.swift         holds the shared PumpDashStack, publishes DisplayModel
  ContentView.swift      dashboard: hero number, chart, stats, pump cards
  GlucoseChartView.swift Swift Charts line + range band + markers + basal
  PumpCardsView.swift    pump status grid
  TandemSignInView.swift WKWebView sign-in driven by shared SignInFlow
  DexcomSignInView.swift Dexcom Share credentials form
  SettingsView.swift     accounts, units, region
```

## First build (Mac)

Requires Xcode 15 or newer, a JDK 17 or newer, and XcodeGen.

Double-click `generate.command` (installs XcodeGen via Homebrew if missing, generates
`PumpDash.xcodeproj`, opens it). In Xcode:

1. Select the PumpDash target > Signing & Capabilities > pick your Team. If the bundle id
   is taken, change `com.pumpdash` in `project.yml` and regenerate.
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
Keychain; the cookie store dies with the sheet. If Tandem refuses `offline_access` the
flow retries once without it.

Dexcom: Share has no web sign-in, so `DexcomSignInView` collects the password, sends it to
Dexcom once to verify, and stores it in the Keychain. Nothing else ever sees it.

## Refresh behaviour

- Opening the app polls both sources at once (unless one was polled in the last 45 s).
- While the app is open, each source polls on its own schedule: Tandem's small status
  record every 15 minutes with the event log only when a new upload appears, Dexcom once
  per five-minute reading.
- Nothing runs while the app is closed, and nothing leaves the phone except requests to
  Tandem and Dexcom themselves.

## What to verify on first run

1. Tandem sign-in completes without a second password prompt and Settings shows the email.
2. Pump cards match Tandem Source in a browser (last upload, insulin, battery).
3. Dexcom reading matches the Dexcom app and updates about 20 s after each new reading.

Report failures with the text of the orange banner. Never include tokens or passwords.
