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


```bash
git show tauri-archive:src/components/GlucoseChart.tsx
```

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
