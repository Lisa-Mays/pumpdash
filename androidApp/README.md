# PumpDash for Android

Jetpack Compose app over the shared Kotlin module. Everything that talks to Tandem or
Dexcom, and every formatted value on screen, comes from `../shared`; this module is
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
  ui/DexcomSignInScreen.kt Dexcom Share credentials form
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

Secrets are AES-GCM encrypted under a non-exportable Android Keystore key
(`shared/src/androidMain/.../AndroidActuals.kt`); backups get ciphertext only. That
includes Tandem's session cookie: the sign-in WebView hands it over when the code
arrives and is then cleared, and the shared module renews the 30-minute token from it.

## Behaviour

- Opening the app polls both sources at once (unless one was polled in the last 45 s).
- While open, the shared stack polls on each source's own schedule; the screen re-renders
  every minute so ages stay honest.
- Nothing runs while the app is closed, and nothing leaves the phone except requests to
  Tandem and Dexcom themselves.
