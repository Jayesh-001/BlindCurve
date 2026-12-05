# BlindCurve — Phadi Maps

**Map blind curves, track trips with handset GPS, and test on-device encounter warnings.**

![Android](https://img.shields.io/badge/Android-API%2026%2B-347A4D)
![Kotlin and Compose](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-6750A4)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.2-387F46)
![PostGIS](https://img.shields.io/badge/PostGIS-3.7-35658A)
![MQTT](https://img.shields.io/badge/MQTT-5%20over%20TLS-59488E)

Tight bends on mountain roads can hide approaching vehicles until late in the turn. Phadi Maps explores how independently sourced community marks, handset location and short-lived messages from participating devices could support awareness around those bends. The current prototype is for developers and stationary bench testers. It combines an Android map and trip tracker, a Spring Boot geospatial backend, and a paired MQTT experiment that computes warnings locally.

**Current status.** Ordinary trips use real handset GPS. Paired MQTT warnings and the offline signed replay use synthetic fixtures in debug builds. Live-road oncoming vehicle detection is unimplemented. A quiet bench or a missing mark provides no evidence that a road is clear.

**Try the stationary demo.** In an installed debug build, open **Settings → Run signed synthetic encounter** while idle. The replay needs Ed25519 support, location permission and device location enabled. The bundled fixture drives the visual result, with an optional cue when offline audio is available.

## Contents

[Capabilities and status](#capabilities-and-status) · [Architecture](#architecture) · [Workflows](#application-workflows) · [Local setup](#local-setup) · [Testing](#testing-and-demonstration) · [Documentation](#roadmap-and-documentation)

## Capabilities and status

| Component | Implementation status | Verification status | Remaining work |
| --- | --- | --- | --- |
| Maps, search and route preview | Home map with Google Maps, Places autocomplete and an authenticated Google Routes preview through Spring | Keyed emulator map, search and route walkthrough recorded | Current handset walkthrough |
| Blind-curve marking | Inline map preview, coordinate copy and paste, GPS capture and independent-coordinate entry. Authenticated shared marks persist as PostGIS points and refresh on Home. | Focused JVM and backend save-policy tests recorded. Latest keyboard and coordinate changes passed 38 focused JVM tests under standalone compilation. | Current Gradle APK and lint checks, plus handset keyboard, GPS save and shared-marker refresh |
| Real trip tracking | Android location foreground service with a trip notification, speed, elapsed time, estimated distance and location quality | Earlier physical GPS and trip lifecycle checks recorded. | Current UI regression on the handset |
| Accounts and LAN backend | Registration, JWT sessions, local REST and a configurable debug hotspot endpoint with HTTPS | Single-handset hotspot REST connectivity reported. | Two-handset acceptance and live broker readiness after the certificate change |
| Signed MQTT and local encounter cue | Opt-in synthetic debug pairing, temporary peer cache, Kotlin prediction, a visual advisory and optional offline audio | Automated signed broker and predictor coverage recorded. | Two-phone exchange, warning onset and current-bench handset audio |
| Live-road detection | Unimplemented | Real-road effectiveness and safety remain unverified. | Independently verified geometry and matching coverage, eligible live observations and separately approved field validation |

Sources [progress and evidence](docs/PROGRESS.md) and [operator handoff](docs/HANDOFF.md).

## Architecture

The diagram shows the stationary hotspot topology. Guest GPS tracking runs locally when Android can acquire location, even if the renderer, backend, broker and peers are unavailable.

```mermaid
flowchart TD
    subgraph Phone["Android phone A"]
        direction TB
        App["Compose UI and GPS trip service"]
        Bench["Debug signed fixture and peer admission"]
        Predict["Local Kotlin predictor"]
        Cue["Visual warning and offline audio"]
        App -->|Opt-in debug testing| Bench
        Bench --> Predict
        Predict --> Cue
    end
    GPS["Android location providers"] --> App
    Google["Google Maps and Places"] --- App
    App <-->|HTTPS and bearer session| LAN["Shared Wi-Fi or laptop hotspot"]
    Bench <-->|MQTT 5 over TLS| LAN
    Peer["Android phone B with the same debug app"] <-->|HTTPS and MQTT TLS| LAN
    LAN <-->|REST| Spring["Spring Boot with Spring Security"]
    LAN <-->|MQTT| Broker["Mosquitto with grant and topic ACLs"]
    Spring -->|JDBC| Db["PostgreSQL and PostGIS"]
    Spring -->|Server-side key| Routes["Google Routes"]
    Spring -->|Write paired grants| Grants["Local lease directory"]
    Broker -->|Read grants| Grants
```

The phone owns its location subscription, map UI, short-lived admitted peer evidence, prediction and warning output. Spring owns account authorization, route proxying, the shared marker feed and debug pairing. Mosquitto forwards authorized fixture messages. The hotspot launcher runs Spring on Windows, runs PostGIS and Mosquitto in Docker, and keeps the published database port on laptop loopback. Python supplies separate engineering scenarios, replay and parity data. The installed warning logic executes in Kotlin. See [system architecture](docs/01-SYSTEM-ARCHITECTURE.md).

## Technology stack

| Category | Technology | Purpose in the project |
| --- | --- | --- |
| Android | Kotlin, Kotlin Compose plugin 2.2.10, Jetpack Compose BOM 2025.12.00 | Native UI, foreground location lifecycle, session state and local prediction |
| Maps and location | Maps Compose 6.9.0, Places SDK 5.0.0, Play services Location 21.3.0, Google Routes API | Rendering, search, handset fixes and route preview |
| Backend and geospatial | Java 21, Spring Boot 4.1.2, Spring JDBC, PostgreSQL 17, PostGIS 3.7, Flyway | REST, account persistence, geospatial marks and schema migrations |
| Communication and security | OkHttp 5.5.1, Paho MQTT 5 client 1.2.5, Eclipse Mosquitto 2.0.23, TLS, Spring Security, Android Keystore, Ed25519 | Bounded HTTP, scoped relay, session credentials and signed observation admission |
| Build and operations | Gradle Wrapper 9.4.1, AGP 9.2.0, Maven Wrapper configured for Maven 3.10.1, Docker Compose, PowerShell, ADB, OpenSSL | Builds, local service startup, certificate provisioning and handset install |
| Verification | JUnit 4 and Jupiter, Testcontainers, Android instrumentation and lint, Python 3.13, pytest 8.4.2, GitHub Actions | Local and CI regression, simulation and protocol fixtures |

Versions come from [Android Gradle](android/app/build.gradle.kts), [project Gradle](android/build.gradle.kts), [Maven](backend/pom.xml), [Compose](backend/compose.yml) and [simulation dependencies](simulation/requirements.txt).

## Application workflows

### Mark and share a blind curve

```mermaid
flowchart TD
    Open["Signed-in user opens marking on Home"] --> Tap["Tap the map to preview"]
    Open --> Input["Capture eligible GPS or enter independent coordinates"]
    Input --> Confirm["Confirm source and sharing"]
    Confirm --> Post["Authenticated REST save"]
    Post --> Store["Validate and insert or deduplicate the PostGIS point"]
    Store --> Feed["Refresh the shared Home marker feed"]
```

The default save path accepts a precise, fresh, non-mock GPS fix or independently sourced coordinates with a source reference. Google map taps are preview-only by default. The shared feed and its bounded session-scoped cache serve map presentation and stay separate from encounter evidence. See [marking internals](docs/02-APPLICATION-INTERNALS.md#mark-and-share-a-blind-curve).

### Track an ordinary trip

```mermaid
flowchart TD
    Start["Start trip from a visible Activity"] --> Access["Check Android location access"]
    Access --> Service["Promote location foreground service"]
    Provider["Fused location or Android provider"] --> Service
    Service --> Track["Process usable fixes in trip state"]
    Track --> Display["Show speed, time, distance and GPS quality"]
    Stop["End trip in app or notification"] --> Release["Stop tracking and release location"]
```

Ordinary tracking can run for a guest with the backend and broker unavailable. The service can continue when the Activity is paused. The real location stream feeds trip state and presentation. MQTT payloads come from debug fixture data.

### Pair two debug phones and predict locally

```mermaid
sequenceDiagram
    participant A as Debug phone A
    participant S as Spring REST
    participant M as Mosquitto
    participant B as Debug phone B
    A->>S: Sign in over HTTPS and create a bench scope
    S-->>A: Return one-time pairing invitation
    B->>S: Sign in over HTTPS and join the scope
    Note over S,M: Spring writes the paired broker grant
    S-->>B: Return JOIN response with credentials
    par Phone A starts its MQTT link
        A->>S: Fetch timed grant and enrolled peer key
        S-->>A: Timed credentials response
        A->>M: Verify broker TLS and connect with scoped credentials
    and Phone B starts its MQTT link
        B->>S: Fetch timed grant and enrolled peer key
        S-->>B: Timed credentials response
        B->>M: Verify broker TLS and connect with scoped credentials
    end
    Note over A,B: Each subscribes to its assigned peer topic
    loop Ongoing eligible fixture slots
        A->>M: Publish signed fixture sample
        M-->>B: Relay authorized sample
        B->>M: Publish signed fixture sample
        M-->>A: Relay authorized sample
    end
    Note over A,B: Admit fresh signatures and derive peer movement from qualifying history
    Note over A,B: Compare with own fixture track and render or play an eligible cue
```

Broker access checks happen at connection and topic operations. Each receiver verifies the exact peer identity, signature, sequence, freshness and compatible fixture geometry. Local prediction considers both tracks and the shared station window. With sufficient eligible evidence it can raise a visual warning and play a local offline cue if audio is enabled and available. Settings also includes a separate bundled signed replay with no network exchange. See [communication details](docs/03-NETWORK-AND-COMMUNICATION.md#paired-debug-observation-exchange).

## Repository layout

- [`android/`](android/) holds the Kotlin app module, Gradle wrapper and SDK configuration.
  - [`app/src/`](android/app/src/) separates shared, debug, release, JVM test and instrumentation sources.
- [`backend/`](backend/) holds the Spring Boot module, Maven wrapper, environment template and Compose configuration.
  - [`db/migration/`](backend/src/main/resources/db/migration/) holds the Flyway schema history, including V10 community marks.
  - [`docker/`](backend/docker/) holds database bootstrap and the Mosquitto image, ACL plugin and readiness probe.
- [`simulation/`](simulation/) holds Python simulation, MQTT regressions and shared fixtures.
- [`regional_bends/`](regional_bends/) holds the separate regional geometry research tools.
- [`scripts/`](scripts/) and [`test-all.ps1`](test-all.ps1) cover startup, build, installation and testing.
- [`docs/`](docs/) holds architecture, decisions, review and acceptance evidence. [`.github/workflows/`](.github/workflows/) defines CI.

## Local setup

### Prerequisites

Use Windows PowerShell, Git, Docker Desktop with Linux containers, JDK 21 for Spring, and JDK 25 for Android build scripts. Install the Android SDK Platform 37, Build Tools 36.0.0, Platform Tools and a Google Play emulator or compatible Android API 26+ handset. Put ADB on `PATH` or invoke it from Android SDK Platform Tools. The hotspot launcher and MQTT regressions use OpenSSL. Python 3.13 is used for optional engineering and regression tools.

### Clone and configure

```powershell
git clone https://github.com/Jayesh-001/BlindCurve.git
Set-Location BlindCurve
Copy-Item .\backend\.env.example .\backend\.env
```

On a fresh clone, fill `backend/.env` using unquoted `KEY=value` lines. Use three distinct random hexadecimal database passwords and set `BC_JWT_SECRET` to at least 32 random bytes encoded as Base64. The [backend setup guide](backend/README.md#windows-powershell) includes compatible secret-generation commands. Set `BC_ROUTES_API_KEY` for route preview. For keyed Android map and destination search, set `BC_MAPS_API_KEY` and `BC_PLACES_API_KEY` in the environment or in ignored `android/secrets.properties`. Use keys appropriate to the debug package and signing certificate. A keyless build can exercise local workflows without tiles or Places. Set `ANDROID_HOME` to the SDK directory or set `sdk.dir` in `android/local.properties`. Keep the local configuration files private. See [Android configuration](android/README.md) and [route configuration](docs/PHASE-5B-ROUTING.md).

### Start the local database and backend

From the repository root in a backend terminal, replace the JDK placeholder with a local JDK 21 installation. Flyway applies the schema and grants at Spring startup in the local profile.

```powershell
docker compose --env-file backend/.env -f backend/compose.yml up -d --wait db
docker compose --env-file backend/.env -f backend/compose.yml ps db
.\backend\start-backend.ps1 -Maven -JdkPath '<JDK_21_DIRECTORY>'
```

In a second terminal, check that both responses report `UP` using the default port. The versioned endpoint checks PostGIS through Spring.

```powershell
Invoke-RestMethod http://127.0.0.1:8080/api/v1/health
Invoke-RestMethod http://127.0.0.1:8080/actuator/health
```

### Build and install the emulator APK

Boot the emulator first. From the root, set the Android JDK in this terminal and build the standard debug variant. Set the device serial from `adb devices`. ADB reverse connects the debug app's loopback address to the host backend.

```powershell
$env:JAVA_HOME = '<JDK_25_DIRECTORY>'
Push-Location android
.\gradlew.bat :app:assembleDebug
Pop-Location
adb devices
$device = '<EMULATOR_SERIAL>'
adb -s $device reverse tcp:8080 tcp:8080
adb -s $device install -r .\android\app\build\outputs\apk\debug\app-debug.apk
```

Open Phadi Maps, check backend health in Settings and confirm account registration and sign-in with disposable credentials. With the corresponding keys configured, verify map tiles, destination search and route preview.

### Run the Phase 4 hotspot bench

1. Enable Windows Mobile Hotspot and connect one or two test phones to it. Record the laptop adapter's private IPv4 address and each phone's current IPv4 address. Plug in the phone over USB for installation. On this launcher path, the backend script expects JDK 21 under `%USERPROFILE%\.jdks\temurin-21.0.13.1`. Make JDK 25 discoverable through `JAVA_HOME` for the Android build.
2. Before reusing the certificate directory, inspect the existing Compose MQTT service. If your BlindCurve broker is running, finish its workload and stop it explicitly before `Build` or `Prepare` can renew its certificates. Stop the old backend before switching to the LAN listeners. `Start` refuses to take over a running broker.
3. Detect and select the laptop address. `Build` prepares the TLS material outside the checkout and packages only the two public CAs into the LAN APK.
4. Apply the [scoped Windows Firewall rule](docs/HANDOFF.md#approve-the-firewall-rule) from elevated PowerShell. Use the actual profile and allow inbound TCP 8443 and 8883 only to the hotspot IP from the listed phones.

```powershell
docker compose --env-file backend/.env -f backend/compose.yml --profile mqtt ps mqtt
# Run this stop only for your existing, idle BlindCurve broker:
docker compose --env-file backend/.env -f backend/compose.yml --profile mqtt stop mqtt
.\scripts\phase4-lan.ps1 -Action Detect
$lan = '<LAPTOP_PRIVATE_IPV4>'
.\scripts\phase4-lan.ps1 -Action Build -LanIp $lan
```

Start from normal PowerShell. Use one or two distinct handset IPs and replace the profile with `Public` if that is the effective hotspot profile. `Start` renews or reuses the listener certificates, waits for the database and broker, then starts Spring HTTPS. Keep the terminal running.

```powershell
$lan = '<LAPTOP_PRIVATE_IPV4>'
$phones = @('<PHONE_1_IPV4>', '<PHONE_2_IPV4>')
$profile = 'Private'
.\scripts\phase4-lan.ps1 -Action Start -LanIp $lan -HandsetIp $phones -FirewallProfile $profile -FirewallApproved
```

Verify the listeners and install from another terminal. Repeat installation with the second serial for paired testing.

```powershell
$lan = '<LAPTOP_PRIVATE_IPV4>'
.\scripts\phase4-lan.ps1 -Action Check -LanIp $lan
adb devices
adb -s '<HANDSET_SERIAL>' install -r .\android\app\build\outputs\apk\debug\phadi-maps-hotspot.apk
```

`Check` verifies HTTPS health and the broker TLS connection. The broker container also checks that a valid TLS session rejects anonymous MQTT. On each phone, verify the REST and MQTT endpoints in Settings and confirm sign-in. If the laptop IP has changed under the same trust roots, update the host in Settings outside a trip. Use two Ed25519-capable Android runtimes for paired exchange and grant location access. While stationary, sign in under different accounts, start ordinary trips and opt into the bench. Use the [handset prerequisites](docs/HANDOFF.md#install-the-same-apk-on-both-phones) and [stationary checklist](docs/HANDOFF.md#stationary-connectivity-checklist) to verify pairing, fresh evidence and cleanup. Maps, Places, route preview, shared-marker refresh and marker save require validated internet on Android, even when the hotspot REST endpoint is reachable.

## REST, MQTT and security

| Method and path | Purpose | Access |
| --- | --- | --- |
| `GET /api/v1/health`, `GET /actuator/health` | Application and database health | Public |
| `POST /api/v1/auth/register`, `POST /api/v1/auth/login`, `POST /api/v1/auth/refresh`, `POST /api/v1/auth/logout` | Account and token lifecycle | Registration and login are public. Refresh and logout authenticate with a refresh token. |
| `GET /api/v1/users/me` | Current profile | Bearer JWT |
| `POST /api/v1/routes/preview` | Driving route polyline, distance and duration from Google Routes | Bearer JWT |
| `GET` and `POST /api/v1/blind-curve-marks` | Shared mark feed and confirmed save | Bearer JWT, local/test server profile with prod excluded |
| `POST /api/v1/mqtt/bench/scopes` and `POST /api/v1/mqtt/bench/scopes/{scope}/join` | Create or join the synthetic bench | Bearer JWT, configured local/test bench |
| `GET /api/v1/mqtt/bench/scopes/{scope}/credentials` | Retrieve the scoped broker grant, timing sample and enrolled peer key | Bearer JWT and scope membership |
| `DELETE /api/v1/mqtt/bench/scopes/{scope}` and `POST /api/v1/mqtt/bench/scopes/abandon` | Revoke a scope or abandon a pending invitation | Bearer JWT and the corresponding session authority |

The debug MQTT client publishes to its own `bc/v1/{scope}/{origin}` topic and subscribes to the exact counterpart topic. Messages use QoS 0, a one-second MQTT expiry property, no retain, and Clean Start with a zero Session Expiry Interval. The JSON envelope carries a Base64URL body and Ed25519 signature. The handset checks scope, origin, signature, replay sequence, capture time and expiry before admitting an observation into a bounded in-memory cache.

Spring validates short-lived JWTs against the current account and refresh family. It stores password hashes and rotates hashed refresh tokens. Android protects its refresh record with Keystore-backed storage scoped to the backend origin. HTTPS and MQTT use separate development trust roots with server identity verification. The broker enforces an expiring two-member grant and exact topic permissions. Only public CA material is packaged in the LAN APK. The firewall rule scopes access to named handset IPs. See [network and communication](docs/03-NETWORK-AND-COMMUNICATION.md).

## Testing and demonstration

From the root, use the JDK paths configured for the two builds. For Python and MQTT tests, create a local environment with both simulation requirements files and pass its interpreter. The MQTT and backend integration tests need Docker. Instrumentation needs an authorized device or running emulator.

```powershell
$jdk21 = '<JDK_21_DIRECTORY>'
$jdk25 = '<JDK_25_DIRECTORY>'
py -3.13 -m venv simulation/.venv313
$python = '.\simulation\.venv313\Scripts\python.exe'
& $python -m pip install -r simulation/requirements.txt -r simulation/requirements-mqtt.txt
$python = (Resolve-Path $python).Path

.\test-all.ps1 -ApplicationSimplification -BackendJdkPath $jdk21 -AndroidJdkPath $jdk25 -PythonPath $python -DeviceSerial '<EMULATOR_SERIAL>' -RequireDevice
```

The consolidated run installs the debug and test APKs on the selected device. For targeted runs, use one of these commands in the same shell.

```powershell
.\scripts\test-backend.ps1 -Mode Verify -JdkPath $jdk21
.\scripts\test-android.ps1 -JdkPath $jdk25
.\scripts\test-mqtt.ps1 -JdkPath $jdk21 -PythonPath $python
```

Backend tests exercise auth and admission policies, routes, mark persistence and PostGIS through Testcontainers. Android tests cover GPS state, coordinates, session and cache behavior, transports and rendering. MQTT checks include protocol regressions and an isolated broker. The consolidated entry point runs build, lint, simulation and other selected stages. See [CI configuration](.github/workflows/ci.yml) and [historical test evidence](docs/PROGRESS.md). Handset checks in the [operator handoff](docs/HANDOFF.md) are separate from automated runs.

For a repeatable demonstration, use the debug Settings replay or the [two-phone stationary checklist](docs/HANDOFF.md#stationary-connectivity-checklist). The [Python motion demo](simulation/README.md#two-vehicle-motion) generates a synthetic animation locally.

## Roadmap and documentation

- Verify the current marking and keyboard UX and confirm GPS save and shared marker refresh on a physical device.
- Complete stationary two-phone acceptance across HTTPS, MQTT enrollment, observation expiry, reconnect, cleanup and audible warning onset.
- Preserve the [D18 live advisory gate](docs/DECISIONS.md) for independently verified road matching coverage and adjacent-road regression evidence. Live inputs and field evaluation require separate authorization. See the [project roadmap](docs/ROADMAP.md).

| Guide | Coverage |
| --- | --- |
| [System Architecture](docs/01-SYSTEM-ARCHITECTURE.md) | Device and service responsibilities, active API and data boundaries, retained legacy endpoints |
| [Application Internals](docs/02-APPLICATION-INTERNALS.md) | Android variants, navigation, trip ownership, marking and synthetic warnings |
| [Network and Communication](docs/03-NETWORK-AND-COMMUNICATION.md) | Hotspot setup, TLS, scoped MQTT enrollment, signed admission and cache lifecycle |
| [Architecture Review](docs/designs/current-architecture-review.md) | Independent findings, source evidence and resolutions |
| [Progress](docs/PROGRESS.md) and [Handoff](docs/HANDOFF.md) | Verification records and operator acceptance steps |

### Invoking a specialist

The repository's [project instructions](AGENTS.md) and [specialist profiles](.codex/agents/) describe the contributor review workflow. Ask for a bounded source or test question with a named role, using `geospatial_engineer`, `network_engineer`, `simulation_engineer`, `android_engineer`, `backend_engineer` or `qa_engineer`. For example, ask the geospatial specialist to identify the fixtures that distinguish adjacent switchbacks and return findings only.
