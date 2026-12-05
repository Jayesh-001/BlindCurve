# Phadi Maps application internals

**Source snapshot.** Git `f568ee09c12b7eee4c81e5121b0aed443896ed52`, branch `master`, on 5 December 2026. The index and working tree, including untracked files, were clean before the documentation edits. The paths below were followed through their callers in that checkout.

## Startup and build variants

The manifest launches `MainActivity` and declares the non-exported `TripTrackingService` with the `location` foreground-service type. `MainActivity` creates `LocationDiagnosticsViewModel` through a ViewModel factory backed by `TripRuntime.diagnostics`. It obtains `BackendRuntime`, collects internet, GPS, trip and backend health state, and mounts `BlindCurveApp`. `BlindCurveApp` collects the account state and the debug bench view. The configured backend is probed while the Activity lifecycle is started, with a 60-second delay after each check. Runtime composition uses constructor calls, singleton holders and the ViewModel factory.

```mermaid
classDiagram
    direction TB
    MainActivity ..> LocationDiagnosticsViewModel : creates
    MainActivity ..> BackendRuntime : obtains
    MainActivity ..> TripRuntime : starts trips and observes state
    TripRuntime ..> TripTrackingService : starts
    TripRuntime *-- TripSession : retains process state
    TripRuntime *-- ExclusiveLocationTracker : shares tracker
    ExclusiveLocationTracker --> AndroidLocationTracker : delegates
    TripTrackingService --> TripSession : promotes and tracks
    BackendRuntime *-- AccountSession : constructs
    AccountSession --> HttpAccountApi : backend adapter
    AccountSession --> KeystoreAccountVault : refresh storage
    HttpAccountApi --> BackendHttp : sends requests
```

| Build path | Actual contents and behavior |
| --- | --- |
| `main` | Kotlin and Compose in a single app module. `com.blindcurve.app` is the application ID. Compile SDK 37, target SDK 36, minimum API 26 and Java 17 source/target compatibility. |
| `debug` | Default backend `http://127.0.0.1:8080`, with a debug-only cleartext loopback exception. Paho MQTT 5, debug fixture assets and optional public CA assets support the bench and hotspot. Runtime Ed25519 availability further gates the debug features. |
| `release` | Separately configured Maps and Places keys and an HTTPS backend origin. Backend is unconfigured without an origin. The release MQTT and debug trust functions return `null`, and Settings omits the debug bench and replay. |
| `test` and `androidTest` | JVM resources include `simulation/scenarios`. Instrumentation covers selected runtime and UI behavior. The debug APK separately packages `simulation/scenarios/signed-encounter` for its replay. |

Sources [Gradle configuration](../android/app/build.gradle.kts), [manifest](../android/app/src/main/AndroidManifest.xml), [launcher](../android/app/src/main/java/com/blindcurve/app/MainActivity.kt), [runtime construction](../android/app/src/main/java/com/blindcurve/app/remote/BackendRuntime.kt), [trip composition](../android/app/src/main/java/com/blindcurve/app/platform/TripRuntime.kt) and [release adapter](../android/app/src/release/java/com/blindcurve/app/remote/MqttBenchPlatform.kt).

## Navigation, Home and route preview

`BlindCurveApp` registers **Home**, **Search**, **Account** and **Settings**. Home is the start destination. Its header opens Account or Settings. The search action opens Search, and a selected destination returns to Home. Settings contains audio, connectivity and GPS diagnostics. Where the LAN debug build enables it, Connectivity can change the laptop's private IPv4 outside a trip.

Home renders a configured online Google map directly. It keeps a session-memory `HomeViewport` for browsing, recentering and following a usable fix. The first usable fix can initialize an untouched viewport. A gesture switches the viewport to browsing so a later fix does not take over. During marking, the existing map and camera remain mounted while follow and route framing are suspended. The marking controls occupy a scrollable panel below the map. `adjustResize`, the navigation container's consumed Scaffold padding and `imePadding`, and focused-field relocation in forms keep input and actions reachable in the resized viewport. Handset acceptance of that layout is still open.

Google Maps draws the basemap, destination, selected route, app-controlled position and accuracy overlay, and the shared marker layer. While offline or checking connectivity, a nonempty, session-eligible snapshot lets the Maps SDK show those markers with `MapType.NONE`. The renderer still needs its configured Maps SDK and Google Play services. If the SDK or key configuration is unavailable, Home shows an availability message. The separate local synthetic replay pauses the map. Current `HomeMap` opens online tiles when configured and online. See [Home map](../android/app/src/main/java/com/blindcurve/app/ui/HomeMap.kt), [viewport policy](../android/app/src/main/java/com/blindcurve/app/ui/HomeMapState.kt) and [keyboard helper](../android/app/src/main/java/com/blindcurve/app/ui/KeyboardVisibility.kt).

Search is available to guests. It sends text to Places autocomplete with a session token, then fetches the selected place. Calculating a route requires a current signed-in session, resumed Home, validated internet, and an accepted position up to five seconds old. Eligible approximate and poor-accuracy fixes can serve as the origin. Android applies a ten-second request cooldown and cancels pending work when request eligibility changes. `RoutePreview.kt` submits origin and destination to `/api/v1/routes/preview` and decodes the polyline. Home displays distance and estimated duration and supports selecting among any supplied results. The provider requests `DRIVE`, `TRAFFIC_UNAWARE` and an `OVERVIEW` polyline. The preview expires after five minutes, on connectivity loss, or when the destination, account or session generation, location access or synthetic session state changes. See [Places integration](../android/app/src/main/java/com/blindcurve/app/ui/DestinationSearch.kt), [Home route lifecycle](../android/app/src/main/java/com/blindcurve/app/ui/BlindCurveApp.kt), [route client](../android/app/src/main/java/com/blindcurve/app/ui/RoutePreview.kt) and [Google route provider](../backend/src/main/java/com/blindcurve/backend/routing/GoogleRouteProvider.java).

## Account session and ordinary trip

`AccountScreen` uses `AccountSession` for registration, sign-in, profile and sign-out, with a local path for guests. `HttpAccountApi` calls Spring through `BackendHttp`. The access token stays in memory. The refresh record is encrypted with Android Keystore-backed storage and tied to the configured REST origin. Session generations fence in-flight work against account changes. The session serializes refresh and records an in-flight marker before rotation. Ambiguous rotation can require signing in again. Spring stores password hashes and hashed refresh tokens, rotates refresh credentials and validates each protected request against the account and active refresh family. See [account UI](../android/app/src/main/java/com/blindcurve/app/ui/AccountScreen.kt), [session coordinator](../android/app/src/main/java/com/blindcurve/app/remote/AccountSession.kt), [vault](../android/app/src/main/java/com/blindcurve/app/remote/KeystoreAccountVault.kt) and [account service](../backend/src/main/java/com/blindcurve/backend/security/AccountService.java).

Home location display starts foreground diagnostics when permission is already granted and the Home entry is resumed. Settings can start or stop diagnostics outside an active trip. An ordinary trip can run as a guest and offline with coarse or precise location access. On Android 13 and later, the first missing-notification-permission prompt returns before starting the trip. The user can retry startup after the prompt. Starting hands over the single location subscription, then `TripTrackingService` checks permissions and providers, promotes itself and calls `TripSession.track`. `AndroidLocationTracker` uses Play services fused location when available and Android providers otherwise. The code requests a 1-second diagnostics interval and a 200 ms trip interval. Delivered cadence depends on the device and provider. Process-local trip state drives elapsed time, estimated distance, fresh speed and GPS availability. The ongoing service continues an ordinary trip when the Activity pauses. Ending from Home or the notification stops tracking and releases the service. Process death leaves a new launch idle. Real trip location feeds local presentation and distance estimation. Live traffic remains unknown. See [trip service](../android/app/src/main/java/com/blindcurve/app/platform/TripTrackingService.kt), [trip session](../android/app/src/main/java/com/blindcurve/app/domain/TripSession.kt) and [location adapter](../android/app/src/main/java/com/blindcurve/app/platform/AndroidLocationTracker.kt).

## Mark and share a blind curve

1. A signed-in user opens **Mark blind curve** on Home. Tapping the ready online map updates one preview pin in `CurveMarkDraft`. The single text field accepts latitude followed by longitude. Valid text or GPS can reveal the selected point if it lies outside the idle viewport.
2. **Use current GPS location** checks for a current, precise, non-mock available fix with accuracy at most 50 m from the existing trip or foreground diagnostics. The capture request waits up to 12 seconds. A captured point gets the built-in GPS reference. Changing its position manually requires the independent-source flow.
3. **Copy coordinates** writes a numerical pair as plain text. Pasting that pair into a fresh draft uses the independent-source reference and explicit share confirmation. The coordinate field still recognizes an older `[Google Maps preview]` suffix if it appears in pasted text, and edits within an existing map-derived draft stay preview-only. The older combined-entry checkpoint describes Copy emitting that suffix. The current Copy implementation emits the pair alone.
4. Unedited map taps are preview-only by default. A direct map-pin save requires `BC_GOOGLE_MAP_PIN_PERSISTENCE` in both the Android build environment and the Spring process environment. The project records provider permission as a prerequisite for enabling it. The ordinary save path uses device GPS or independently attested coordinates and requires confirmation and validated connectivity.
5. On explicit **Save and share**, `AccountSession` posts to `/api/v1/blind-curve-marks`. GET and POST both require a signed-in account. Spring registers `BlindCurveMarks` only under `local` or `test`, excluding `prod`. The controller validates inputs, normalizes pole longitude and the antimeridian, and inserts a WGS 84 point into `manual_blind_curve_marks`. Exact normalized duplicates return `200` and new rows return `201`. Either response closes the draft, shows feedback and triggers a Home feed refresh.

The server's feed contains up to the 100 newest marks and returns IDs and coordinates. The database also holds the marker's account ID, source reference and creation time. `BlindCurveCache` stores one sanitized snapshot in private SharedPreferences with a session permit and a 24-hour limit. Feed responses `403` and `404` invalidate the snapshot. A transport failure or other unsuccessful refresh may leave an unexpired snapshot visible as cached. The triangle and 75 m circle indicate a community point. The count within about 1 km uses only loaded marks and the current accepted location, regardless of route membership. The marks serve Home presentation only. See [form and save](../android/app/src/main/java/com/blindcurve/app/ui/MarkBlindCurve.kt), [coordinate rules](../android/app/src/main/java/com/blindcurve/app/ui/CurveCoordinates.kt), [feed overlay](../android/app/src/main/java/com/blindcurve/app/ui/BlindCurveOverlay.kt), [cache](../android/app/src/main/java/com/blindcurve/app/remote/BlindCurveCache.kt) and [mark SQL](../backend/src/main/java/com/blindcurve/backend/hazard/BlindCurveMarks.java).

## Synthetic encounter warnings

The ordinary trip service calls `MqttBenchRuntime.trackTrip`. The hook returns unless debug transport, HTTP and Ed25519 are available, then stays idle until the signed-in operator opts in from Settings. `SyntheticMqttFixture` supplies all published observations and the local track. `SignedBenchPeer` admits the enrolled counterpart's samples and derives a peer track. `MqttEncounterBench` evaluates those tracks with `EncounterPrediction`. Home can show a warning above its scrollable trip panel while the current trip, account and evidence are eligible. With missing or expired peer evidence, traffic remains unknown.

The separate **Run signed synthetic encounter** Settings action starts a short local `SignedSyntheticRun` from the bundled fixture. It takes the synthetic service branch before ordinary GPS tracking or MQTT begins. Location permission and enabled device location are checked at startup and during replay. The replay stops when the Activity pauses. Settings displays its transient result and evidence diagnostics, which clear when the run ends.

Both debug paths can play a synthetic cue through `SyntheticEncounterCue` and `OfflineAdvisoryAudio`. The audio adapter uses an installed offline English text-to-speech voice to prepare local playback, and respects the preference, audio focus, device policy and current warning eligibility. Visual status and audio can differ when a voice or playback is unavailable. Python runs separately for engineering and validation. Gradle includes shared parity data in JVM tests and packages the signed replay fixture as a debug asset. Runtime prediction executes in Kotlin on the handset. See [debug replay UI](../android/app/src/main/java/com/blindcurve/app/ui/SyntheticEncounterDemo.kt), [Kotlin predictor](../android/app/src/main/java/com/blindcurve/app/domain/encounter/EncounterPrediction.kt), [offline audio](../android/app/src/main/java/com/blindcurve/app/platform/OfflineAdvisoryAudio.kt) and [Python simulator](../simulation/README.md).

## Component status appendix

| Status | Component |
| --- | --- |
| ACTIVE | Single Activity and Compose navigation, shared Home renderer, inline marking, account sessions, real GPS and the location foreground service, the SharedPreferences mark snapshot. |
| EXPERIMENTAL | Debug Paho/MQTT pairing, local signed replay, in-memory synthetic peer cache, local prediction and optional synthetic audio. |
| LEGACY | Android admin and moderation screens, general reports, University hazard Demo Mode, study overlays and superseded Home layouts. Spring report and moderation controllers remain registered. The Room report outbox and downloaded hazard cache classes are retained without active product callers. `BackendRuntime` cancels `report-outbox-repair` and a previously queued `ReportSyncWorker` returns success without touching the network or outbox. The retired hazard polling loop has no active startup call. |
| DEFERRED | Direct Google pin persistence pending provider permission, and downloaded hazard input eligibility pending independent matching coverage under D18. |
| PLANNED | A live-road encounter path using eligible real observations. |
| UNVERIFIED | Latest handset keyboard layout, inline marking and save/refresh checks, and physical current-bench audible onset. |

The [Phase 6A handoff](HANDOFF.md#phase-6a-emulator-verification) still mentions an earlier online map consent prompt. The current renderer opens online tiles when configured and online, and can show cached markers with tiles disabled when offline.

See [System architecture](01-SYSTEM-ARCHITECTURE.md), [Network and communication](03-NETWORK-AND-COMMUNICATION.md) and [latest operator checks](HANDOFF.md#verify-home-map-marking-on-the-oneplus).
