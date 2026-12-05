# Phadi Maps system architecture

**Source snapshot.** Git `f568ee09c12b7eee4c81e5121b0aed443896ed52`, branch `master`, on 5 December 2026. The index and working tree were clean, including untracked-file checks, before the documentation edits. Local ignored configuration and build outputs exist. Their presence does not identify the revision installed on a phone.

Phadi Maps is a native Android prototype for viewing a map, preparing a driving route, tracking a trip with handset location and sharing manually marked blind curves. A separate debug bench exercises synthetic vehicle exchange and on-device encounter warnings. Ordinary trips have real location but live oncoming traffic remains unknown. Live-road detection and controlled road validation remain open.

## Current execution paths

```mermaid
flowchart TD
    App["Phadi Maps Android"] -->|Local tracking| Location["Android location providers"]
    App -->|Online maps and search| GoogleClient["Google Maps and Places"]
    App -->|Account, routes and shared marks| Rest["Spring Boot REST"]
    App -->|Opt-in debug MQTT over TLS| Broker["Mosquitto"]
    Rest -->|JDBC| Db["PostgreSQL and PostGIS"]
    Rest -->|Route preview| GoogleRoutes["Google Routes API"]
    Rest -->|Write broker grants| Lease["Local lease directory"]
    Broker -->|Read grants| Lease
```

On the handset setup, the app reaches Spring and Mosquitto over the Windows laptop hotspot. Spring runs on Windows. Docker Compose runs PostGIS and has a separate MQTT profile. The hotspot `Start` action starts both containers and waits for their readiness before launching Spring. The PostgreSQL host port remains on laptop loopback. Spring keeps pending invitations in memory and writes paired broker grants to a shared local directory. See [Network and communication](03-NETWORK-AND-COMMUNICATION.md), [hotspot launcher](../scripts/phase4-lan.ps1) and [Compose topology](../backend/compose.yml).

| User action | Executable path |
| --- | --- |
| Open Home or show current location | `MainActivity` builds the Compose navigation tree and observes diagnostics and trip state. Home draws the configured Google map and the app's location marker when a usable fix exists. Browsing can work with location permission denied. |
| Find a destination | Home opens Search. The Android Places SDK handles autocomplete and selection and returns the destination to Home. Maps and Places use separate client configuration. |
| Calculate a route | Home sends a selected destination and current accepted origin to Spring using an authenticated REST request. Spring calls Google Routes with a server-side key. Android shows the returned polyline, distance and estimated duration in an ephemeral preview. |
| Sign in or continue locally | Account offers registration, sign-in, profile and logout, plus local use. The app restores its origin-bound refresh record through Android Keystore. Session-protected APIs validate the JWT and current account and refresh-family state. |
| Start a trip | A resumed Activity requests `TripTrackingService`. The service promotes itself to the location foreground service and takes the exclusive location subscription. This is the real handset path for speed, time, distance and GPS quality. |
| Mark a blind curve | Signed-in users enter marking mode on the existing Home map. An accepted GPS point or independently sourced coordinates can be saved with online confirmation. A map tap is preview-only by default. The local REST controller inserts a community point into PostGIS. A duplicate succeeds without a second row. Home refreshes its shared layer and may reuse a session-scoped cached projection. |
| Test an encounter | In a configured debug build, Settings exposes a paired MQTT bench during a real trip and a separate local signed replay when idle. Fixture observations drive the Kotlin predictor. The real trip's location stream stays outside the bench. |

Sources [launcher and runtime wiring](../android/app/src/main/java/com/blindcurve/app/MainActivity.kt), [Compose navigation](../android/app/src/main/java/com/blindcurve/app/ui/BlindCurveApp.kt), [trip service](../android/app/src/main/java/com/blindcurve/app/platform/TripTrackingService.kt) and [Application internals](02-APPLICATION-INTERNALS.md).

Ordinary GPS diagnostics and trip tracking can run with the map, backend, broker and peers unavailable, provided Android can acquire location. Online account actions, route calculation and shared-marker saves depend on the backend. Live map tiles, Places and Routes depend on internet. The short local signed replay uses bundled fixture data without GPS fixes or network exchange. It needs a debug build, Ed25519, granted location access and an enabled location setting. The paired bench needs authenticated Spring REST, the broker and a second enrolled account for exchange. See [trip service branches](../android/app/src/main/java/com/blindcurve/app/platform/TripTrackingService.kt) and [debug Settings](../android/app/src/main/java/com/blindcurve/app/ui/MqttBenchSettings.kt).

## Spring Boot and data boundaries

`BlindCurveBackendApplication` sets UTC before starting the Java 21 Spring Boot backend. Spring discovers components and injects controllers, services and dependencies through constructors. The current prototype uses the `local` profile by default. Its Hikari data source connects as `blindcurve_app`. Flyway uses `blindcurve_migrator` to apply and validate V1–V10 against the local schema. V3 supports account sessions. V10 adds the manual-mark table. The production profile disables in-process Flyway and the manual-mark controller is registered only for `local` or `test` with `prod` excluded. See [backend entry point](../backend/src/main/java/com/blindcurve/backend/BlindCurveBackendApplication.java), [Maven configuration](../backend/pom.xml), [default settings](../backend/src/main/resources/application.yml), [local settings](../backend/src/main/resources/application-local.yml) and [V10](../backend/src/main/resources/db/migration/V10__manual_blind_curve_marks.sql).

The paths below use `/api/v1` as their prefix unless shown with the Actuator prefix. Authenticated product paths accept the existing `USER`, `MODERATOR` and `ADMIN` roles. Those roles share one Android UI.

| REST paths | Caller and data access |
| --- | --- |
| `GET /health`, `GET /actuator/health` | App probes versioned health. Operators can also use Actuator. These health routes are public. `PostgisHealthIndicator` checks database and PostGIS availability through JDBC. |
| `POST /auth/register`, `/auth/login`, `/auth/refresh`, `/auth/logout` | Account flows. `AccountService` uses `JdbcTemplate` with `accounts`, `refresh_families` and `refresh_tokens`. Auth endpoints have no bearer requirement. Refresh and logout use the submitted refresh token. |
| `GET /users/me` | Account profile. Security checks the JWT against the active family and account, then `AccountService` reads the profile. |
| `POST /routes/preview` | Authenticated Home preview. `RouteController` validates the coordinate pair and calls `GoogleRouteProvider`. The preview has no route-specific database write. |
| `GET`, `POST /blind-curve-marks` | Authenticated Home feed and confirmed save. Local/test `BlindCurveMarks` queries and inserts the V10 table through `JdbcTemplate`. The feed exposes only IDs and coordinates. |
| `POST /mqtt/bench/scopes`, `POST /mqtt/bench/scopes/abandon`, `POST /mqtt/bench/scopes/{scope}/join`, `GET /mqtt/bench/scopes/{scope}/credentials`, `DELETE /mqtt/bench/scopes/{scope}` | Authenticated, configured debug bench. `MqttBenchEnrollment` locks the active PostgreSQL session family. `MqttBenchLeases` manages transient scope state and publishes short-lived broker grants to the local directory. Peer observations never enter PostgreSQL. |

Sources [security matchers](../backend/src/main/java/com/blindcurve/backend/security/SecurityConfiguration.java), [health controller](../backend/src/main/java/com/blindcurve/backend/infrastructure/health/HealthController.java), [account service](../backend/src/main/java/com/blindcurve/backend/security/AccountService.java), [routes controller](../backend/src/main/java/com/blindcurve/backend/routing/RouteController.java), [manual marks](../backend/src/main/java/com/blindcurve/backend/hazard/BlindCurveMarks.java) and [MQTT enrollment](../backend/src/main/java/com/blindcurve/backend/security/MqttBenchEnrollment.java).

## Evidence and discrepancies

Architecture claims follow current source and configuration first, then the latest decisions, test and operator evidence, handoff and progress, and finally historical documentation. The latest focused keyboard/coordinate transcript reports standalone Kotlin compilation and 38 passing JVM tests. The project records remaining Gradle lint and handset layout/save checks for that UI revision. It also records successful hotspot backend connectivity on one physical phone. That establishes single-phone REST connectivity at that checkpoint. Two-phone signed exchange, audible warning acceptance on the current bench and real-road validation remain open. No deployment or fresh runtime tests were performed for this documentation. See [latest progress](PROGRESS.md) and [operator handoff](HANDOFF.md).

D42 disabled Android MQTT during the simplification milestone. D45–D47 and the current code restore only an opt-in synthetic bench and use hotspot TLS for the handset setup. D18 still gates the use of downloaded hazard geometry for live advisories. Shared V10 markers never enter the predictor, and the current app has no live prediction pipeline. See [decisions](DECISIONS.md#application-simplification-decision) and [roadmap](ROADMAP.md).

## Component status appendix

`ACTIVE` means reachable from the current app or required by its local stack, subject to configuration. `EXPERIMENTAL` describes an executable synthetic or debug bench. `LEGACY` describes retained functionality outside the intended workflow. `DEFERRED` describes preserved work with a future evidence or authorization gate. `PLANNED` means the current product path is unimplemented. `UNVERIFIED` identifies a runtime or implementation claim that the checked evidence cannot establish.

| Status | Component |
| --- | --- |
| ACTIVE | Home, Search, Account, Settings, configured map and route preview, real foreground location and trip tracking, local shared marks, Spring REST, PostgreSQL/PostGIS and the documented handset hotspot setup. |
| EXPERIMENTAL | Paired synthetic MQTT, local signed replay, Kotlin synthetic encounter cues and Python engineering benches. |
| LEGACY | Admin and moderator dashboards, general hazard management, approval/publication, University hazard Demo Mode, regional overlays and prior Home designs. Their Android routes are retired. Spring still registers report, moderation, publication, dataset and informational-pin routes under their existing access rules. |
| DEFERRED | P2P and live advisory use of downloaded hazard geometry until independent matching coverage and adjacent-road regression evidence satisfy D18. |
| PLANNED | A live-road oncoming vehicle warning path using eligible real observations. |
| UNVERIFIED | Current-revision handset UI/save acceptance, two-phone bench operation and current-bench handset audio onset. |

Continue with [Application internals](02-APPLICATION-INTERNALS.md) or [Network and communication](03-NETWORK-AND-COMMUNICATION.md).
