# PumpDash Mobile

iOS and Android build of [PumpDash](https://github.com/Lisa-Mays/PumpInfo) — a read-only
view of Tandem Mobi + Dexcom G7 data, laid out for a phone.

PumpDash is an independent personal project. It is not affiliated with Tandem Diabetes Care
or Dexcom, and it is not intended for medical decision-making.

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
    tandem/                   TandemAuth, TandemSourceClient, event decoders, TandemInterpreter,
                              TandemSourceProvider, TandemStack
    dexcom/                   DexcomShareProvider
    dashboard/                DashboardEngine, DisplayModel, SnapshotStore, PumpDashStack facade
  src/commonTest/             146 tests; run on the JVM, so on Windows
  src/jvmMain/                SecureRandom + file stores (tests, desktop tooling)
  src/androidMain/            Keystore-encrypted secrets, app-private snapshot file
  src/iosMain/                Keychain, snapshot file (compiles on macOS only)
iosApp/                       SwiftUI app; project generated from project.yml (macOS)
androidApp/                   Compose app (builds on Windows)
```

`shared/` is deliberately UI-free. The iOS app, the Android app and the test suite all
consume exactly this module, and that is the only thing keeping one copy of the Tandem auth
logic instead of three.

## Development

Most of the work happens on Windows. Only the iOS UI needs a Mac.

```bash
./gradlew :shared:jvmTest            # full shared test suite, no device, no Mac
./gradlew :androidApp:assembleDebug  # Android APK (needs the Android SDK)
```

`build.bat` wraps both with a menu. See `iosApp/README.md` and `androidApp/README.md`
for the per-platform steps.

Requires JDK 17 or newer. The Gradle wrapper pins everything else.

iOS targets are declared on every host so `iosMain` stays editable on Windows, but they
only compile on macOS. Keep the `expect`/`actual` surface small for that reason — the
fewer platform actuals there are, the less there is that Windows cannot typecheck.

### How the pieces fit

`PumpDashStack` is the one object each app holds. It owns a `TandemStack` (auth + Source
provider), a `DexcomShareProvider` once credentials exist, the `DashboardEngine` that
merges them into a `DashboardSnapshot`, and the snapshot file widgets read. `refresh()`
polls whatever the polling rules allow, never throws, and returns a `DisplayModel`: every
number already formatted, every colour tier already decided, so iOS and Android cannot
disagree about what "8 u" or "Warn" means.

## Talking to Tandem

Sign-in is Tandem's own page in a web view. The app builds a standard OIDC
authorization-code request with PKCE against the same IdP the Source web app uses,
lets the user sign in there, intercepts the redirect that carries the code, and
exchanges it for tokens. The password is never typed into PumpDash. See
`iosApp/README.md` for the mechanics and `shared/.../tandem/TandemAuth.kt` for the code.

Traffic is kept to roughly what one open browser tab of Tandem Source generates, and
the rules are code, not convention (`net/PollingPolicy.kt`, with tests):

- never faster than every 5 minutes; 15 minutes when nothing better is known;
- once the pump's upload cadence is learned, poll just after the next expected upload;
- each poll is one small metadata request; the event log is only fetched when
  `lastUpload` has moved, and then only from the newest day already held;
- exponential backoff with jitter on errors, `Retry-After` honoured, a circuit breaker
  after repeated failures, and a permanent slowdown after any 429 until sign-in;
- a fixed `User-Agent: PumpDash/<version>` so Tandem can tell the app apart.

## Status

| Piece | State |
|---|---|
| Shared models, math, provider contracts | done, tested |
| Tandem sign-in (OIDC + PKCE on Tandem's page), token refresh, polling policy | done, tested |
| Pump event decoding: boluses, basal, suspend, site, battery, Control-IQ, pump CGM, IOB, insulin remaining | done, tested |
| Dexcom Share provider, one request per reading | done, tested |
| Dashboard engine, snapshot file, DisplayModel, `PumpDashStack` facade | done, tested |
| Android app: dashboard, chart, sign-ins, settings | builds; needs a phone run |
| iOS app: dashboard, chart, sign-ins, settings | written; needs first Xcode build |

Deliberately not built: widgets, Live Activities, background refresh jobs and any push
server. Without a server holding credentials they cannot stay current, and credentials
stay on the phone. The app refreshes every time it is opened, which is the design.

Things only a real account can confirm: whether Tandem grants `offline_access` (refresh
tokens), and how long its tokens live. The app handles both outcomes; it just cannot
know which until someone signs in.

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
