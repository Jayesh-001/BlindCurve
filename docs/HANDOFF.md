# BlindCurve operator handoff

**3 December 2026. Phase 3C software acceptance complete.** The acceptance record contains 125 passing tests, a successful Android debug APK build and passing lint. Phase 4A is ready for a separate development conversation. The handset checklist and real-road safety evidence remain open.

Read the [current roadmap](ROADMAP.md), [architecture](ARCHITECTURE.md) and [Android setup guide](../android/README.md). The historical [Phase 0 specification](designs/phase-0/SPEC.md), [review dispositions](designs/phase-0/goldfish_review_report.md), [original review target](designs/phase-0/REVIEWED-SPEC.md), [specialist research](designs/phase-0/SPECIALISTS.md) and [source register](designs/phase-0/SOURCES.md) remain available. Reuse them when relevant.

## Phase 2A checkpoint

- **Operator verification.** Gradle 9.4.1, the Android SDK and bundled JDK 25.0.3 were configured. Debug APK build, Gradle unit tests and lint passed. Lint reported 0 errors and 9 warnings. The operator resolved `PropertyEscape` by correctly escaping the Windows SDK path in `local.properties`.
- **Physical-device check.** Installed and launched on a OnePlus CPH2767 running Android 16. The operator checked Home, Settings, precise location permission and display of the internet connectivity indicator. Live vehicle detection displayed as unavailable.
- **Agent verification.** Four foundation JUnit tests passed outside Gradle. The domain and connectivity adapter compiled, and standalone AAPT2 resource checks passed. The earlier agent Gradle and ADB attempts encountered DNS and socket errors. The agent independently verified the Android Git exclusions.
- **Initial manual test record.** The Phase 2A smoke report did not itemize Destination Search, Report a Hazard, approximate or denied permission, trip-preview start/end or internet indicator transitions. The later overall regression result is recorded below.
- **Remaining lint warnings.** `OldTargetApi`, `AndroidGradlePluginVersion`, four `GradleDependency` warnings, `NewerVersionAvailable` for Kotlin Coroutines, `DataExtractionRules` and `MissingApplicationIcon`. No upgrade is required for this checkpoint.

## Phase 2B checkpoint

- From Home, **Current location** opens stationary-use confirmation and starts an in-memory foreground diagnostic session. Stop, leaving Home, or activity pause clears the observations. Trip Preview still has its own controls. Live vehicle detection remains unavailable.
- The default request interval is 1 second. Configurable diagnostic thresholds are 5 seconds for stale fixes, 10 seconds for missing observations and 50 m for poor horizontal accuracy. The cadence display uses recent delivered, distinct, accepted observations. Fused fixes can include sources other than GNSS, and approximate or offline delivery may be slower or unavailable.
- The operator built the debug APK and installed it on the OnePlus CPH2767 before the dependency correction. Home, Settings, dark theme and status-bar contrast passed. The apparent duplication was a scrolling screenshot artifact. The Gradle XML reports corroborate 15 passed, 0 failed and 0 skipped. Earlier agent checks also passed for standalone Kotlin/JUnit, Compose UI and ViewModel compilation, and AAPT2 resource linking.
- The corrected debug APK passed archive integrity and contains Fragment 1.3.0. The agent read the post-correction Gradle reports, which show 15 unit tests, 0 failures, 0 errors and 0 skipped, plus lint with 0 errors and 13 warnings. `InvalidFragmentVersionForActivityResult` is absent.
- The operator confirmed live fixes on the corrected build on OnePlus CPH2767, Android 16, with precise location permission. Stationary observations were 7.1-11.1 m horizontal accuracy, about 100 ms fix age, 1.00 Hz received cadence, 0 km/h and Unknown travel bearing. Stop GPS diagnostics cleared readings. These preliminary observations carry no benchmark claim.
- Phase 2C covers active trip tracking and a foreground location service. Google Maps remains scheduled for Phase 5A with a separate approval path if brought forward.

## Phase 2C checkpoint

- Start from a visible Home screen after confirming and granting foreground location. The service promotes before acquiring fixes. Its ongoing notification shows tracking availability and has an End trip action. With notifications off, use Home to end a trip.
- Home and the service share an in-memory trip state. One process-wide diagnostics session releases acquisition before a trip subscribes. The service clears fixes on stop, rejects callbacks during teardown, retries fused callback removal and reports failure if removal cannot be confirmed. New subscriptions wait for or retry that removal. A provider-ready event alone cannot revive the previous fix.
- Independent review identified failed-promotion handling, fused cleanup and handoff races, stale-fix recovery and notification-denial behavior. The implementation addresses those paths. Physical-device lifecycle verification remains separate.
- Agent checks passed for full Kotlin production and test source compilation with cached libraries, standalone AAPT2 resource linking, and 25 standalone JUnit tests. Gradle was blocked by a cache lock, then a daemon connection failure on retry. ADB failed to create its interrupt socketpair. These checks do not certify an installable Phase 2C APK.
- The operator then passed the full Gradle debug APK build, unit-test task and lint, installed and launched the APK on OnePlus CPH2767 running Android 16, and verified trip start/end, the elapsed-time and estimated-distance summary and the targeted foreground-service device checks. A stationary trip showed 2 min 54 s and 0.00 km.

## Phase 2D handoff

- The foreground service feeds accepted Phase 2C observations into offline bend matching. The debug demo has a separate warning session and reads a debug-only fixture derived from the Python hairpin. No verified live-road data is bundled, so live trips show hazards unknown.
- Candidate intervals use the GNSS uncertainty disk across all eligible road edges. A compact, unique road/station match and credible signed displacement are required for an approach. The service uses a 100 ms watchdog and bounds cues by the acquisition deadline. Offline speech preparation uses a fixed phrase and visual guidance continues when audio cannot play.
- Key experimental gates are an uncertainty radius of `2 × reported horizontal accuracy + map allowance + 2 m`, a single station interval at most 24 m wide, 0.8–2 s direction history, direction deadband 0.5 m, an approach envelope of 80 m for the entire interval, and 30 m moving-away distance for rearm. Reachability is capped at 25 m/s. The endpoint speed model uses +2/−5 m/s² bounds and checks qualifying measured speed/course for consistency. Audio and visual cues expire at acquisition age 1 s. A centered straight with 1 m map allowance has a cold-start reported accuracy radius limit near 4.5 m. Low coverage at poorer accuracy is expected.
- The [independent review](designs/phase-2d-review.md) identified pre-stop history, conclusive reversals and audio submission being counted as playback. The implementation now resets motion in those cases and tracks player timeline progress. Actual audible onset still requires device measurement.
- The agent verified Python fixture equivalence and digest, AAPT2 resource linking, cached Android/Compose source compilation and all 42 JUnit tests. The Gradle wrapper could not open its cached distribution lock. ADB started and listed no devices. The existing build outputs predate Phase 2D.

## Phase 2 operator closure

- The operator reported that the Android build, unit tests and lint checks passed. On the physical OnePlus CPH2767, the operator confirmed real GPS acquisition, active trip tracking, background and locked-screen tracking, trip termination and resource cleanup, synthetic blind-turn warning generation, audible warning delivery, offline synthetic advisory operation, phone audio restriction handling, and separation of synthetic and real hazard data.
- This closes prototype acceptance. The closure report supplied no measurements, test counts or performance benchmarks. Verified live-road geometry, hazard coverage, GPS uncertainty under real-road conditions, measured audible onset, and safety validation remain open. The [Phase 2D review](designs/phase-2d-review.md) retains the live-road acceptance blocker. Live trips continue to show hazards unknown where verified data is unavailable.

From `D:\BlindCurve\android`, use the configured Android Studio JDK and run:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

## Phase 0 acceptance

- All four independent assignments returned findings on revision A. Revision B corrects terminal speed after acceleration/braking, requires a simultaneous in-zone meeting, and defines stopped-vehicle priority, presentation expiry and repeat cues.
- The receiver binds observation origin to counterpart and transport, checks original acquisition chronology, and enforces the earliest evidence/authorization/clock cutoff. The same privacy boundary applies before sending station data.
- The offline control, fixed holdout mix, common impairment traces and warm timing denominator distinguish local capability from delivery and audio outcomes. The acceptance gates are specified. Their outcomes remain unmeasured.
- Revision B and its review dispositions at `f7371b1` satisfied the design gate for the operator's conditional Phase 1A authorization. Future safety and performance verification remain open.

## Phase 1A checkpoint

- Use `simulation.geometry.synthetic_hairpin()`. The fixture has 337 ordered coordinates, reference length 334.2477796076938 m, and a closed zone from 120 m to 214.2477796076938 m. Route ID is `synthetic-hairpin`, geometry version is `1`, and this run's digest is `cd50f357618f77eeb3d10c074e2450a94c7968cdfc7b266144ea59aded6bedfb`.
- Ten analytic and validation tests passed in the isolated Python 3.13.9 environment. Matplotlib generated a verified PNG. Setup and run commands are in the [simulation guide](../simulation/README.md). The locally sourced NumPy build emitted an MKL initialization warning during rendering. The render and image integrity check succeeded.
- The geometry uses a planar centerline and a labeled blind interval. Reference stations follow the analytic arc, while interpolation follows nearby polyline chords. The fixture provides no real sight-distance, terrain or lane model.

## Phase 1B checkpoint

- Load the [sample scenario](../simulation/scenarios/two_vehicles.json) with `load_scenario`. Construct `MotionSimulation` with the road and the loaded scenario. Query `truth_at(t)` for continuous reference states and use `observations()` for sampled states with east/north coordinates.
- Pytest passed 23 cases. The animation command in the [simulation guide](../simulation/README.md) generated an 81-frame demo. The Python environment is unchanged from Phase 1A.
- Motion follows each vehicle's fixed direction and piecewise constant acceleration. Braking stops at zero. A later positive acceleration can restart travel in the same direction. A route endpoint is absorbing. Observations are exact samples of the synthetic truth at this milestone.
- When encounter validation is authorized with its corresponding Android phase, use the continuous trajectory as the reference for independent encounter labels. Keep truth outside predictor inputs and use the current [acceptance boundary](ROADMAP.md).

## Phase 3A handoff

- Open the [backend guide](../backend/README.md) for the Windows setup, IntelliJ project JDK, Maven build and tests, database and Flyway inspection, health checks, and restart commands.
- Phase 3A uses Java 21, Spring Boot, JDBC, Flyway and a persistent local PostGIS database. Bootstrap, schema migration and runtime access use separate database roles. Runtime access supports health and the internal nearby road-candidate query.
- Report review and independently sourced zone verification have separate records and status. Synthetic fixtures exist only under test resources. Verification of provenance evidence, moderator activity, publication and offline validity require later milestones.
- The operator started the PostGIS container and Spring Boot and confirmed successful responses from both Postman health endpoints. PostgreSQL initially rejected the JVM timezone `Asia/Calcutta`. Launching with `-Duser.timezone=UTC` resolved the failure. The project launcher and Maven forks now apply UTC at JVM startup, and the application sets it before Spring initializes.
- The operator verified Maven verify BUILD SUCCESS with 5 unit and 8 Failsafe PostgreSQL/PostGIS tests passed, 0 failures, 0 errors and 0 skipped. Testcontainers connected to Docker Desktop and PostgreSQL 17.12 was operational. Flyway V1 and V2 succeeded, preserved history and re-entered successfully. UTC and the packaged launcher worked. Spring Boot listened on 8080. Both health endpoints returned HTTP 200 UP, changed to HTTP 503 DOWN during the database outage and recovered to HTTP 200 UP after database restart with the same Spring Boot process.
- Phase 3A adds no field evidence for real-road coverage, GPS uncertainty or safety acceptance.

## Phase 3B handoff

- V3–V5 add authentication, private reports, audited review and evidence-bound publication. The [operator guide](../backend/PHASE-3B.md) has the local JWT setup, Maven commands, role provisioning and Postman walkthrough. Use the existing volume and credentials.
- The [independent review record](designs/phase-3b-security-review.md) documents findings and code corrections. The [Android integration contract](PHASE-3C-ANDROID-CONTRACT.md) defines the future client boundary.
- The Phase 3B checkpoint recorded 8 unit and 12 integration passes, including both corrected spatial cases. Phase 3C subsequently verified the expanded integration suite.
- The operator confirmed Spring Boot and PostgreSQL/PostGIS are operational, Flyway V1–V5 succeeded, registration works, USER, MODERATOR and ADMIN accounts are provisioned, and login returns HTTP 200 with access and refresh tokens.
- The expanded disposable PostGIS suite passed all 14 integration and REST tests. It covers profile and role restrictions, refresh and logout, report ownership and idempotency, moderation, synthetic publication rejection, dataset retrieval and invalidation. Its fabricated positive publication fixture stays inside disposable PostGIS. Retain applicable deployment-specific and deferred Postman checks. Positive real-data publication, withdrawal and geometry revocation require independently approved evidence. [Phase 3B operator guide](../backend/PHASE-3B.md) and [manual checklist](PHASE-3C-ACCEPTANCE.md#deferred-phase-3b-postman-checks).

## Phase 3C software acceptance

- The operator's final targeted run in Windows PowerShell passed Environment and Python simulation. The inspected transcript `test-logs/regression-20261203-140655-995.log` records both JDKs, the Android SDK, Docker Linux engine, emulator access and all 23 simulation passes. NumPy's `mkl-service` import warning is a local environment maintenance observation. The corrected runner logs the warning and evaluates the native exit code.
- Surefire, Failsafe and Gradle XML confirm 8 backend unit, 14 disposable PostGIS/REST and 76 Android JVM passes. Existing ADB TestRunner logs confirm 4 instrumentation passes on `emulator-5554`. This gives 125 passing tests with the simulation results. The debug APK build, Room/KSP generation and lint passed. Lint reported zero errors and 19 warnings. See [progress](PROGRESS.md) for the historical CI and local verification attempts.
- Preserve the [Android integration contract](PHASE-3C-ANDROID-CONTRACT.md), [review dispositions](designs/phase-3c-postimplementation.md) and [D18](DECISIONS.md). Downloaded hazard-only snapshots remain outside live matching until independently verified candidate coverage includes plausible neighboring roads and adjacent-road regressions establish eligibility. Keep report pins out of warning inputs and show unknown when coverage is missing or empty. Use the [OnePlus acceptance procedure](PHASE-3C-ACCEPTANCE.md) for separate handset evidence. GPS uncertainty, actual hazard coverage, field audio timing and real-road safety validation require separate evidence and authorization.
- Retain the [hybrid testing workflow](../AGENTS.md). Run relevant suites directly where permitted. Use [test-all.ps1](../test-all.ps1) from normal Windows PowerShell when sandbox permissions block Docker, Gradle or device access, then inspect the transcript and reports. The REST suite uses disposable PostGIS. Hosted CI remains a secondary check.

## Phase 4A handoff

- The Phase 3C software acceptance condition for Phase 4A is satisfied. Start in a new development conversation. Begin by mapping the approved scope to the [Phase 0 communication, telemetry and safety constraints](designs/phase-0/SPEC.md) and the existing backend session and Android foreground trip service. Phase 4A implementation and review are pending. Phase 4B requires separate explicit approval.
- Introduce pinned Mosquitto and MQTT 5 clients with authenticated TLS and hostname verification. Provide isolated development and disposable test brokers. Extend backend Compose without replacing PostGIS or deleting its volume. Generate local certificates and credentials outside version control and keep broker access private. Use Spring Boot integration where required.
- Bind MQTT enrollment and credentials to the existing authenticated account and session and a scoped pseudonymous identity. Enforce exact publish and subscribe permissions and session and region isolation. Deny anonymous access, wildcards and impersonation. Verify revocation for connected clients and document the enforcement boundary after logout or revocation.
- Define a versioned, bounded telemetry payload with authenticated origin, sequence, original acquisition time, location or approved road-relative position, horizontal uncertainty, optional speed and direction, geometry version where applicable and observation expiry. State units and coordinate conventions. Minimize precise location disclosure and avoid storing continuous trajectories. Validate size, numeric values, scope, freshness, sequence and clock uncertainty. Preserve the Phase 0 acquisition-age gate.
- Follow the Phase 0 transport baseline of QoS 0 for replaceable telemetry, Clean Start, Session Expiry 0, short message expiry, bounded buffering, fresh sends after reconnect and no retained observations. Document trade-offs and test duplicates, out-of-order observations, outages, recovery and bounded backoff. Tie Android transport to the consented foreground trip and authenticated session. Release it when the trip ends or authorization is revoked. Keep guest GPS and offline bend advisories independent of MQTT. Show Internet, backend, MQTT and peer availability separately. Missing or stale peer evidence remains unknown.
- Use two deterministic enrolled clients and a disposable broker for TLS, credential, ACL, spoofing, isolation, revocation, validation, replay, freshness, reconnect, outage and resource-bound tests. Cover Android trip cleanup and offline advisory independence. Use a focused independent security, privacy and transport review after implementation. Keep physical bench checks separate. Encounter prediction, oncoming warnings, road-clear indications, Google Maps, P2P and SOS are outside Phase 4A.
- Suggested GitHub Desktop commit summary for this checkpoint is `test: complete Phase 3C software acceptance`.

## Remaining limitations and evidence gates

| Boundary | What remains to establish |
| --- | --- |
| Mathematical model | Acceleration limits, GNSS allowance and causal motion signs are synthetic assumptions. Unseen reversals, bias and overlapping arms can produce misses or confidently wrong tracks. The 24 m width gate can reject even a centered cold-start fix above 4.5 m reported radius. Publish the resulting misses and unknown time. |
| Simulation | A longitudinal meeting is an encounter proxy. Lane conflict, actual visibility, grade, independent stacked roads, unequipped vehicles and human reaction cannot be validated by this fixture. Missing evidence remains unknown. |
| Security and radio | The simulator exercises trust inputs and time-boundary behavior. Real credential provisioning/revocation, confidential peer channels, drift bounds, replay handling across restart, SDK disclosure and end-to-end deadlines require two-device evidence. An enrolled sender can report plausible false positions. |
| Device and driver | The prototype passed operator-reported background, locked-screen and phone audio restriction checks. Mountain NLOS contact, first authenticated observation, service survival and warning behavior across field conditions and OS suspension, actual audio latency, energy and usefulness to a driver remain unverified. A frozen OS cannot guarantee a repaint deadline. No personal telemetry collection or field trial is authorized. |
| Performance | Nominal point gates: recall ≥90%, false-positive approaches ≤5%, ≥3 s lead for ≥80% of all nominal positives, warm all-trigger p95 ≤600 ms. Count missed onsets and unknown outcomes. At every specific use, upper observation age ≤1 s. All invariant cases must pass, including zero unauthorized disclosures, stale specific cues and clearance outputs. |

The Phase 0 design ledger has no unresolved design blocker. The Phase 2D live-road acceptance blocker remains open. Safety acceptance and measured performance require independent verification on future implementation evidence.
