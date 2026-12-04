# Phadi Maps roadmap

The operator authorized **Phase 6A** while the second handset is unavailable. Phase 4 LAN implementation, certificate preparation, APK build and lint passed by operator report. Phase 4 and Phase 5 physical acceptance remain open. This sequence supersedes hazard management, regional dataset expansion and experimental P2P as delivery priorities. Previous milestones and evidence remain below.

| Phase | Deliverable | Acceptance evidence |
| --- | --- | --- |
| **1** | Application simplification | Four primary screens, shared account experience, authenticated independent blind-curve marking, navigation preview and a single GPS owner. Verify absence of deferred background behavior and that live traffic stays unknown. |
| 2 | MQTT communication integration | Scoped device enrollment, TLS broker setup and consent-bound signed observation exchange on an isolated bench. Exercise reconnect, stale packets and revocation. |
| 3 | Local encounter predictor integration | Consume the Phase 2 ephemeral cache through the existing verified admission and freshness boundaries. Exercise synthetic positive and negative controls before any live eligibility decision. |
| **4** | Local Wi-Fi backend connectivity and physical handset installation | Verified local server and broker endpoints, trusted TLS and a stationary install and connectivity check on both handsets. |
| 5 | End-to-end two-phone acceptance | Prove enrollment, mutual observation reception, isolation, cleanup, unknown states and eligible controlled cues. Preserve independent road and audio gates. |
| **6A** | Application usability and delivery preparation | Map-first Home, compact trip controls, concise connectivity and marking UI, focused Android verification and emulator handoff. |
| 6 | Final application delivery | Reproducible build, installation and operator handoff with the acceptance evidence and unresolved safety boundaries. |

Hotspot configuration now supports one reusable debug APK and one or two explicitly authorized handset IPs. Phase 4 and Phase 5 two-handset acceptance remain open. Each later phase requires its own authorization. D18 and separate controlled-road validation carry forward.

## Historical baseline

Phadi Maps is an experimental native Android navigation and road hazard advisory app. Each milestone requires operator authorization. Phase 1B is checkpointed at `e723b8e`. Phase 2A was separately authorized on 2 December 2026. See [progress](PROGRESS.md) for verification status and [handoff](HANDOFF.md) for the next approval boundary.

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
| 4A | Secure MQTT 5 over TLS and controlled transport verification | **Software acceptance closed on 3 December 2026.** Combined operator regressions verify 175 distinct passing automated cases. See [acceptance evidence](PROGRESS.md). Android debug peer availability stays unknown. Handset and real-road validation remain separate. |
| 4B | Oncoming vehicle encounter prediction | Software acceptance closed with 213 distinct passing cases. Handset audible onset remains deferred. D18 still gates live inputs. |
| 4C | Network resilience and GPS uncertainty | **Software acceptance closed on 3 December 2026.** All eight consolidated stages passed with 220 distinct passing cases. Physical audio, handset communication, D18 and real-road validation remain open. |
| 5A | Interactive Google Maps | **Software acceptance closed on 3 December 2026.** 228 distinct passes. Operator verified the renamed APK build and lint, Home branding, keyed tiles, attribution and the current location marker. Remaining [manual map checks](PHASE-5A-MAPS.md#interactive-rendering-verification) are open. |
| 5B | Destination search and route preview | Software acceptance closed 4 December. Stationary keyed and affected final-revision checks passed. Separate manual and physical checks remain open. See the [Phase 5B operator guide](PHASE-5B-ROUTING.md). |
| Regional pilot | Local bend candidate builder | Implemented with passing software regression and reproducible OSM output. Independent corridor evidence remains open. See [pilot results](REGIONAL-PILOT-RESULTS.md). |
| University prototype | Google Maps First with independent study-area overlay | Implementation and focused JVM verification complete. Operator APK, lint, PostGIS and stationary rendering acceptance pending. See the [demo guide](GOOGLE-DEMO-OPERATOR.md). |
| Prototype revision | Ordinary active-trip interaction and administrator informational hazards | Implemented. Focused standalone JVM and compile checks passed. APK, lint, V6 integration and stationary acceptance remain open. See [active-trip operator guide](ACTIVE-TRIP-MAP-OPERATOR.md). |
| 5C | Experimental P2P | Awaiting explicit approval. Assess Android compatibility and offline discovery, define an authenticated connection lifecycle and exercise shared admission on a stationary two-device synthetic bench. |
| 6 | Controlled evaluation and independent safety review | Review stratified results, misses, false cues, lead time, audio/lifecycle behavior, energy and unknown time. Keep the app experimental pending professional validation. |

Python work after Phase 1B is scheduled with the Android feature it validates. Reuse the old 1C–1F criteria where relevant. Local cue replay supports 2D, encounter fixtures and the oracle support 4B, and uncertainty, impairment and benchmarks support 4C and 6. The simulator keeps causal observations and scoring truth separate. Its synthetic tests cannot stand in for Android lifecycle, handset radio, audio or professional road validation.

The independent itinerary explorer is deferred. After the university prototype acceptance, the proposed next milestone is the stationary experimental P2P bench, subject to explicit authorization.

## Required software and external prerequisites

| When | Software and access |
| --- | --- |
| 2A | Android Studio, JDK 17 or a Gradle 9.4.1-supported newer JDK, Android SDK Platform 37, Build Tools 36.0.0, Platform-Tools, and Gradle wrapper access to its distribution and the build repositories. Test on an Android 8.0/API 26+ phone or emulator. See the [Android setup guide](../android/README.md). |
| 2B-2C | Android handset or emulator. Phase 2B uses Play services fused location where present and Android providers elsewhere. GPS diagnostics require no map billing or keys. |
| 2D–3C | Independently sourced test hazards; Room; Java and Maven; Spring Web and Spring Data; PostgreSQL with PostGIS; Flyway. Android HTTP uses Retrofit or OkHttp. |
| 4A onward | Eclipse Mosquitto, TLS and enrollment infrastructure, Spring Integration MQTT where required and an MQTT 5-compatible Android client. Use disposable broker instances and deterministic clients for automated verification. Use controlled test devices for separate physical bench evidence. |
| 5A-5B | Google Play services test handset or emulator image, billing-enabled Google Cloud project, separately restricted Maps and Places client credentials, and approved Routes access with a verified credential boundary. |
| Engineering verification | Existing Python environment and pytest, JUnit, Android instrumentation tests, and language-neutral algorithm fixtures shared between Python and Kotlin. |
