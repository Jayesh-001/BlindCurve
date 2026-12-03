# BlindCurve operator handoff

**3 December 2026. Phase 3B implementation complete.** The latest Maven reports show all 20 tests passed. The operator deferred the remaining manual Phase 3B regression to consolidated end-to-end testing and authorized MVP-first Phase 3C for a separate conversation. Phase 2 and Phase 3A acceptance remain complete.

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
- The latest Surefire and Failsafe XML reports show 8 unit and 12 integration tests passed, with 0 failures, 0 errors and 0 skips. Both corrected spatial cases passed in the full suite. The earlier two assertion failures are superseded by this result.
- The operator confirmed Spring Boot and PostgreSQL/PostGIS are operational, Flyway V1–V5 succeeded, registration works, USER, MODERATOR and ADMIN accounts are provisioned, and login returns HTTP 200 with access and refresh tokens.
- The expanded disposable PostGIS suite now automates profile and role restrictions, refresh and logout, report ownership and idempotency, moderation, synthetic publication rejection, dataset retrieval and invalidation. Its fabricated positive publication fixture stays inside disposable PostGIS. The new scenarios await a successful Testcontainers run. Real publication still requires independently approved evidence. [Phase 3B operator guide](../backend/PHASE-3B.md).

## Phase 3C handoff

- Quality-first Phase 3C is authorized. The [independent pre-implementation review](designs/phase-3c-preimplementation.md) records the design resolutions and regression cases. Reuse the [Android integration contract](PHASE-3C-ANDROID-CONTRACT.md) and the existing Phase 3B APIs.
- Execute connectivity, authentication, offline reporting, verified snapshots, advisory integration and consolidated verification in sequence. Preserve existing offline advisory behavior. Keep report pins out of warning inputs and treat missing or empty coverage as unknown.
- The 3C.1 transport adapter, debug-only loopback configuration and tests are in the Android worktree. Use [the OnePlus acceptance procedure](PHASE-3C-ACCEPTANCE.md) for ADB reverse and operator build commands. Gradle execution and new dependency resolution remain unverified in the agent sandbox.
- The 3C.2 account coordinator persists an encrypted refresh record and marks it unavailable before rotation. A confirmed unsent failure can resume the same session. An ambiguous result or restart with the marker requires sign-in. Six standalone coordinator tests passed with a fake API. Device-backed storage, integration and network tests remain pending.
- The report UI, owner-scoped Room outbox, WorkManager scheduler, regional hazard wire parser, transactional cache and trip advisory feed are integrated in source. The standalone suite passed 71 Kotlin/JUnit tests, including auth coordination with a fake API, regional validation, retirement and warning transitions. Gradle must still verify the actual transport, generated Room code, packaging and lint. A device or emulator must run the instrumentation cases.
- Use [test-all.ps1](../test-all.ps1) for regression. It includes independent environment, Maven, Android, Python and device routes. The [CI workflow](../.github/workflows/ci.yml) provides hosted build runners. The expanded REST suite runs in disposable PostGIS using [test-rest.ps1](../scripts/test-rest.ps1). No test contacts the persistent development database.
- The [independent review](designs/phase-3c-postimplementation.md) identifies the remaining matching coverage requirement. Downloads are stored and validated, and the live trip uses signed offline data or other independently eligible inputs. The current wire feed stays outside live matching. Real-road validation and safety acceptance remain open.
- The operator reported that the hosted backend and simulation jobs passed for `490ab8e`. The Android job stopped at SDK installation with `sdkmanager: command not found` and exit 127. Its APK build, real OkHttp and other JVM tests, generated Room output, lint and instrumentation remain pending.
- Run `47038481462` passed the backend and simulation jobs, Android SDK installation, and Gradle 9.4.1 startup per the operator. Android project configuration failed because legacy KSP registered generated sources through `kotlin.sourceSets` under built-in Kotlin. The repository contains no explicit source-set registrations. The root build now pins KSP `2.3.6`. Built-in Kotlin, Room schema generation, Java 25, the SDK and Gradle pins, and all CI checks are preserved. See [upstream source registration fix](https://github.com/google/ksp/pull/2725) and [KSP 2.3.6 release](https://github.com/google/ksp/releases/tag/2.3.6).
- The operator reported that workflow #3 passed backend and simulation, Android SDK setup, the APK build, JVM tests and lint. KVM was available. The emulator could not resolve `blindcurve-ci` because its `.ini` registration was missing from the lookup path. The subsequent device wait timed out with exit 124, and instrumentation did not run.
- The operator reported that run `47041400946` passed backend, simulation, SDK setup, APK compilation, JVM tests, lint, KVM and AVD registration. The emulator exited during userdata creation with 5,751.05 MB available and 12,288.00 MB required. Instrumentation did not run.
- CI now configures 2,048 MiB userdata, 2,048 MiB guest RAM and two vCPUs, validates host resources before boot and verifies guest `/data` capacity before instrumentation. It retains bounded boot checks and uploads the `android-ci-diagnostics` artifact with emulator logs, the instrumentation transcript and available test reports. Build and instrumentation stay on one runner to reuse the SDK and compiled outputs. The next action is to verify normal boot and a nonempty instrumentation result in the corrected hosted workflow. The OnePlus checklist remains reserved for hardware-specific evidence.

## Phase 4A authorization boundary

- Secure MQTT 5 over TLS is conditionally authorized once the outstanding Phase 3C software checks pass. The Phase 4A implementation and review have not started. Preserve D18 and the offline path throughout. Keep hardware and real-road acceptance separate. Phase 4B requires separate explicit approval.
- Suggested GitHub Desktop commit summary for this checkpoint: `ci(android): size emulator userdata and retain test diagnostics`.

## Remaining limitations and evidence gates

| Boundary | What remains to establish |
| --- | --- |
| Mathematical model | Acceleration limits, GNSS allowance and causal motion signs are synthetic assumptions. Unseen reversals, bias and overlapping arms can produce misses or confidently wrong tracks. The 24 m width gate can reject even a centered cold-start fix above 4.5 m reported radius. Publish the resulting misses and unknown time. |
| Simulation | A longitudinal meeting is an encounter proxy. Lane conflict, actual visibility, grade, independent stacked roads, unequipped vehicles and human reaction cannot be validated by this fixture. Missing evidence remains unknown. |
| Security and radio | The simulator exercises trust inputs and time-boundary behavior. Real credential provisioning/revocation, confidential peer channels, drift bounds, replay handling across restart, SDK disclosure and end-to-end deadlines require two-device evidence. An enrolled sender can report plausible false positions. |
| Device and driver | The prototype passed operator-reported background, locked-screen and phone audio restriction checks. Mountain NLOS contact, first authenticated observation, service survival and warning behavior across field conditions and OS suspension, actual audio latency, energy and usefulness to a driver remain unverified. A frozen OS cannot guarantee a repaint deadline. No personal telemetry collection or field trial is authorized. |
| Performance | Nominal point gates: recall ≥90%, false-positive approaches ≤5%, ≥3 s lead for ≥80% of all nominal positives, warm all-trigger p95 ≤600 ms. Count missed onsets and unknown outcomes. At every specific use, upper observation age ≤1 s. All invariant cases must pass, including zero unauthorized disclosures, stale specific cues and clearance outputs. |

The Phase 0 design ledger has no unresolved design blocker. The Phase 2D live-road acceptance blocker remains open. Safety acceptance and measured performance require independent verification on future implementation evidence.
