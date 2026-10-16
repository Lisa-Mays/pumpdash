# Tip Jar (parked for a later update)

Taken out of PumpDash 1.0 on 2026-10-15, and kept here so it can come back as an update.
Nothing in this folder is built: Gradle and the iOS project only read `shared/`,
`androidApp/` and `iosApp/`.

## The idea

Settings > Tip Jar offers a few optional tips. Each is an in-app purchase that unlocks
nothing. App Store Review Guideline 3.1.1 allows tipping the developer, and Google Play bills
it as a one-time product. It is always called a tip, never a donation, because both stores
treat "donation" as charity fundraising, which needs nonprofit status.

**Decision: the largest tip is $4.99.** PumpDash depends on Tandem Source, so no one should
pay a large amount for an app whose future Tandem controls. The old $9.99 "Big thanks"
product is gone from the catalog. Its heart icon is kept, because the thank-you card still
draws it.

| Product ID | Name | US price |
|---|---|---|
| `tip_small` | Small coffee | $0.99 |
| `tip_coffee` | Coffee | $2.99 |
| `tip_lunch` | Lunch | $4.99 (the cap: no larger product exists) |

## What is here

| File | Goes back to |
|---|---|
| `shared/TipJar.kt` | `shared/src/commonMain/kotlin/com/pumpdash/core/tips/TipJar.kt` |
| `shared/TipJarTest.kt` | `shared/src/commonTest/kotlin/com/pumpdash/core/TipJarTest.kt` |
| `android/TipJarScreen.kt` | `androidApp/src/main/kotlin/com/pumpdash/app/ui/TipJarScreen.kt` |
| `android/TipIcons.kt` | `androidApp/src/main/kotlin/com/pumpdash/app/ui/TipIcons.kt` |
| `android/TipJarViewModel.kt` | `androidApp/src/main/kotlin/com/pumpdash/app/TipJarViewModel.kt` |
| `ios/TipJarStore.swift`, `ios/TipJarView.swift`, `ios/TipIcons.swift` | `iosApp/PumpDash/TipJar/` |
| `ios/Palette-TipArt.swift.txt` | pasted back inside `enum Palette` in `iosApp/Shared/DesignSystem/Palette.swift` |

- **The wording** (intro, thank-you, pending, failed, unavailable) is in `shared/TipJar.kt`, so
  both apps say the same thing.
- **The icons** are drawn in code from the same numbers on both platforms (`TipIcons.swift`,
  `TipIcons.kt`), with their own fixed colours (`TipArt` on iOS, `TipArtColors` on Android).
  They are the only motion in the app, on that screen only, and they stay still with Reduce
  Motion or animations off.
- **Commit `86aa0c8`** has everything as it was wired in, if a detail below is missed.

## How it worked

- **iOS: StoreKit 2.** Every transaction is finished as it arrives. A listener started at
  launch finishes Ask to Buy approvals and interrupted purchases.
- **Android: Play Billing.** Every purchase is consumed as soon as Play reports it, which also
  acknowledges it. Play refunds anything not acknowledged within three days. A pending tip is
  settled on the next resume.
- **Prices:** each screen shows the store's own localized price, never the US price above.

## Bringing it back

**Shared:** move the two files back.

**Android:**
1. Move the three files back.
2. In `gradle/libs.versions.toml`, add `play-billing = "9.1.0"` under `[versions]` (check for
   a newer version). Under `[libraries]`, add
   `play-billing = { module = "com.android.billingclient:billing", version.ref = "play-billing" }`.
3. In `androidApp/build.gradle.kts`, add `implementation(libs.play.billing)`.
4. In `AppViewModel.kt`, add `TipJar` to `enum class Screen`. In `back()`, send
   `Screen.TipJar` to `Screen.Settings`.
5. In `MainActivity.kt`:
   - Add `private val tips: TipJarViewModel by viewModels()`.
   - Add an `onResume()` override that calls `tips.reconcileIfPending()`.
   - Add the route `state.screen == Screen.TipJar -> TipJarScreen(state, vm)`.
6. In `SettingsScreen.kt`, add this item between Data & privacy and About:
   `ListSection(header = "Support PumpDash", footer = TipJar.settingsFooter, rows = listOf({ LinkRow(TipJar.title) { vm.show(Screen.TipJar) } }))`

**iOS:**
1. Move the three Swift files back into `iosApp/PumpDash/TipJar/`.
2. Paste the `TipArt` block back into `Palette.swift`.
3. In `PumpDashApp.swift`, add `.onAppear { TipJarStore.shared.start() }` to `RootView()`.
   This finishes tips that complete outside the Tip Jar.
4. In `SettingsView.swift`, add `TipJarSettingsSection()` after the Data & privacy section.

**Stores:**
- App Store Connect > the app > Monetization > In-App Purchases: one **Consumable** per ID
  above.
- Play Console > the app > Monetize with Play > Products > One-time products: one per ID.
- The product IDs must match exactly.
- Change the Play content rating answer for in-app purchases back to Yes.
- Check the listing rules in `pumpdash/app-store-submission.md` (no mention of tips in the
  listing).
