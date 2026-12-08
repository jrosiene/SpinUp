# Spin/Up

Hands-free bike commute recording for Android.

Pedals wake up → the phone notices → it records GPS plus power and cadence from the
power-meter pedals → after you park, it writes a FIT file and uploads it to Strava.

- **Trigger:** BLE power-meter pedals (Cycling Power Service), paired as an Android
  companion device so the system wakes the app when they start advertising
- **Ride detection:** sustained speed confirms a ride; a 5-minute stop ends it; the
  idle tail is trimmed
- **Output:** standard FIT activity file → Strava upload API (marked as a commute)

Status: early scaffold. See `CLAUDE.md` for design notes and the roadmap.

## Build

```
echo "sdk.dir=/path/to/Android/Sdk" > local.properties
./gradlew :core:test          # pure-Kotlin logic, no SDK needed
./gradlew :app:assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```
