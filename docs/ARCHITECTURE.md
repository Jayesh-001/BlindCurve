# Phadi Maps architecture

## Phase 1 application lifecycle and data flow

Activity and Compose expose Home, Search, Account and Settings. The authenticated Mark blind curve form is a child of Home. Account state is shared above navigation. Account generation, permission, synthetic mode and connectivity fence presentation state. The Home viewport survives ordinary navigation and trip transitions. Entering Search from Home can retain the existing foreground preview tracker. Leaving the GPS screens or pausing the Activity stops diagnostic ownership. Trip start relinquishes diagnostics before promoting the service, which uses the same exclusive provider and stops on trip termination or permission loss.

The ordinary trip performs local GPS tracking only. Hazard snapshot polling, report outbox scheduling and Android MQTT participation are disconnected from active startup paths. An upgraded ReportSyncWorker drains as a no-op and the old periodic repair is canceled. Room records, backend roles and previous migrations remain available for future work. The Settings debug encounter still uses the existing offline signed synthetic fixture and audio subsystem. Live Home shows communication unavailable and traffic unknown. D18 remains the prerequisite for any future verified geographic match.

The marking map reuses temporary pin state and rendering. Taps populate preview coordinates held in screen memory. A permission change discards the marking screen camera and temporary state before the map can reuse a previous GPS viewport. The independent form has separate coordinate, source reference and sharing confirmation inputs. Authenticated local `GET/POST /api/v1/blind-curve-marks` reuse the existing HTTP account session and authorization boundaries. Flyway V10 adds an isolated PostGIS point table with coordinate uniqueness. A duplicate confirmation is idempotent across users and retries. The latest 100 markers are read when an authenticated online Home map resumes. The feed carries marker IDs and coordinates only, with no user identifiers or source references. Manual points have no path into road matching, signed observations, verified publication, or warnings. The private contributor ID and source reference support attribution and duplicate investigation under the existing local database access controls. The prototype keeps them for the lifetime of the stored marker. There is no participant-facing read API for those fields. Source eligibility is self-attested and the feed conveys no provenance verification. See [D42 and D43](DECISIONS.md#application-simplification-decision) for the lifecycle and storage trade-offs.

## Phase 2 synthetic MQTT

A regular foreground trip can host one opt-in debug MQTT job. Its publisher reads only the bundled Phase 4B signed fixture templates and signs them under an ephemeral enrolled key. Its receiver uses the existing signed bench verifier and an eight-slot in-memory cache of admitted station intervals, acquisition bounds, direction, speed and uncertainty. Broker membership remains two accounts per scope. The cache supports multiple origins when admission provides independently authorized counterparts. Current enrollment provides one counterpart per device. Cache expiry and link teardown remove peer eligibility. There is no Phase 2 cache consumer in the encounter predictor or audio path.

## Phase 3 local encounter integration

The opt-in debug MQTT scope owns a local predictor adapter per device. Creator and joiner use the existing signed replay's two synthetic roles during synchronized recurring bench slots. The sender uses its own successfully published fixture position as the local track. The receiver exposes only the existing signed verifier's qualified station track while its bounded peer cache still holds a fresh observation. The existing Kotlin predictor reconciles the captures at a common time with its established uncertainty and motion bounds. MQTT and Spring Boot carry messages and authority.

A transport break keeps currently eligible samples until the original cutoff. Session retirement, trip stop, account change and consent withdrawal clear the adapter. A separate warning loop refreshes the bench result and applies the existing one-onset synthetic cue. The route, community map overlays, live GPS, offline bend audio and D18 eligibility paths remain separate.

## Phase 4 LAN bench

The opt-in hotspot debug build packages separate public HTTPS and MQTT development roots. Settings accepts a private IPv4 while the trip is idle. OkHttp and Paho derive their endpoints from that address and validate the respective certificate authority and IP identity. Session storage is scoped to the HTTPS origin. The Windows launcher binds Spring and Mosquitto to the selected laptop IPv4 and validates the operator-approved firewall scope for one or two handset addresses. PostgreSQL retains its loopback binding. Address changes renew only the server certificates under the persistent CAs and use the same APK. The emulator loopback build, backend authorization, signed observation admission, D18 and synthetic warning eligibility remain in force.

## Historical baseline

The product is a native Kotlin and Jetpack Compose Android app for route preview, driving sessions and experimental hazard advisories. The [Phase 0 specification](designs/phase-0/SPEC.md) and its [review record](designs/phase-0/goldfish_review_report.md) remain the historical baseline for matching, encounter math and safety invariants. The [roadmap](ROADMAP.md) governs current delivery scope.

## Android feature boundaries

| Package boundary | Responsibility |
| --- | --- |
| Map presentation | Interactive Google Maps SDK rendering, map selection gestures and presentation of permitted overlays. |
| Destination search | Places SDK adapter returns selectable results and reports lookup failures. |
| Route selection | Routes API returns display-only route options, distances and ETAs. Optional handoff opens Google Maps using a documented URL; another app can recalculate its route. |
| Trip management | One process-local trip session drives Home and the location foreground service. The visible Activity starts the service after explicit confirmation. The service promotes before collecting location and owns tracking until the trip ends. |
| Location tracking | The existing `LocationTracker` exposes events from fused location, with Android provider fallback when Play services is unavailable. Phase 2B uses foreground diagnostics only. Phase 2C adds the user-started location foreground service for active trips. |
| Hazard reporting | Report-pin and report history UI. Apply stationary or passenger interaction policy to pin, form and submit entry points. |
| Offline hazard repository | Room stores independent verified bundles and separate report records. Sync over Retrofit or OkHttp; replace the active bundle atomically after verification. |
| Local prediction engine | Kotlin consumes only own usable observations, independent verified geometry and optional admitted peer evidence. Runs on-device. |
| Vehicle telemetry | Defines sender, scope, epoch, acquisition times and geometry version. Owns causal telemetry validation and authorization. |
| Communication management | Initially replaceable MQTT 5/TLS transport behind a Kotlin interface. Expose transport state separately from eligible telemetry coverage. P2P is experimental. |
| Warning management | Observes local and peer eligibility with Coroutines and Flow. Owns cue priority, validity, repeat control, TTS/audio and degradation states. |

Phase 2A uses a single application module with Compose UI, Android platform adapters and domain interfaces. The table describes feature boundaries as implementations are added.

Phase 2B separates the Android callback adapter, domain fix validation and cadence measurement, diagnostics session, ViewModel and Compose. The session holds the latest usable fix in memory, uses monotonic elapsed time for age, and clears fixes on stop or permission change. The diagnostics timer and provider callbacks stop when Home loses foreground. Diagnostics have no map, internet-status or trip-preview dependency.

Phase 2C shares that adapter between diagnostics and trips under exclusive ownership. Fused cleanup chains callback removal after registration finishes and blocks new acquisition while removal remains unconfirmed. A provider availability signal alone cannot restore an old fix. Trips use the diagnostic freshness policy for display and estimated distance. Future warning consumers must apply their own tighter freshness criteria. Service, UI and notification state are process-local, and process death leaves the next launch idle.

## Local warning and map boundary

Map, search, routing, broker and backend availability are outside the local bend computation path. Use own fresh location and a usable independent hazard snapshot. Route polylines, Places coordinates, map tiles and renderer state remain on the navigation side. Use permitted Maps content for display only. Hazard pins capture personally observed locations with independent evidence such as device GNSS, with provenance recorded. Tracing or exporting Google road content into the hazard store is prohibited.

A verified hazard carries independent geometry provenance and license, stable route/segment identity, a geometry version and digest, a bounded zone and direction-specific approaches. A report and its verification state are separate from a published hazard and its eligibility to warn. A reviewed point with insufficient geometry can remain informational. Build sync around authenticated, versioned bundles with a usable validity horizon and tombstones for withdrawals. Reject invalid replacements, retain a prior usable snapshot until superseded or expired, and immediately invalidate withdrawn hazards and queued cues when the withdrawal is known. An offline device cannot know about revocations until it reconnects, so the Phase 3C exit requires a bounded offline validity policy.

Phase 3B requires a separate operator-approved hazard evidence record tied to the exact geometry digest, station interval and travel signs. Publication and geometry revocation serialize through a dataset version. Authenticated regional snapshots include canonical geometry bytes, a bounded validity horizon and explicit invalidations for previously published IDs. [API and operator reference](../backend/PHASE-3B.md).

Live vehicle detection requires current authorized and credible peer evidence. Apply the Phase 0 scope, counterpart, geometry digest, sequence, original acquisition chronology, clock and earliest-deadline rules at use and cue onset. Connected transport and fresh evidence are separate states. Missing, ambiguous or expired inputs yield degraded detection and leave other traffic unknown. Generic bend warnings continue with valid local inputs; end of trip, loss of eligibility and stale evidence invalidate affected cues.

Report interaction is enabled only for a safely parked user or by explicit passenger confirmation. A brief zero-speed reading cannot establish safe parking. While moving or when driver-side state is uncertain, suppress pin placement, report editing and submission unless the user has explicitly confirmed passenger use. Treat passenger confirmation as self-attestation and review its distraction risk before launch.

## Backend and engineering tools

Phase 3A adds a Java 21/Spring Boot modular monolith with Maven, YAML, Spring MVC, Spring JDBC, PostgreSQL/PostGIS and Flyway. Bootstrap, migration and runtime use distinct database roles. The runtime serves status-only health endpoints and performs internal spatial candidate queries. The [backend guide](../backend/README.md) describes the schema, role grants and local setup.

Phase 4A adds a loopback Mosquitto MQTT 5/TLS bench. Spring Boot issues short-lived grants to two distinct authenticated account sessions and publishes them atomically to a local directory mounted read-only by the broker. The broker enforces exact topic ACLs, expiry and connected-client eviction without contacting Spring for each packet. Only the synthetic Python clients admit signed road-relative observations. Android's debug foreground-trip connector can join an explicitly consented bench and display transport status while keeping peer evidence unknown. Broker, backend and internet state remain separate from offline tracking and bend advisories. See the [wire and transport contract](PHASE-4A-PROTOCOL.md).

Deduplication uses spatial candidates plus independent road-segment and approach evidence. Keep adjacent or ambiguous branches distinct for review. Moderators review corroboration, geometry, approaches, provenance and regulatory/licensing constraints before verification. Store pending, verified and rejected report states and an auditable history. The downloadable hazard feed contains verified, eligible records and withdrawals.

Retain Python as an independent simulation, oracle and scoring tool for motion, algorithm, network and safety assumptions. It shares fixtures and expected outcome formats with Kotlin. Generate labels from independent ground truth. Python is outside the Android runtime and deployment.

## Google Maps service gate

Start with route preview and optional Google Maps handoff. Confirm the applicable Google account terms and product presentation before enabling Google services. Google's general Maps terms restrict high-risk use. The warning computation remains independent, and that separation does not by itself establish contractual eligibility. Before in-app navigation, confirm commercial eligibility, Cloud access, applicable terms and integration implications. The current Android Navigation SDK replaces the standalone Maps SDK within an app. Recheck both requirements and terms at Phase 5.

Sources checked 2 December 2026. [Maps terms](https://cloud.google.com/maps-platform/terms) Â· [Routes policies](https://developers.google.com/maps/documentation/routes/policies) Â· [Navigation SDK policies](https://developers.google.com/maps/documentation/navigation/android-sdk/policies) Â· [Navigation SDK setup](https://developers.google.com/maps/documentation/navigation/android-sdk/setup-overview) Â· [Maps URLs](https://developers.google.com/maps/documentation/urls/get-started) Â· [Android location foreground service](https://developer.android.com/develop/background-work/services/fgs/service-types).
