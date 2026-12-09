# Time Economy

A focus and screen-time gating app. Productive activities earn minutes; leisure rewards spend them.
Rewards are hard-blocked when you're out of time or during sleep hours.

| Folder | What | Status |
| --- | --- | --- |
| `android/` | Kotlin + Jetpack Compose app. `core/` holds the pure-Kotlin economy rules | In progress (M1) |
| `spec/` | The economy rules in plain words, shared by every client | Done |
| `supabase/` | Sync backend (Postgres) | M3 |
| `macos/` | SwiftUI menu bar app + hosts-file helper | M4–M5 |

## Build

```sh
cd android
./gradlew :core:test        # rules only, no Android SDK needed
./gradlew :app:assembleDebug # needs the Android SDK (ANDROID_HOME or local.properties)
```
