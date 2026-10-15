# PumpDash for Android

Jetpack Compose app over the shared Kotlin module. Everything that talks to Tandem, and
every formatted value on screen, comes from `../shared`; this module is
layout, navigation and the sign-in WebView.

```
src/main/kotlin/com/pumpdash/app/
  PumpDashApplication.kt   gives the shared module its Context
  StackHolder.kt           one PumpDashStack per process
  AppViewModel.kt          UI state, refresh, sign-in operations, screen switching
  MainActivity.kt          Compose host, resume hook
  ui/DashboardScreen.kt    hero number, stats, connect cards, banners
  ui/GlucoseChart.kt       Canvas chart: range band, markers, basal steps
  ui/PumpCards.kt          pump status grid
  ui/TandemSignInScreen.kt WebView driven by the shared SignInFlow
  ui/OnboardingScreen.kt   first run: Welcome, the medical-use notice, Tandem sign-in
  ui/SettingsScreen.kt     accounts, units, region
```

## Build on Windows

Double-click `build.bat` and choose `[4] Android APK`, or from a prompt:

```
build.bat apk
```

Needs the Android SDK. Installing Android Studio once puts it in
`%LOCALAPPDATA%\Android\Sdk`; `build.bat` writes `local.properties` pointing there. The
APK lands in `androidApp\build\outputs\apk\debug\androidApp-debug.apk`; install with
`adb install -r` on a phone with USB debugging on, or open the folder in Android Studio
and press Run.

## Try it without a phone

The Android Emulator in Android Studio runs the app on Windows. In Device Manager, create
a virtual device whose system image is marked **Google Play** (a "Google APIs" image has
no Play Store). Then either:

- **Quick:** build option 4 and drag `androidApp-debug.apk` onto the emulator window.
  Everything works except the Tip Jar.
- **Through Google Play:** sign the emulator in to a Google account on the Internal
  testing tester list, open the track's opt-in link in the emulator's Chrome, and
  install from the Play Store. This is the only way the Tip Jar shows its products:
  Play Billing answers only for an app installed from a Play track. Add the same account
  under Play Console > Settings > License testing so purchases are test purchases.

## Release to Google Play

Double-click `build.bat` and choose `[10] Play bundle` (`build.bat play`). It:

1. runs `commit.bat` first if anything is uncommitted, so every upload matches a commit;
2. on the first run, creates the upload key in `%USERPROFILE%\.pumpdash-signing\`
   (`pumpdash-upload.jks` plus `upload.properties`, which holds its random password).
   It is outside the repo so it can never be committed. **Back that folder up.** Google
   Play App Signing holds the real app signing key; this one only proves uploads come
   from you, and Play Console can reset it if it is lost, but uploads stop until then;
3. builds `bundleRelease` signed with that key, with `versionName` from `expo.version` in
   `app.json` (the same version the iPhone build shows) and a `versionCode` of minutes
   since 2026-01-01 UTC, so every bundle is higher than the last without a counter file;
4. copies the result to `build\play\PumpDash-<version>-<versionCode>.aab` and opens
   Explorer on it.

Upload it in Play Console under Test and release > Testing > Internal testing > Create new
release. Internal testing is the TestFlight equivalent: up to 100 testers by email, and
builds are usually available within minutes. The account is an organization account, so
there is no 12-tester closed-test requirement before production.

`applicationId` (`com.pumpdash.app`) becomes permanent on Google Play with the first
upload. The iPhone bundle id is `com.hopes.pumpdash`.

Everyday builds (option 4, `gradlew build`) do not need the key and keep `versionCode` 1.
`-Ppumpdash.signing=<path to upload.properties>` points Gradle at a key somewhere else.

Secrets are AES-GCM encrypted under a non-exportable Android Keystore key
(`shared/src/androidMain/.../AndroidActuals.kt`); backups get ciphertext only. That
includes Tandem's session cookie: the sign-in WebView hands it over when the code
arrives and is then cleared, and the shared module renews the 30-minute token from it.

## Behaviour

- Opening the app polls Tandem at once (unless it was polled in the last 45 s).
- While open, the shared stack polls on Tandem's schedule; the screen re-renders
  every minute so ages stay honest.
- Nothing runs while the app is closed, and nothing leaves the phone except requests to
  Tandem itself.
