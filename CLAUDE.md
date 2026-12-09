# Spin/Up — context for Claude Code

Personal Android app (single user: Joel). Automatically detects a bike commute, records
GPS + power/cadence from Favero Assioma pedals, writes a FIT file, and uploads it to
Strava (which already syncs to Ride with GPS). No manual start/stop.

## Why it's built this way (decisions already made — don't relitigate without reason)

- **Record ourselves, don't drive another app.** RWGPS and Garmin expose no way for a
  third-party app to start their recorder. We write our own FIT and upload it.
- **Strava as the upload target.** Self-serve API app, OAuth, `POST /api/v3/uploads`
  takes FIT. Strava→RWGPS sync already exists on Joel's account. Garmin Connect has no
  individual upload API; out of scope.
- **Trigger = the pedals waking up**, not activity recognition. Assiomas sleep and start
  advertising BLE (Cycling Power Service 0x1818) when cranked. The pedals are paired as a
  *companion device*; `CompanionDeviceManager.startObservingDevicePresence` makes Android
  wake `PedalPresenceService` when they appear, even if our process is dead, and
  `REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND` allows the FGS start.
- **Joel swaps the pedals between bikes.** The gravel/all-road bike is the commuter and
  always has them, but road/group rides will also wake the app (and may be recorded by a
  Garmin head unit → duplicates). Plan: auto-upload only if the ride starts or ends near
  a saved place (home, UW, moonlighting sites); otherwise ask via notification. Plus a
  Quick Settings tile to pause auto-recording for the day.
- **Separate app from kilo-joule** (Joel's call).
- Phone: **Pixel 8 Pro** (stock Android; little OEM battery-killing). minSdk 33.

## Layout

- `core/` — pure Kotlin/JVM, no Android. **All decision logic lives here and is unit
  tested.** `./gradlew :core:test` runs without an Android SDK.
  - `CyclingPower.kt` — 0x2A63 Cycling Power Measurement parser + cadence from crank events
  - `RideDetector.kt` — state machine: ARMED → RECORDING → FINISHED / ABANDONED.
    Thresholds in `DetectorConfig` (confirm ≈20 s at ≥8 mph, 5-min stop timeout,
    faster end if pedals gone, 3-min pre-roll so the start isn't lost)
  - `Sample.kt` — merged 1 Hz sample; also the journal line format
  - `Geo.kt` — haversine, FIT semicircles, `CommuteRule`
  - `RideSummary.kt` — totals for lap/session
- `app/` — Android
  - `pairing/PedalPairing` — CDM association (system picker filtered to 0x1818) + start observing
  - `presence/PedalPresenceService` — CompanionDeviceService; appeared → `RideRecorderService.arm()`
  - `recorder/RideRecorderService` — FGS (location|connectedDevice). Feeds RideDetector once per
    second; on Start writes an **append-only journal** (crash-safe), on Stop trims the idle tail,
    exports FIT, hands off to upload
  - `ble/PowerMeterClient` — GATT, notifications on 0x2A63, auto-reconnect
  - `location/LocationSource` — fused provider, 1 Hz high accuracy
  - `fit/FitExporter` — Garmin FIT SDK (`com.garmin:fit`): file_id, events, records, lap, session, activity
  - `upload/Strava.kt` — token refresh, multipart upload with `commute=1`, WorkManager retry,
    `UploadScheduler` + `SavedPlaces` (phase 2, partly stubbed)
  - `ui/MainActivity` — permissions, pairing, "Arm now" test button, ride list with Share

## Status

Scaffold written from a chat session **without an Android SDK available**, so `:app` has
never been compiled. `:core` compiles and its 16 tests pass.

### First task: get `:app` building
1. `local.properties` with `sdk.dir=...` (and later `strava.clientId` / `strava.clientSecret`).
2. `./gradlew :core:test` then `./gradlew :app:assembleDebug`.
3. Expect small API-shape fixes. Most likely suspects:
   - AGP 9 built-in Kotlin: `app/build.gradle.kts` deliberately does **not** apply
     `org.jetbrains.kotlin.android`. If Kotlin sources aren't compiled, check AGP docs for the
     current built-in-Kotlin setup.
   - `CompanionDeviceService.onDevicePresenceEvent` / `DevicePresenceEvent` (API 36) and
     `ObservingDevicePresenceRequest.Builder().setAssociationId()` signatures.
   - Garmin FIT SDK Kotlin property setters in `FitExporter` (Java setters take boxed types).
   - OkHttp 5 `Response.body` nullability.
   Versions in `gradle/libs.versions.toml` were the latest stable as of 2026-12-08.

### Phase 1 (goal: pedals → FIT on the phone)
- [ ] Build + install on the Pixel (`adb install`), grant permissions, pair pedals
- [ ] Verify **background wake**: kill the app, spin the cranks, confirm the "Pedals awake"
      notification appears. If `startForeground` throws, the service posts a notification
      with the exception name; check `adb logcat -s RideRecorder PedalPresence`.
      Watch for the while-in-use location restriction on a location FGS started from the
      background — "Allow all the time" location is requested as insurance.
- [ ] Ride a commute; FIT appears in the list; Share → upload to Strava by hand; sanity
      check power/cadence/distance against the Garmin if one was running
- [ ] Recover orphaned `.journal` files on launch (crash during a ride) — `RideFiles.orphans`
- [ ] Tune `DetectorConfig` from real rides (train tracks, long lights)

### Phase 2 (automatic upload)
- [ ] Strava OAuth: register an API app (callback domain `localhost`), use
      `https://www.strava.com/oauth/mobile/authorize` with scope `activity:write`, redirect to
      a custom scheme handled by an activity, exchange code → store `StravaTokens`
- [ ] Saved places UI (use current location to add)
- [ ] Non-commute rides: notification with "Upload" / "Discard" actions
- [ ] Quick Settings tile: pause auto-record until tomorrow (`Prefs.pausedUntilMs`)
- [ ] Poll upload status / surface duplicate errors

## Conventions
- **Shipping a build** = `scripts/ship.sh`: tests, assembles debug APK, copies it to `~/spinup-dist`,
  served on the tailnet at `https://jrlab.tail64a3f5.ts.net:8444/` (one-time
  `sudo tailscale serve --bg --https=8444 ~/spinup-dist`). Give Joel the printed link.
- Keep Android-free logic in `core/` with tests; keep `app/` thin.
- Never commit `local.properties` or Strava secrets.
- Joel prefers brief, technical explanations; mid-level coder — keep code readable over clever.
