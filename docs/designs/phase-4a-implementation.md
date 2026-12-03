# Phase 4A implementation record

Started on 3 December 2026 from clean revision `647b442`. Phase 3C software acceptance and its 125-test baseline precede this work.

Phase 4A adds a private two-member synthetic bench scope. Spring Boot owns HTTP session enrollment and revocation. A Mosquitto plugin enforces exact sender and counterpart topics at authentication and every broker access, with connected-client eviction on lease loss. The coordinator owns the wire contract, deterministic demonstration, regression workflow and acceptance records. The network, backend and Android specialists own disjoint implementation paths. Fresh-context reviewers independently inspect the security, transport and Android boundaries after implementation.

Acceptance requires real MQTT 5 TLS verification, broker-side negative authorization and revocation tests, deterministic authenticated synthetic exchange, strict acquisition-age and replay tests, Android trip and consent lifecycle tests, and the full inherited regression suite. Physical clock calibration, verified live geometry, handset bench and real-road evidence remain separate. D18 governs downloaded geometry eligibility. Phase 4A stops before encounter prediction or oncoming vehicle advisories.

## Implementation paths

| Area | Source and test paths |
| --- | --- |
| Broker and setup | `backend/compose.yml`, `backend/docker/mqtt/`, `scripts/Initialize-MqttBench.ps1` |
| Spring issuance and revocation | `backend/src/main/java/com/blindcurve/backend/security/`, `MqttBenchLeasesTest.java`, `PostgisBackendIT.java` |
| Protocol and two-client acceptance | `simulation/mqtt_telemetry.py`, `simulation/mqtt_tests/`, `simulation/demo_mqtt.py`, `MqttBenchAcceptance.java` |
| Android | Debug Paho adapter, `MqttBenchRuntime.kt`, `MqttBenchTransport.kt`, `MqttBenchSettings.kt`, `TripTrackingService.kt`, `AccountSession.kt` and corresponding unit tests |
| Operator regression | `test-all.ps1 -Phase4A`, `scripts/test-mqtt.ps1`, [operator guide](../PHASE-4A-ACCEPTANCE.md) |

## Verification on 3 December 2026

| Check | Actual outcome |
| --- | --- |
| Maven offline unit run on Java 21 | Compiled 21 main and 7 test source files. Surefire XML confirms 11 passed, 0 failed, 0 errors, 0 skipped. |
| Python simulation | Existing runner passed all 23 cases. The known `mkl-service` warning was nonfatal. |
| Python signed protocol | 30 passed with the workstation's cryptography 46.0.3 and pytest 8.4.2. The pinned cryptography 51.0.0 and Paho 2.1.0 environment still needs the operator package install and run. |
| Standalone Kotlin/JUnit | 10 MQTT lifecycle and 11 account tests passed with real Kotlin, coroutines, JUnit and cached HTTP/JSON dependencies as applicable. The latter includes the restored-account and cancellation fixes. |
| Syntax and development trust | PowerShell parsing, Python compilation, Compose configuration and diff checks passed. Generated certificates verified for `localhost` and `127.0.0.1` and rejected a mismatched name. |

Docker Linux engine access is denied in the current execution session. The local Mosquitto image build, disposable PostGIS integration and the end-to-end exchange have no new execution evidence. The Android wrapper lock denied Gradle access before configuration. Debug APK, lint and emulator instrumentation remain open. The existing Phase 3C reports cannot establish Phase 4A acceptance. See the [review record](phase-4a-review.md).
