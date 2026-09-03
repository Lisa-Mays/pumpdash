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
| iOS widget / lock screen | WidgetKit + ActivityKit |
| Android UI | Jetpack Compose |
| Android widget | Glance |

The earlier Tauri + React implementation is preserved at the `tauri-archive` tag. Any file
from it can be read back without checking it out:

```bash
git show tauri-archive:src/components/GlucoseChart.tsx
```

## Why the data layer is not in the UI

The desktop app runs its data layer as a Python FastAPI sidecar. That cannot ship on
mobile, and neither can a webview: **a widget and a background refresh task both run in a
process with no UI attached.** Anything the widget needs has to live somewhere both the app
and an extension can reach.

So the providers, the auth, the event decoding and the glucose math all live in `shared/`,
and each platform contributes only its UI and its widget surface.

## Layout

```
shared/                       Kotlin Multiplatform. No SwiftUI, no Compose, no Android.
  src/commonMain/kotlin/com/pumpdash/core/
    model/                    GlucoseReading, PumpStatus, DashboardSnapshot
    provider/                 CgmProvider + PumpProvider contracts
    math/                     glucose zones, trend, summary, time formatting
    net/                      PollingPolicy: when a provider may talk to a server
    auth/                     PKCE, TokenSet, TokenStore (expect/actual)
    tandem/                   TandemAuth, TandemSourceClient, TandemSourceProvider, TandemStack
  src/commonTest/             runs on the JVM, so it runs on Windows
  src/jvmMain/                SecureRandom + file token store (tests, desktop tooling)
  src/iosMain/                Keychain actuals (compiles on macOS only)
  src/androidMain/            Keystore + DataStore actuals (not yet)
iosApp/                       SwiftUI app; project generated from project.yml (macOS)
androidApp/                   Gradle module (Windows, not yet)
```

`shared/` is deliberately UI-free. The iOS app, the Android app, both widget extensions and
the test suite all consume exactly this module, and that is the only thing keeping one copy
of the Tandem auth logic instead of three.

## Development

Most of the work happens on Windows. Only the iOS UI needs a Mac.

```bash
./gradlew :shared:jvmTest        # full shared test suite, no device, no Mac
./gradlew :shared:build
```

Requires JDK 17 or newer. The Gradle wrapper pins everything else.

iOS targets are declared on every host so `iosMain` stays editable on Windows, but they
only compile on macOS. Keep the `expect`/`actual` surface small for that reason — the
fewer platform actuals there are, the less there is that Windows cannot typecheck.

### Adding the Android target

Not wired up yet. When it is, `shared/build.gradle.kts` gains `androidTarget()`, and
`settings.gradle.kts` needs Google's Maven repo in both `pluginManagement` and
`dependencyResolutionManagement` — AGP is not published to Maven Central. Both places have
a commented `google()` marking the spot.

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

## Roadmap

1. `shared/` models, math, provider contracts — **done**
2. `shared/` Tandem auth, polling policy, `TandemSourceProvider` — **done**
3. iOS app: sign-in, dashboard shell — **written, needs first build on a Mac**
4. `shared/` pump event decoding (IOB, basal, boluses, CGM from pump)
5. `DexcomShareProvider`
6. iOS widget, then Live Activity
7. Android app
8. Push server for near-live iOS updates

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
