# Decisions

| ID | Adopted decision | Reason and consequence |
| --- | --- | --- |
| D01 | Use native Codex specialists with the main thread as Elephant. Start with three open child threads. | Retain project history in one place and bound parallel work. Independent Goldfish reviewers share the same budget. |
| D02 | Store EGM artifacts under `docs/designs/`. | Keep briefs and review evidence alongside the decisions they inform. |
| D03 | Keep independently collected geometry and prediction on the Android side of the offline boundary. | Weak connectivity and unavailable visualization must not prevent analysis of usable local inputs. |
| D04 | Treat MQTT 5.0 over TLS with Mosquitto and Spring Boot as the planned connected path. Keep P2P experimental. | A common evidence policy is needed when identical observations arrive over different transports. |
| D05 | Prioritize the native Android product after Phase 1B. Keep Python as a standalone engineering and scoring tool. | Python enables reproducible algorithm, network and safety validation against independent truth. Android development can proceed while corresponding simulator extensions are scheduled where needed. Revisit scope if a feature lacks an independent test oracle. |
| D06 | Use Google Maps, Places and Routes for navigation presentation, with an independent hazard and warning data path. | Start with route preview and optional Google Maps handoff. In-app navigation remains gated on current Google terms, eligibility and SDK fit. Recheck before integration. |
| D07 | Separate submitted reports from published, verified hazard geometry. | A single report or pin cannot justify encounter predictions. Document independent evidence, review and offline validity before enabling warning use. |
| D08 | Use a Kotlin/Compose application and a Spring Boot modular monolith with PostgreSQL/PostGIS. | Establish Android behavior first and add backend features in Phase 3. Revisit component separation only as measured operational requirements warrant it. |
| D09 | Phase 2A uses a single app module and map, location, hazard and warning interfaces. | Keep the initial project credential-free and defer production adapters to their milestones. Target API 36 and set the device floor to API 26. Revisit the device floor with handset evidence. |
| D10 | Use Phase 2B for stationary foreground GPS diagnostics and Phase 2C for active trip tracking. Schedule Google Maps for Phase 5A unless separately approved earlier. | Verify handset location quality and lifecycle independently of mapping. Use fused location where Play services is available and platform providers otherwise. Revisit the experimental cadence, age and accuracy settings after device evidence. |
| D11 | Make active trips explicit, service-owned and process-local. Share one location subscription with diagnostics. | A visible Activity requests startup, and the service promotes before declaring tracking. Termination clears fixes, acknowledgement gates ownership transfer, and process death leaves a new launch idle. Revisit sampling, cleanup latency and distance thresholds with device evidence. |
| D12 | Use Spring JDBC for Phase 3A spatial access and Flyway for schema and grant changes. Provision PostGIS as a bootstrap task. Give the migrator schema ownership and the runtime user minimal read access. | Native parameterized SQL makes SRIDs, metre calculations and index expressions explicit. The runtime cannot modify reports or published geometry. Revisit grants alongside authenticated write paths and the moderation audit in Phase 3B. |
| D13 | Store WGS 84 point, line and polygon geometries in degrees. Cast to geography for metre-based candidates. Link each zone to a geometry version and record directional approaches as ordered stations. | The reviewed contract separates a report pin from a verified zone. Draft fields hold evidence references and a digest. Revisit canonical digest encoding, moderation evidence, station/zone alignment and publication eligibility before enabling verified warning data. |

## Open decisions

The operator provisionally accepted D03-D04, synthetic geometry, road-relative encounters and the experimental targets on 2 December 2026. The final [specification](designs/phase-0/SPEC.md) keeps prediction local, uses simultaneous station overlap within the restricted zone and retains quiet/unknown states for missing evidence. The broker forwards telemetry for two enrolled clients; Spring Boot provisions scope off the warning path. These choices keep one causal predictor testable offline. Reconsider thresholds, matching complexity or a second transport only against paired coverage, false-alert, lead and energy evidence. The [review ledger](designs/phase-0/goldfish_review_report.md) records the safety and security trade-offs.

| Question | Owner of the proposal | Evidence needed |
| --- | --- | --- |
| Which geometry, matching and uncertainty thresholds support a bend advisory? | Geospatial and simulation | Labeled positive and negative scenarios |
| Which age bounds, clock assumptions and peer identities are acceptable? | Network and backend | Delay, replay and clock-disagreement cases |
| How should the device indicate degraded capability and limit repeated audio? | Android and QA | Observable state transitions and usability evaluation |
| What should be retained from participant telemetry and for how long? | Backend and network | Data inventory and security review |
| What report evidence, parked/passenger interaction policy and bundle validity window will be accepted? | Android, geospatial, backend and QA | Moderation cases, gesture/submit guards, offline expiry and withdrawal tests |
| Which Maps agreement and Routes credential boundary apply? | Android and operator | Account-specific terms review, restricted access design and successful failure-path tests |
