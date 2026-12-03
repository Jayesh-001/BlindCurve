# BlindCurve roadmap

BlindCurve is an experimental native Android navigation and road hazard advisory app. Each milestone requires operator authorization. Phase 1B is checkpointed at `e723b8e`. Phase 2A was separately authorized on 2 December 2026. See [progress](PROGRESS.md) for verification status and [handoff](HANDOFF.md) for the next approval boundary.

| Phase | Deliverable | Acceptance evidence |
| --- | --- | --- |
| Setup and 0 | Agent environment, architecture and feasibility | Project setup and the [historical Phase 0 design and reviews](designs/phase-0/SPEC.md) are recorded. Its earlier schedule is preserved at `e723b8e`. |
| 1A–1B | Independent Python geometry and deterministic two-vehicle motion | Existing checkpoint includes unchanged hairpin geometry, separate truth and observations, 23 passing pytest cases and a two-car demo. |
| **2A** | Native Kotlin and Compose foundation | Wrapper builds and unit tests pass without credentials. Debug APK launches on a device, all four destinations work, and permission and trip-preview states are visible. Record any blocked checks. |
| 2B | Real GPS and foreground diagnostics | Live and unavailable states are distinguishable on a device. Check stale/cached and duplicate fixes, actual received cadence, permission levels, recovery, and offline handling. Stop acquisition on exit from diagnostics or foreground. |
| 2C | Active trip tracking and foreground location service | User starts and ends a driving session from the foreground. Check visible service notification, app backgrounding, permission loss, service shutdown and no location acquisition after trip end. |
| 2D | Local blind-turn advisories using independent test hazards | With the app backgrounded or the map/internet disconnected, a valid local approach produces a hands-free cue and a straight control produces none. Stop, suspend, permission loss, invalid geometry and audio failure have explicit outcomes. |
| 3A | Java Spring Boot modular monolith and PostGIS | Maven build and JUnit pass. Flyway starts a clean PostgreSQL/PostGIS database, migrations repeat safely and a spatial query is exercised. |
| 3B | Authentication, community reporting, moderation and verified publication | Validate migrations V3–V5, session and role boundaries, concurrent reports and decisions, evidence-bound publication and invalidations. Confirm synthetic rejection and unknown real-road coverage. |
| 3C | Room, offline sync and Android reporting | **Software acceptance complete on 3 December 2026.** The debug APK and lint passed, with 125 passing tests across backend, Android JVM, emulator instrumentation and Python. [Handset verification and applicable manual API checks](PHASE-3C-ACCEPTANCE.md) remain separate. D18 governs eligibility of downloaded hazard data for live advisories. |
| 4A | Secure MQTT 5 over TLS and controlled transport verification | The Phase 3C software prerequisite is satisfied. Begin in a separate development conversation from the [handoff](HANDOFF.md#phase-4a-handoff). Use two enrolled synthetic clients to verify scoped exchange, TLS, identity and topic enforcement, revocation, freshness, replay rejection and offline independence. Keep physical-device bench evidence separate. Connectivity alone never establishes peer availability. |
| 4B | Live oncoming vehicle prediction in Kotlin | Python and Kotlin replay shared fixtures against independent truth. Check exact same-time in-zone overlap, stopped peers, absent peers, wrong branches and stale onset suppression. |
| 4C | Network resilience and GPS uncertainty | Replay delay, duplicates, clock skew, outage, stale and biased or ambiguous GNSS fixes. Verify degradation and recovery, and measure actual eligible-to-onset behavior and availability. |
| 5A | Interactive Google Maps | Map pans and zooms, current location and recenter work for a granted fix, and denied, approximate, disabled, stale and lost location have usable states. Verify map-layer failure separately. |
| 5B | Destination search and routing | Select a Places result. Show each route offered by Routes with estimated duration and distance, including single-route and no-route results. Verify service failures and optional Google Maps handoff. In-app navigation requires separate approval, current SDK eligibility and a compatible integration plan. |
| 5C | Experimental P2P | Approve feasibility and terms separately. Use shared telemetry admission and verify authentication, ordering and expiry across transports. |
| 6 | Controlled evaluation and independent safety review | Review stratified results, misses, false cues, lead time, audio/lifecycle behavior, energy and unknown time. Keep the app experimental pending professional validation. |

Python work after Phase 1B is scheduled with the Android feature it validates. Reuse the old 1C–1F criteria where relevant. Local cue replay supports 2D, encounter fixtures and the oracle support 4B, and uncertainty, impairment and benchmarks support 4C and 6. The simulator keeps causal observations and scoring truth separate. Its synthetic tests cannot stand in for Android lifecycle, handset radio, audio or professional road validation.

Google Maps integration can move forward only with separate approval. Its acceptance checks and contractual gate still apply.

## Required software and external prerequisites

| When | Software and access |
| --- | --- |
| 2A | Android Studio, JDK 17 or a Gradle 9.4.1-supported newer JDK, Android SDK Platform 37, Build Tools 36.0.0, Platform-Tools, and Gradle wrapper access to its distribution and the build repositories. Test on an Android 8.0/API 26+ phone or emulator. See the [Android setup guide](../android/README.md). |
| 2B-2C | Android handset or emulator. Phase 2B uses Play services fused location where present and Android providers elsewhere. GPS diagnostics require no map billing or keys. |
| 2D–3C | Independently sourced test hazards; Room; Java and Maven; Spring Web and Spring Data; PostgreSQL with PostGIS; Flyway. Android HTTP uses Retrofit or OkHttp. |
| 4A onward | Eclipse Mosquitto, TLS and enrollment infrastructure, Spring Integration MQTT where required and an MQTT 5-compatible Android client. Use disposable broker instances and deterministic clients for automated verification. Use controlled test devices for separate physical bench evidence. |
| 5A-5B | Google Play services test handset or emulator image, billing-enabled Google Cloud project, separately restricted Maps and Places client credentials, and approved Routes access with a verified credential boundary. |
| Engineering verification | Existing Python environment and pytest, JUnit, Android instrumentation tests, and language-neutral algorithm fixtures shared between Python and Kotlin. |
