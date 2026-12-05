# Phadi Maps network and communication

**Source snapshot.** Git `f568ee09c12b7eee4c81e5121b0aed443896ed52`, branch `master`, on 5 December 2026. The index and working tree, including untracked files, were clean before the documentation edits. This describes the launch configuration and its runtime gates. The evidence below identifies which checks were previously verified.

## Windows hotspot and endpoint configuration

The physical handset joins the Windows laptop's Mobile Hotspot. `scripts/phase4-lan.ps1` chooses an active private IPv4 adapter, preferring the Windows hotspot address `192.168.137.1`, then Wi-Fi Direct and then wireless. `-LanIp` can select the laptop's exact active adapter address. `Start` requires the operator's `-FirewallApproved` flag and one or two distinct handset addresses on that adapter's subnet. The launcher checks the existing inbound `PhadiMaps-Phase4` allow rule for the laptop address, those handset addresses, TCP ports 8443 and 8883 and the selected Public or Private profile. It requires an enabled profile whose default inbound action does not allow connections.

| Link | Endpoint and identity |
| --- | --- |
| Android to Spring Boot | `https://<laptop-private-ip>:8443/api/v1`. The LAN debug APK trusts the bundled REST CA and verifies the server IP. Account-protected requests carry a bearer JWT. |
| Android debug bench to Mosquitto | `ssl://<laptop-private-ip>:8883`, MQTT 5 over TLS. Paho trusts the separate MQTT CA and verifies server identity. Short-lived username and password grants authorize the bench. Mosquitto does not require a client certificate. |
| Spring to PostgreSQL/PostGIS | The default local JDBC URL uses `127.0.0.1` and port 5432. `BC_DB_URL` can override it. Compose publishes its database only to laptop loopback. |
| Android to Google / Spring to Google | Android connects directly to Google Maps and Places using client keys. Spring connects to Google Routes using its server-side key. These services need internet access independently of local listener reachability. |

`Build` configures the initial REST origin with `BC_BACKEND_URL`, stages the two public CA certificates with `BC_LAN_PUBLIC_ASSETS`, and builds `phadi-maps-hotspot.apk`. Gradle accepts only the two named public certificates in that extra debug asset directory. The handset's Settings exposes the LAN address only in a debug build with a valid LAN configuration. `LanEndpoints` accepts a canonical RFC 1918 IPv4 and derives both fixed TLS endpoints from it. Saving a different host while no trip owns location replaces the `BackendRuntime` and uses a separate origin-bound account vault. If the original trust roots still apply, the same APK can use the new IP after the laptop issues matching leaf certificates. A changed trust root requires an updated APK. See [LAN launcher](../scripts/phase4-lan.ps1), [endpoint parser](../android/app/src/main/java/com/blindcurve/app/remote/LanEndpoints.kt), [runtime](../android/app/src/main/java/com/blindcurve/app/remote/BackendRuntime.kt) and [variant build settings](../android/app/build.gradle.kts).

Android separately reports validated internet and backend health. Validated internet gates online Home tiles, Places, route previews and the online marker feed and save. A healthy LAN endpoint does not establish those internet-dependent paths. `BackendHttp` uses bounded, cancellable requests and disables redirects and its HTTP cache. The debug loopback REST option and loopback MQTT fixture remain available for emulator/developer verification. They are separate from the physical hotspot configuration. See [connectivity monitor](../android/app/src/main/java/com/blindcurve/app/platform/ConnectivityMonitor.kt), [HTTP adapter](../android/app/src/main/java/com/blindcurve/app/remote/BackendHttp.kt) and [the operator walkthrough](HANDOFF.md#current-boundary---phase-4-physical-handset-lan).

## TLS, Docker and PowerShell lifecycle

| Element | Executable setup |
| --- | --- |
| `Initialize-MqttBench.ps1` | Maintains independent REST and MQTT CAs in the workstation certificate directory. The default LAN location is `%LOCALAPPDATA%/BlindCurve/lan`. Renewals preserve the roots and rotate the leaves on IP change or approaching expiry. The LAN MQTT leaf includes the laptop IP and `127.0.0.1` for the broker's container-local readiness probe. Server private keys stay on the laptop or in the broker's read-only mount. |
| `phase4-lan.ps1` | `Detect` finds the IP. `Prepare` verifies TLS material. `Build` runs focused Gradle tests, assembles and lints the debug APK. `Start` validates the firewall and TLS configuration, starts PostGIS and the MQTT profile with Compose readiness checks, then runs the Spring local launcher in Maven mode. Spring uses the laptop IP and PEM HTTPS settings. On exit, the script attempts to stop the broker it started and warns if cleanup fails. It preserves the database volume. |
| `backend/start-backend.ps1` | Loads the allowed backend settings and starts Spring with the local profile and UTC. Outside the hotspot path it can run the packaged JAR or Maven. |
| `backend/compose.yml` | PostGIS has a persistent named volume. Mosquitto listens on 8883 inside its container. Compose publishes that port on the selected hotspot address in the LAN setup. Broker TLS and grants are read-only bind mounts, and Mosquitto has no writable persistence volume. |
| Listener checks | `-Action Check` verifies HTTPS health and the MQTT TLS handshake from the laptop. The container readiness check requires a verified loopback TLS handshake and MQTT 5 anonymous connection rejection with CONNACK 135. These checks establish listener readiness. Authenticated handset pairing has separate evidence. |

Sources [TLS preparation](../scripts/Initialize-MqttBench.ps1), [Spring launcher](../backend/start-backend.ps1), [Compose](../backend/compose.yml), [Mosquitto settings](../backend/docker/mqtt/mosquitto.conf) and [broker readiness](../backend/docker/mqtt/healthcheck.sh).

## Paired debug observation exchange

Each phone signs in under a different account, starts an ordinary trip and explicitly opts in while stationary. The real trip service owns the GPS stream and separately hosts the debug MQTT runtime. Creating or joining the bench loads the bundled synthetic fixture and generates an ephemeral Ed25519 key. REST enrollment assigns a two-member scope, one peer per member and a one-time invitation. Both phones fetch scoped credentials, the enrolled counterpart's identity and key, and a timing sample for translating evidence deadlines. The hotspot uses the `local` profile. `MqttBenchLeases` accepts `local` or `test` with a configured lease directory and excludes `prod`. Spring checks the active account/session family and atomically writes the broker grant. Authority and grant expiry bound broker use to at most 120 seconds. See [bench UI](../android/app/src/main/java/com/blindcurve/app/ui/MqttBenchSettings.kt), [bench runtime](../android/app/src/main/java/com/blindcurve/app/remote/MqttBenchRuntime.kt), [enrollment](../backend/src/main/java/com/blindcurve/backend/security/MqttBenchEnrollment.java) and [lease issuer](../backend/src/main/java/com/blindcurve/backend/security/MqttBenchLeases.java).

```mermaid
sequenceDiagram
    participant A as Debug phone A
    participant S as Spring Boot
    participant L as Lease directory
    participant M as Mosquitto
    participant B as Debug phone B
    A->>S: Create scope over HTTPS with bearer and public key
    S-->>A: One-time invitation
    Note over A,B: Operator enters the invitation on phone B
    B->>S: Join with invitation and public key
    S->>L: Write paired grant
    S-->>B: Join response includes credentials
    par Phone A connects
        A->>S: Fetch timed scoped credentials
        S-->>A: Grant, peer identity and timing
        A->>M: TLS and MQTT CONNECT
        M->>L: Check grant and identity
        M-->>A: CONNACK
        A->>M: Subscribe to peer topic
        M->>L: Check topic ACL
        M-->>A: SUBACK
    and Phone B connects
        B->>S: Fetch timed scoped credentials
        S-->>B: Grant, peer identity and timing
        B->>M: TLS and MQTT CONNECT
        M->>L: Check grant and identity
        M-->>B: CONNACK
        B->>M: Subscribe to peer topic
        M->>L: Check topic ACL
        M-->>B: SUBACK
    end
    loop Fixture sample slots while both are eligible
        A->>M: Publish signed synthetic sample
        M-->>B: Forward authorized sample
        B->>B: Admit sample and accumulate peer evidence
        B->>M: Publish signed synthetic sample
        M-->>A: Forward authorized sample
        A->>A: Admit sample and accumulate peer evidence
    end
    Note over A,B: Each phone predicts when its own track and peer movement history qualify
```

The Mosquitto plugin checks the grant, exact client identity and allowed publish and subscribe topics. It rechecks connected grants and removes expired or revoked clients. The Spring issuer runs a periodic expiry and cleanup task when the lease directory is enabled. Each client publishes on its own `bc/v1/{scope}/{origin}` and subscribes only to its assigned counterpart. The client uses clean start, zero session expiry and QoS 0 with a one-second MQTT message-expiry property and no retained publishes. Its inbound queue is bounded. A broker connection indicates transport authorization. An admitted observation requires separate application-level verification. See [broker plugin](../backend/docker/mqtt/bench-auth.c), [lease issuer](../backend/src/main/java/com/blindcurve/backend/security/MqttBenchLeases.java) and [Paho adapter](../android/app/src/debug/java/com/blindcurve/app/remote/MqttBenchPlatform.kt).

## Evidence admission, cache and warning state

1. `SyntheticMqttFixture` forms a signed version-1 observation from bundled road-relative fixture motion. The envelope carries the body and Ed25519 signature. Scope, origin, sequence, capture and expiry, fixture mapping and geometry, and station and direction evidence travel with the body. Fixture selection supplies the synthetic input. Signature verification establishes enrolled-key provenance. Real trip GPS and motion stay on the local trip path.
2. On the receiver, `SignedBenchPeer` checks the exact topic, enrolled scope and counterpart, signature, mapping and geometry, numeric bounds, timestamp and replay sequence. Enrollment samples server time in a round trip of at most 100 ms to bound the handset's monotonic mapping. Signed admission allows at most a 200 ms mapping interval and a one-second upper age. The replay watermark survives reconnect within the same enrollment.
3. `MqttEncounterBench` reads the latest eligible peer sample from a bounded in-memory cache. A peer movement track also needs two qualifying captures 800–2,000 ms apart, and prediction needs the local synthetic track. The Kotlin predictor tests same-road opposing movement and common-time overlap within the fixture's restricted station window using uncertainty bounds and a six-second horizon. The paired bench supplies moving tracks or missing evidence, yielding oncoming, unknown or no witness. `STOPPED` is available to the general predictor for explicit stopped-track input. Only an eligible oncoming result raises the bench warning. Ordinary traffic stays unknown.
4. On a temporary interruption, already eligible evidence may remain usable up to its original bounds. Its held snapshot stays separate from movement history on the new link. `MqttBenchTransport` uses a bounded reconnect budget within the lease. The broker checks revocation in its ACL and sweep paths. The handset clears warning eligibility on recognized authorization rejection, lease expiry, retry exhaustion, withdrawal of consent, account/session change or trip end. A generic interruption uses the original evidence cutoff while reconnecting. Cleanup attempts REST revoke or abandon, with grant expiry bounding residual broker authorization. The peer cache stays in process memory.
5. Home fences the bench view by trip and account lease and displays a synthetic warning above the trip controls. The offline audio controller can play one eligible onset per enrollment if enabled and device playback is available. The independent local signed replay in Settings uses bundled data and the same Kotlin encounter domain without network exchange. Python tools generate or verify engineering evidence and fixture parity outside the app runtime.

Sources [fixture and cache](../android/app/src/main/java/com/blindcurve/app/remote/SyntheticMqttFixture.kt), [admission](../android/app/src/main/java/com/blindcurve/app/domain/encounter/SignedBenchPeer.kt), [cache lifecycle](../android/app/src/main/java/com/blindcurve/app/remote/MqttEncounterBench.kt), [transport recovery](../android/app/src/main/java/com/blindcurve/app/remote/MqttBenchTransport.kt) and [predictor](../android/app/src/main/java/com/blindcurve/app/domain/encounter/EncounterPrediction.kt).

## Verification evidence

The latest readiness-probe change was verified by a disposable certificate SAN regression, including stable CAs and MQTT-only reissuance. Live Docker readiness was blocked in that runner. The operator reported one physical handset reached the hotspot backend and previously confirmed the signed broker regression. Current two-phone exchange, on-device warning and audible onset remain unverified. See [current decisions](DECISIONS.md#application-simplification-decision), [progress evidence](PROGRESS.md#phase-4---mqtt-readiness-certificate-identity) and [hotspot handoff](HANDOFF.md#current-boundary---phase-4-physical-handset-lan).

## Component status appendix

| Status | Component |
| --- | --- |
| ACTIVE | Windows hotspot launcher, configurable debug LAN HTTPS endpoint, local Spring REST and database plumbing, separate TLS trust roots, and the Docker and PowerShell operator tooling. |
| EXPERIMENTAL | MQTT TLS listener and grants, debug Paho transport, signed synthetic exchange and the volatile cache. The separate loopback emulator bench remains a test option. |
| LEGACY | Earlier fixed Wi-Fi addresses and per-address APK setup were superseded by D47. D19's loopback-only scope describes the original broker milestone. Prior hazard-sync requests have no Android runtime scheduler, even where their server endpoints still register. |
| DEFERRED | Experimental direct P2P transport and admission of verified real-road inputs under D18. |
| PLANNED | Eligible live observation exchange for real-road encounter detection and later controlled validation. |
| UNVERIFIED | Two-phone hotspot acceptance, the live readiness rerun after the SAN change in the recorded runner, and current-bench handset cue onset. |

Continue with [System architecture](01-SYSTEM-ARCHITECTURE.md) or [Application internals](02-APPLICATION-INTERNALS.md).
