# PumpDash Mobile

iOS and Android build of [PumpDash](https://github.com/Lisa-Mays/PumpInfo) — a read-only
view of Tandem pump data from Tandem Source, laid out for a phone.

PumpDash is an independent personal project. It is not affiliated with Tandem Diabetes Care,
and it is not intended for medical decision-making.

---

## Stack

Kotlin Multiplatform for everything that is not a pixel; native UI on each platform.

| Layer | Choice |
|---|---|
| Shared logic | Kotlin Multiplatform (`shared/`) |
| HTTP | Ktor |
| JSON | kotlinx-serialization |
| Time | kotlinx-datetime |
| Async | Coroutines + Flow |
| iOS UI | SwiftUI + Swift Charts |
| Android UI | Jetpack Compose |

The earlier Tauri + React implementation is preserved at the `tauri-archive` tag. Any file
from it can be read back without checking it out:

```bash
git show tauri-archive:src/components/GlucoseChart.tsx
```

## Why the data layer is not in the UI

The desktop app runs its data layer as a Python FastAPI sidecar. That cannot ship on
mobile, and a webview would mean two copies of every rule. So the providers, the auth, the
event decoding, the glucose math and the display formatting all live in `shared/`, and each
platform contributes only its screens.

## Layout

```
shared/                       Kotlin Multiplatform. No SwiftUI, no Compose, no Android.
  src/commonMain/kotlin/com/pumpdash/core/
    model/                    GlucoseReading, PumpStatus, DashboardSnapshot
    provider/                 CgmProvider + PumpProvider contracts
    math/                     glucose zones, trend, summary, time formatting
    net/                      PollingPolicy: when a provider may talk to a server
    auth/                     PKCE, TokenSet, SecretStore/TokenStore (expect/actual)
    tandem/                   TandemAuth + TandemSession (silent renewal), TandemSourceClient (bff),
                              PumpLog events, TandemExtractor + PumpEstimator, TandemSourceProvider,
                              TandemStack
    dashboard/                DashboardEngine, DisplayModel, SnapshotStore, PumpDashStack facade
  src/commonTest/             294 tests; run on the JVM, so on Windows
  src/jvmMain/                SecureRandom + file stores (tests, desktop tooling)
  src/androidMain/            Keystore-encrypted secrets, app-private snapshot file
  src/iosMain/                Keychain, snapshot file (compiles on macOS only)
iosApp/                       SwiftUI app; project generated from project.yml by XcodeGen
androidApp/                   Compose app (builds on Windows)
package.json, app.json,       EAS cloud build config for the iPhone app (no React Native;
eas.json                      one npm package, see below)
.eas/build/ios.yml            the steps Expo's Mac runs for an iPhone build
```

`shared/` is deliberately UI-free. The iOS app, the Android app and the test suite all
consume exactly this module, and that is the only thing keeping one copy of the Tandem auth
logic instead of three.

## Development

Everything happens on Windows, the iPhone app included. No Mac is needed.

```bash
./gradlew :shared:jvmTest            # full shared test suite, no device, no Mac
./gradlew :androidApp:assembleDebug  # Android APK (needs the Android SDK)
```

`build.bat` wraps both with a menu. See `iosApp/README.md` and `androidApp/README.md`
for the per-platform steps.

Requires JDK 17 or newer. The Gradle wrapper pins everything else.

### iPhone builds from Windows

The iPhone app is compiled, signed and uploaded on Expo's build Macs (EAS), the same
pipeline GigLedger uses. PumpDash is not a React Native app, so `eas.json` points EAS at
a custom build (`.eas/build/ios.yml`) instead of Expo's default steps. On the build Mac it
installs a JDK and XcodeGen, generates `PumpDash.xcodeproj` from `iosApp/project.yml`,
compiles the Kotlin framework, then lets EAS sign with the certificate it holds for the
Apple account, stamp the build number and archive with fastlane.

`package.json` and `app.json` exist only because EAS reads the app name, bundle id and
version from them. The one npm package, `expo-modules-autolinking` (pinned, dev only), is
what EAS uses on the PC to read the app's iOS entitlements from `app.json` before it sends
the build; without it `eas build` stops with "Cannot find 'expo-modules-autolinking'". It
is not part of the app and is never installed on the build Mac. The EAS tool itself runs
through `npx`.

One-time: `setup.bat` (needs Node.js) installs that package, signs in to Expo and links
the folder to an EAS project. After that, `build.bat` option 5 builds and sends the app to TestFlight; the
first run asks for the Apple Developer sign-in and lets EAS create the certificate,
profile and App Store Connect app. Options 6-8 re-submit the latest build, register an
iPhone, and build a direct-install link for registered phones.

The build number lives on EAS (`appVersionSource: remote`) and counts up on every
TestFlight build; the user-facing version is `expo.version` in `app.json`.

iOS targets are declared on every host so `iosMain` stays editable on Windows, but they
only compile on macOS. Keep the `expect`/`actual` surface small for that reason — the
fewer platform actuals there are, the less there is that Windows cannot typecheck.

### Google Play builds from Windows

`build.bat` option 10 builds a signed release bundle (`.aab`) for Play Console, locally.
The first run creates the upload key in `%USERPROFILE%\.pumpdash-signing\`, outside the
repo. The version name is the same `expo.version` the iPhone uses; the `versionCode` is
stamped per bundle. Upload to the Internal testing track, the TestFlight equivalent.
Details, and testing in the Android Emulator without a phone, are in
`androidApp/README.md`.

### How the pieces fit

`PumpDashStack` is the one object each app holds. It owns a `TandemStack` (auth + Source
provider), the `DashboardEngine` that turns the pump state and the CGM readings the pump
relays into a `DashboardSnapshot`, and the snapshot file the app opens with. Tandem Source is the
only data source. `refresh()` polls whenever the polling rules allow, never throws, and
returns a `DisplayModel`: every
number already formatted, every colour tier already decided, so iOS and Android cannot
disagree about what "8 u" or "Warn" means.

### Demo Mode

Settings > Demo Mode shows a sample day (`shared/.../demo/DemoScenario.kt`) instead of the
user's data, for exploring or showing the app with nothing connected. While it is on,
`PumpDashStack.demoMode` answers every refresh, chart window and background tick from the
sample: no request goes to Tandem, nothing is written to the snapshot file, and
the real accounts, history and snapshot stay untouched underneath, so turning it off brings
the real dashboard straight back. Every `DisplayModel` it produces has `isDemo` set, and
both apps pin a violet DEMO bar to every screen and put a DEMO chip beside the glucose
number. Account changes are disabled and account names hidden until it is turned off.

## Talking to Tandem

Sign-in is Tandem's own page in a web view. The app builds a standard OIDC
authorization-code request with PKCE against the same IdP the Source web app uses,
lets the user sign in there, intercepts the redirect that carries the code, and
exchanges it for tokens. The password is never typed into PumpDash. See
`iosApp/README.md` for the mechanics and `shared/.../tandem/TandemAuth.kt` for the code.

Traffic is kept to roughly what one open browser tab of Tandem Source generates, and
the rules are code, not convention (`net/PollingPolicy.kt`, with tests):

- the pump uploads about every 5 minutes, give or take, with Sugarmate connected and
  Tandem as its data source. The policy learns the rhythm from the last 24
  upload gaps: the period (mean of the single gaps; one spanning a skipped upload stays
  out) and how early or late uploads land against it, 10th to 90th percentile
  (`TandemSourceProvider.PUMP_POLICY`, `PollingPolicy.learnRhythm`);
- never two polls within 90 seconds, never more than 20 in any hour (forced ones
  included), and opening the app polls only if the last check is over 2 minutes old;
  every 5 minutes when nothing better is known, plus two looks 5:45 and 7:15 after each
  upload so the rhythm is found at its first upload;
- on the 5-minute rhythm, one look at the middle of the window the next upload is learned
  to land in and one at its end (one poll per upload when it is tight), then every 5
  minutes, so pump data is never checked less often than that;
- the learned gaps are saved with the cached state, so a relaunch keeps the rhythm;
- each poll is one small profile request (`api/reports/bff/pumper/{id}`); the event log
  (`api/reports/bff/pump-logs/{assignmentId}`) is only fetched when `maxDateOfEvents`
  has moved, i.e. an upload brought events. Uploads without new events (the pump also
  uploads at each profile segment boundary) do not count toward the learned cadence;
- every pump-logs request sends an `eventCodes` filter listing only the types the app reads
  (`PumpLogEvent.EVENT_MAP`), as Tandem Source's own site does, which halves the download.
  If Tandem ever refuses the filter (a 400, as the older `eventIds` name got in October
  2026), the pull is retried once without it, later pulls skip it, and the client narrows
  the result itself;
- the first pull is split: the last 26 hours of every type the app reads, then days 2 to 7
  without the basal-rate and pump-CGM streams (only shown for a day), then days 8 to 12 for
  sensor start and stop events alone, only when the window holds none. Later pulls are
  incremental, from 30 minutes before the newest cached event, merged by sequence number,
  and old events are trimmed on the phone. There is no scheduled full pull: one runs only
  after sign-in, on a pump change, or when the cache is more than 7 days behind. A pump
  clock change pulls one 26-hour window; if the profile reports new events the small pull
  cannot reach (a clock set back), one wide check runs, at most hourly, switched off for
  good if two in a row find nothing;
- only the pump in use is read (the newest upload in the profile). Another pump takes
  over only after two checks in a row as the newest, at least 10 minutes ahead, and at most
  once an hour, so two pumps uploading side by side cannot cause repeated full pulls;
- every request has a timeout (30 s; 90 s for the event pull);
- exponential backoff with jitter on errors, `Retry-After` honoured, a circuit breaker
  after repeated failures, and a permanent slowdown after any 429 until sign-in;
- a fixed `User-Agent: PumpDash/<version>` so Tandem can tell the app apart.

## Status

| Piece | State |
|---|---|
| Shared models, math, provider contracts | done, tested |
| Tandem sign-in (OIDC + PKCE on Tandem's page), token refresh, polling policy | done, tested |
| Pump-logs extraction: boluses, basal, suspend, site, battery, Control-IQ, pump CGM, carbs, insulin remaining | done, tested |
| IOB: the pump's own number at any age, never estimated or hidden, coloured by its report's age (green to 10 minutes, yellow to 15, red after); insulin remaining run forward at the basal rate once pump data is over 10 minutes old | done, tested |
| Dashboard engine, snapshot file, DisplayModel, `PumpDashStack` facade | done, tested |
| Demo Mode: sample data, no network, DEMO on every screen | done, tested |
| Android app: Home, Trends, Pump, History, Tandem sign-in, settings | builds; same features as the iPhone app |
| iPhone builds from Windows (EAS cloud build, TestFlight) | configured; needs first run |
| Google Play bundle from Windows (signed `.aab`, Internal testing) | configured; needs first run |
| iOS app: Home, Trends, Pump, History, Tandem sign-in, settings | builds in the EAS cloud |

Deliberately not built: widgets, Live Activities, background refresh jobs and any push
server. Without a server holding credentials they cannot stay current, and credentials
stay on the phone. The app refreshes every time it is opened, which is the design.

Tandem refuses `offline_access` for the Source web app's client (`invalid_scope`), so
there are no refresh tokens, and its access tokens last 30 minutes. Renewal works the
way the Source site and desktop PumpDash do it: at sign-in the app keeps Tandem's own
session cookie (Keychain / Keystore only, sent only to Tandem's identity provider), and
when the token lapses it re-runs the authorize step with that cookie for a fresh code.
No password, no web view (`tandem/TandemSession.kt`, `TandemAuth.silentRenew`). The
Tandem sign-in page comes back only when Tandem itself ends the session; an outage
during renewal keeps the user signed in and polling backs off.

### First run

Both apps open on four steps before the dashboard: Welcome, a not-for-medical-use
notice the user must check and agree to (kept on the device with its version and date;
raise `noticeVersion` / `NOTICE_VERSION` to ask again after a substantive wording change),
how often PumpDash updates (hourly on its own, around every 5 minutes once Sugarmate is
linked to Tandem Source), and Tandem Source sign-in. Signing out later returns to the sign-in step; Delete all data
returns to Welcome. Settings, reachable from the sign-in step, holds the Tandem region and
Demo Mode.

## Tip Jar (not in 1.0)

Tipping is parked for a later update. The screens, store code, icons and wording are kept,
not built, in `future/tip-jar/`; its README says how to bring them back. When it returns
the largest tip is $4.99.

## Safety & Disclaimer

PumpDash is not a medical device. Information it displays may be delayed, incomplete,
estimated, or unavailable. Never use it to calculate insulin doses or make treatment
decisions; rely on the pump, CGM, meter, official manufacturer apps, and your healthcare
team. Third-party services and data formats can change without notice, so functionality
may occasionally break until updated. When reporting bugs, never include passwords,
tokens, or medical records.

## License

Licensed under the [PolyForm Noncommercial License 1.0.0](LICENSE): free to use, modify,
and share for any noncommercial purpose.
