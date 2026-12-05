# Phadi Maps operator handoff

For the architecture at `f568ee0`, see [system architecture](01-SYSTEM-ARCHITECTURE.md), [application internals](02-APPLICATION-INTERNALS.md) and [network and communication](03-NETWORK-AND-COMMUNICATION.md). These guides identify current executable paths and the boundaries of retained historical features. Continue with the handset and hotspot checks below for runtime acceptance.

## Verify Home map marking on the OnePlus

In normal Windows PowerShell, rebuild the hotspot APK using the same certificate directory as the installed build. Pass the same custom directory if one was used previously.

```powershell
Set-Location D:\BlindCurve
.\scripts\phase4-lan.ps1 -Action Build -LanIp 192.168.137.1
adb devices
adb -s YOUR_PHONE_SERIAL install -r .\android\app\build\outputs\apk\debug\phadi-maps-hotspot.apk
```

While parked, sign in and pan and zoom Home before opening **Mark blind curve**. Check that the map keeps its viewport and the panel does not capture gestures on the map. Tap several points to move the pin. Copy a map-derived point. Verify the paste contains only the numerical pair, then paste it in a fresh marking session to verify that the existing source-reference and confirmation flow applies. Paste a valid independent pair, then try an invalid pair. Confirm that only the valid pair moves the pin. Use GPS and confirm a shared save, then check Home refresh and try Cancel in a separate marking session. Repeat browsing with location permission denied, and return after granting location to check that a late fix does not jump the browsed viewport. Check stopping location display, explicit follow, and panning out of follow. Record OnePlus responsiveness and any hitching during gestures.


### Keyboard acceptance on handset

Open the keyboard in marking, destination search, sign-in, registration and Connectivity settings. Check that each focused field stays visible, scroll to the bottom action with the keyboard open and dismiss the keyboard. Repeat in landscape or with a small display size and large font. On Home, check that the first press of Back closes the keyboard and preserves both the pin and camera. Paste comma-separated and whitespace-separated pairs, and check that a plain pasted pair in a fresh draft uses the existing source-reference and confirmation flow.

## Phase 6A emulator verification

Boot the Google Play emulator. From normal Windows PowerShell in D:\BlindCurve, with the existing debug Maps and Places configuration and no Phase 4 LAN build overrides in the shell, run:

```powershell
.\scripts\test-phase6a-ui.ps1 -DeviceSerial emulator-5554
```

This runs the focused JVM tests, builds and lints the debug APK, and installs `android/app/build/outputs/apk/debug/app-debug.apk` on the selected emulator after all checks pass. Omit the device argument to run the software checks only. For account, routes and curve saves, start the existing local backend as described in [Fresh installation and local backend](#fresh-installation-and-local-backend) and set up ADB reverse for TCP 8080. Use the previously documented two-emulator bench when a second emulator is available.

1. Verify Phadi Maps branding, the map-first layout, the Search, Account and Settings entry points, Google attribution, recenter and follow. Repeat in dark and light themes, on a compact screen and with large text.
2. Sign in, enable location while stationary, choose a destination, and calculate a route. Check the polyline, distance, ETA, available alternatives and clear action. Scroll the controls panel and verify the map remains interactive. Open cached markers offline in a fresh session, restore connectivity and confirm that online map access still requires confirmation.
3. Start and end a trip while stationary. Check current speed or its unavailable state, elapsed time, distance and foreground notification. Background and resume the app and verify trip continuity and the map camera. Check permission and notification denial.
4. On a paired synthetic bench, check connected, reconnecting and disconnected states, fresh peer count and traffic unknown. With the panel scrolled on a compact display, check that an eligible experimental warning remains visible above the panel and clears on expiry, disconnecting the bench, ending the trip or switching accounts.
5. In Mark blind curve, tap the map and edit the visible fields. Confirm map-derived points stay preview-only. Use device GPS or explicitly sourced independent coordinates and confirm the existing share and save flow. Check the Home marker refresh and offline cache.

The operator confirmed the Phase 4 LAN certificate and APK build/lint work. Both handset installations, stationary LAN verification and Phase 5 end-to-end acceptance remain pending. The emulator check is scoped to Phase 6A.

## Current boundary - Phase 4 physical handset LAN

The launcher detected the active laptop hotspot as `192.168.137.1`. Connect each authorized handset to the same trusted hotspot and note the IPv4 address shown in its Wi-Fi details. Maps, Places and Routes still need Internet access.

### Build and install once

From normal Windows PowerShell in the repository root, with Mobile hotspot enabled:

```powershell
Set-Location D:\BlindCurve
.\scripts\phase4-lan.ps1 -Action Detect
.\scripts\phase4-lan.ps1 -Action Build
```

Build prepares the two CAs, runs the endpoint tests, packages and lints the APK. The output is `android/app/build/outputs/apk/debug/phadi-maps-hotspot.apk`. Keep the printed SHA-256 for transfers. Use the configured Android SDK, JDK 25 and existing keyed debug Maps and Places configuration. Preserve `android/secrets.properties` and `backend/.env`.

The APK embeds the two public CA certificates. Keep the matching private material in the ACL-protected `%LOCALAPPDATA%\BlindCurve\lan` directory. Back it up securely if this APK must continue working after Windows or storage is replaced. Existing Phase 4 APKs need this one replacement. An expired, lost or replaced CA requires a new APK. A server certificate renewal or IPv4 change under the same CAs uses the installed APK.

### Approve the firewall rule

In elevated PowerShell, choose the actual firewall profile for the hotspot adapter. The script defaults to Private. Use Public only if it is the active profile for the trusted hotspot. If Windows lists no named profile for the virtual adapter, confirm the effective profile in Windows Firewall before choosing. Check for broader inbound rules on the same ports. Replace the example phone IPs with the current values. A one-phone check uses an array with one address.

```powershell
Set-Location D:\BlindCurve
$lan = .\scripts\phase4-lan.ps1 -Action Detect
$phones = @('192.168.137.20', '192.168.137.21')
$profile = 'Private'
Get-NetConnectionProfile
$rule = @{
    Name = 'PhadiMaps-Phase4'; Direction = 'Inbound'; Action = 'Allow'
    Profile = $profile; Protocol = 'TCP'; LocalPort = @(8443,8883)
    LocalAddress = $lan; RemoteAddress = $phones; Enabled = 'True'
}
if (Get-NetFirewallRule -Name $rule.Name -ErrorAction SilentlyContinue) {
    Set-NetFirewallRule @rule
} else {
    New-NetFirewallRule @rule -DisplayName 'Phadi Maps handset TLS'
}
```

The launcher reads and validates the active rule against the exact listed phones, the hotspot address and the two TCP ports. It does not edit the firewall or Windows network settings.

### Start and verify

Start Docker Desktop. Stop the previous Phadi Maps backend terminal. If the old broker is already running, explicitly stop it before switching configuration:

```powershell
docker compose --env-file backend/.env -f backend/compose.yml --profile mqtt stop mqtt
```

From normal PowerShell, repeat the same actual handset IPs and profile. Keep the startup terminal open.

```powershell
Set-Location D:\BlindCurve
$phones = @('192.168.137.20', '192.168.137.21')
$profile = 'Private'
.\scripts\phase4-lan.ps1 -Action Start -HandsetIp $phones -FirewallProfile $profile -FirewallApproved
```

`Start` detects the laptop address and renews any expired, expiring or mismatched server certificate under its existing CA. It starts PostGIS, authenticated Mosquitto and HTTPS Spring Boot. Run the connection check in a second PowerShell terminal:

```powershell
Set-Location D:\BlindCurve
.\scripts\phase4-lan.ps1 -Action Check
```

Expect HTTPS health status `UP` and a verified MQTT TLS connection. Pairing on the handsets verifies broker authentication. PostGIS remains on `127.0.0.1:5432`. If detection is ambiguous, pass the same `-LanIp` override to all commands and use that IP in the firewall rule. If startup is interrupted, explicitly stop its MQTT container with the earlier stop command.

### Recover after switching from Wi-Fi to the hotspot

If the old server certificates name 192.168.1.5, use normal Windows PowerShell as the certificate directory owner. Turn on Mobile Hotspot, start Docker Desktop and stop any previous Phadi Maps processes. Use the same certificate directory used to build the installed APK. The default is %LOCALAPPDATA%\BlindCurve\lan. If the APK was built with a custom -Directory, pass that same directory to Prepare, Start and Check.

```powershell
Set-Location D:\BlindCurve
.\scripts\phase4-lan.ps1 -Action Prepare -LanIp 192.168.137.1
.\scripts\phase4-lan.ps1 -Action Start -LanIp 192.168.137.1 -HandsetIp 192.168.137.33 -FirewallProfile Public -FirewallApproved
```

In a second terminal, run:

```powershell
Set-Location D:\BlindCurve
.\scripts\phase4-lan.ps1 -Action Check -LanIp 192.168.137.1
```

Run the following from the repository root before Prepare if an unhealthy broker container is still running:

```powershell
docker compose --env-file backend/.env -f backend/compose.yml --profile mqtt stop mqtt
```

Prepare renews the mismatched leaves under their original CAs. The MQTT leaf covers the hotspot address and 127.0.0.1, the address used inside the container. Start rebuilds the broker image to include the updated probe. The probe expects TLS validation followed by anonymous MQTT CONNACK 135 and emits a short diagnostic on failure. Keep the installed APK and the approved rule. Only rule changes require elevation. If the directory protection check fails, verify the directory is owned by the Windows account that built the APK.

### Install the same APK on both phones

The app supports Android 8.0/API 26 or later. The exercise also needs current Google Play Services, an Ed25519-capable Android runtime, precise location enabled for the trip and notification permission where requested. Settings reports the backend connection and synthetic MQTT status. Use the APK signed for package `com.blindcurve.app`. Maps and Places Android key restrictions must allow this package and the signing certificate SHA-1 printed by `apksigner verify --print-certs <apk>`. Keep the Routes server key in backend configuration. An offline English TTS voice and allowed media playback are needed to verify sound.

1. On each handset, open **Settings > About phone** and tap **Build number** seven times. It may be under **Version** on OnePlus. Open **Developer options**, enable **USB debugging**, then accept the laptop's authorization prompt while unlocked. The [Android device setup guide](https://developer.android.com/studio/run/device) covers Windows USB drivers.
2. Connect the phones over USB, run `adb devices`, then substitute the actual device serials below. ADB installs the APK. The app communicates over Wi-Fi once launched.

```powershell
$apk = '.\android\app\build\outputs\apk\debug\phadi-maps-hotspot.apk'
adb devices
adb -s PHONE_1_SERIAL install -r $apk
adb -s PHONE_2_SERIAL install -r $apk
```

For manual transfer, copy the same APK to each phone, verify the file hash where possible and open it in Files. If Android prompts for installation permission, enable it for Files for this installation and turn it off afterward. An existing APK signed with a different key requires a deliberate replacement decision. An uninstall would remove that app's local data.

### Stationary connectivity checklist

- In **Settings > Connectivity**, set **Laptop hotspot IPv4** to the detected address and select **Apply laptop address** if it changed. Confirm backend available on both phones. Sign in as two different accounts. Calculate routes and verify shared blind-curve marks.
- Start an ordinary foreground trip on each phone. In **Settings > Vehicle communication diagnostics**, create the synthetic bench with one account and join using its one-time code on the other. Check both show Connected and a fresh peer, then observe a synthetic encounter result on both. Verify local GPS, markers and route behavior remain available.
- While stationary, briefly disconnect one phone from Wi-Fi. Reconnect within the bench lease or start a fresh bench. Check that expired observations and warnings clear and that fresh signed observations restore eligibility. End the trip, withdraw consent or sign out and confirm the cue clears. Record audible onset separately on each phone when offline voice playback is available.

If the hotspot or handset IP changes, stop the previous stack, update the approved firewall rule and rerun Start and Check. If the laptop address changed, update Settings on both handsets. Account storage is origin-bound, so sign in at the new address. If both phones fail to connect, check for Wi-Fi client isolation, VPN routing or an inactive firewall profile. On a TLS failure check the address, handset date and whether the APK trusts the same two CAs used by the stack. If REST works and MQTT fails, check TCP 8883, the broker container, lease directory, code expiry and distinct signed-in accounts.

Phase 5 requires successful Phase 4 connectivity on both phones with the same signed LAN APK. Carry forward authenticated route and mark checks, bidirectional signed observations, local synthetic encounter behavior and audio evidence. Live-road acceptance remains separate.

## Phase 3 checkpoint - Local encounter integration

The operator confirmed the Phase 2 signed synthetic broker test. Physical two-device acceptance remains open. Phase 3 desktop verification uses the existing broker and Python fixtures plus focused Kotlin integration and parity tests:

```powershell
.\scripts\test-phase3-encounter.ps1
```

Use the [existing broker and backend startup](#start-the-isolated-bench-and-build-the-apk) and [debug APK installation](#start-the-isolated-bench-and-build-the-apk) below. Build a fresh APK from the current workspace and retain the trusted debug public CA.

1. On two stationary emulators, sign in with distinct accounts and create and join the same synthetic bench during foreground trips. Check both devices show **Potential oncoming vehicle (experimental bench)** during an eligible fixture window. Each device computes the result locally. Traffic remains unknown outside the bench result.
2. Interrupt the broker connection briefly. Check any previously eligible observation expires within its original one-second bound. The visual result and any queued or playing cue must clear. Reconnect and wait for fresh signed samples.
3. Enable advisory audio and verify a maximum of one playback onset per bench enrollment when offline speech is available. End the trip, withdraw consent or switch accounts and check immediate loss of warning eligibility. Check ordinary GPS and map interaction continue in the normal trip lifecycle.
4. Recheck Maps, Places, Routes and signed-in blind-curve marking and shared overlays on a fresh debug build. The backend retains the existing schema.

Phase 4 still owns physical installation and Wi-Fi activation. Use the [LAN handoff](#current-boundary---phase-4-physical-handset-lan) for the laptop address, TLS trust, firewall scope and APK installation. Repeat the two-device workflow on a private Wi-Fi network with two stationary handsets. Live telemetry and D18 road validation remain separate.

Suggested GitHub Desktop commit summary: `Feed signed MQTT bench observations into local encounter prediction`.

## Phase 2 checkpoint - MQTT vehicle communication

Phase 2 adds opt-in debug exchange during an ordinary foreground trip. Use two distinct development accounts. Neither handset needs to move to test the exchange. The UI reports broker connection and admitted synthetic peers separately from live traffic.

### Consolidated verification

From normal Windows PowerShell in the repository:

```powershell
.\scripts\test-phase2-mqtt.ps1
```

This runs the focused Android tests, APK build and lint, plus the existing MQTT protocol and disposable Mosquitto integration. The desktop broker test checks authorization with its existing clients. Android-to-Android acceptance requires the walkthrough below.

### Start the isolated bench and build the APK

In normal Windows PowerShell, initialize trust once in a dedicated directory outside Git. Reuse an existing valid setup or choose a new empty directory if the certificates expired.

```powershell
$env:BC_MQTT_BENCH_DIR = Join-Path $env:LOCALAPPDATA 'BlindCurve/mqtt-bench'
.\scripts\Initialize-MqttBench.ps1 -Directory $env:BC_MQTT_BENCH_DIR
$env:BC_MQTT_LEASE_DIR = Join-Path $env:BC_MQTT_BENCH_DIR 'leases'
docker compose --env-file backend/.env -f backend/compose.yml --profile mqtt up -d --build db mqtt
Copy-Item (Join-Path $env:BC_MQTT_BENCH_DIR 'tls/ca.crt') android/app/src/debug/assets/mqtt-bench-ca.pem
```

Start the updated backend in the same environment with `.\backend\start-backend.ps1 -Maven`. Keep the backend and broker on loopback for the emulator bench. Keep broker PUBLISH and SUBSCRIBE grants scoped to the current credentials. Redistribute only the public CA certificate with the debug APK. Android generates a private signing key per enrollment and keeps it in memory. Each device obtains its own broker credentials through its authenticated backend session. Share the one-time invitation only with the intended second device.

With two Android emulators running, build the debug APK with the existing restricted Maps and Places configuration. In repository-root PowerShell:

```powershell
$env:BC_BACKEND_URL = 'http://127.0.0.1:8080'
. .\scripts\test-tools.ps1
Invoke-TestGradle -Jdk (Resolve-TestJdk -Major 25) -Sdk (Resolve-TestAndroidSdk) -GradleTasks @(':app:assembleDebug')
foreach ($serial in @('emulator-5554', 'emulator-5556')) {
    adb -s $serial reverse tcp:8080 tcp:8080
    adb -s $serial reverse tcp:8883 tcp:8883
    adb -s $serial install -r -t .\android\app\build\outputs\apk\debug\app-debug.apk
}
```

Use the serials reported by `adb devices`. Leave the optional ignored `android/app/src/debug/assets/mqtt-bench-endpoint.txt` absent for default broker loopback on port 8883.

### Stationary acceptance

1. Sign in as different users, start each foreground trip, then use Settings to create a synthetic bench on one emulator and join with the displayed code on the other. Check Connecting and Connected on both Home and Settings. Both should observe one fresh peer while fixture packets arrive. Live traffic continues to show unknown.
2. Interrupt transport access and check peer count falls to zero. Restore access within the lease and check bounded reconnect and fresh peer admission. Check GPS tracking and map interaction throughout.
3. Withdraw consent or end either trip. Check both peer counts clear after broker disconnect or packet expiry. Repeat with sign-out and a different account. Obtain a new pairing code for a new lease. Check route rendering and shared blind-curve markers after returning to Home.

### Phase 4 LAN preparation

Reserve the laptop Wi-Fi address and verify peer-to-laptop reachability on the selected private Wi-Fi. Supply the Android debug build with the HTTPS backend URL via `BC_BACKEND_URL`. Use a TLS reverse proxy to the loopback Spring service or a TLS-enabled Spring endpoint bound specifically to the Wi-Fi interface. The certificate must match the hostname or IP and chain to trust configured on the devices. Android debug cleartext remains limited to loopback.

Provision Mosquitto for a Wi-Fi-only host binding and place `ssl://<matching-hostname-or-ip>:8883` in the ignored debug endpoint asset. Issue a broker server certificate with that DNS or IP SAN and copy its public CA to the debug asset. The default initialization script issues a loopback certificate. Keep private CA and server keys on the laptop. Windows Firewall should permit only the HTTPS and MQTT TLS ports from the two handset addresses on the Private profile. PostgreSQL stays bound to loopback. Build the configured APK again for both phones and install it over authorized USB ADB during Phase 4. The LAN setup replaces the emulator reverse tunnels at that milestone.

### Prior predictor handoff

Use admitted synthetic station intervals from `SyntheticPeerObservation` and its cache through an explicitly scoped consumer. Keep approved geometry and source provenance separate from community pins. Preserve one-second upper age, replay watermark across reconnect, one active Android trip owner and D18. Existing Kotlin and Python predictors remain available. The current Phase 3 adapter applies these gates only to the synthetic bench. Live telemetry and alerts require separate calibration and safety evidence.

Suggested GitHub Desktop commit summary: `Add authenticated synthetic MQTT exchange to Android trips`.

## Current boundary — Application simplification

Phase 1 passed the seven-stage operator regression before the UI corrections. The operator subsequently reported a successful rebuild and install of the text and coordinate fixes. The operator passed compilation, unit tests and packaging for the saved-curve overlay. The marker resource lookup was corrected after lint flagged it. Lint and the focused emulator retest remain open. The [progress record](PROGRESS.md) contains current evidence. The [revised roadmap](ROADMAP.md) governs delivery and Phase 2 requires separate authorization.

### Final UI retest

From normal Windows PowerShell in `D:\BlindCurve`, with the emulator running, execute:

```powershell
.\scripts\rebuild-phase1-ui.ps1 -DeviceSerial emulator-5554
```

The command runs the focused coordinate, cache and map-state JVM tests, builds and lints the debug APK and installs it in place on the selected emulator. Use the existing local backend for the save check.

1. On Home, open the location confirmation and check that **I'm safely stationary** displays correctly.
2. In **Mark blind curve**, tap two points and confirm both fields follow the pin. Edit either field and check that the pin follows the valid pair. Google-map values and their edits remain preview-only.
3. Select **Enter independent coordinates** to start from an empty pair and test saving with a source reference. Then select **Use current GPS location** and verify both fields populate and the GPS source is shown. If precise permission is new, grant it and tap the button again. Check that saving still requires confirmation and that changing the GPS point requires an independent source reference.

4. Return Home after a successful save. Check that the new warning triangle and its subtle circle appear. Tap the triangle to inspect the coordinates and unverified status. Calculate a route and start a stationary trip. Check the route, follow and recenter controls alongside the markers. The nearby count refers to loaded marks within about 1 km of the current fix.
5. Disconnect after loading the feed. Verify the cached markers and details remain available in the offline map without basemap tiles. Sign out and check that the cached layer disappears.
5. After opening the online map in a signed-in session, disconnect and reopen Home. Check that the saved markers and their details remain available on the offline map without basemap tiles. Sign out and verify that the layer disappears. Reconnect and confirm a second signed-in account can fetch the same shared marks.

### Consolidated verification

From normal Windows PowerShell in `D:\BlindCurve`, with Docker Desktop running and the Google Play emulator booted:

```powershell
.\test-all.ps1 -ApplicationSimplification -DeviceSerial emulator-5554 -RequireDevice
```

This runs backend unit and disposable PostGIS tests, Android build, JVM tests, lint and instrumentation, Python encounter/simulation tests and the signed MQTT protocol and broker checks. The transcript is written to `test-logs/`. The application-simplification run excludes the deferred regional suite and synthetic benchmarks.

### Fresh installation and local backend

Use the newly built keyed debug APK produced at `android/app/build/outputs/apk/debug/app-debug.apk`. The consolidated command installs the app and test APK on the selected emulator. To reinstall the app APK manually or on an already authorized USB device, substitute its ADB serial for `emulator-5554`. The debug app defaults to `http://127.0.0.1:8080`. Retain the existing restricted Maps, Places and server Routes configuration.

```powershell
adb -s emulator-5554 install -r -t .\android\app\build\outputs\apk\debug\app-debug.apk
adb -s emulator-5554 reverse tcp:8080 tcp:8080
```

Stop the old local Spring process before launching the fresh package to pick up Flyway V10 and the marks endpoint. With the existing ignored backend `.env` and the repository as the working directory, start PostGIS with `docker compose -f .\backend\compose.yml --env-file .\backend\.env up -d db`, then start the new backend with `.\backend\start-backend.ps1`. Keep the university demo flag disabled for this walkthrough. Preserve the existing volume and use the normal local profile.

### Stationary acceptance checklist

1. Open Home, Search, Account and Settings. Check a guest plus signed-in accounts with ordinary and privileged roles. Confirm Account shows the same controls for each role. Check registration, sign-in, details and sign-out.
2. Open Google Maps and verify tiles, attribution, current location and follow/recenter. Search Places, select a destination and calculate an authenticated route. Check distance, ETA and polyline. Pan and return from Search and Account to check the camera.
3. Start and end a trip while stationary. Confirm the route stays visible, the notification ends, Settings reads the trip fix, and returning from Settings does not create a second GPS owner. Background and resume the app, then check permission changes. Check communication unavailable and traffic unknown.
4. Open Mark blind curve from signed-in Home. Move a temporary map pin and verify both fields follow it. Confirm that preview-only coordinates cannot save. Enter an eligible independent coordinate and source reference, confirm, return Home and repeat under another account. Check only one marker appears and its label is informational. From a GPS-centered Home camera, change location permission with the marking screen open and check that reopening the map starts from the reset viewport.
5. Check that general reporting, report history, admin controls and study overlays are absent. After an in-place upgrade, confirm no old report upload, hazard polling or broker activity. In a debug build, run the existing signed synthetic demonstration while stationary and verify the audio toggle, then return to Home with traffic unknown.

### Phase 2 implementation handoff

| Area | Reuse and remaining integration |
| --- | --- |
| Android transport | Reuse the debug Paho MQTT 5 adapter in `MqttBenchPlatform.kt`, `BenchLink`, `MqttBenchTransport` lease/retry supervision and consent/account fencing in `MqttBenchRuntime`. The current endpoint is loopback, the adapter discards received payloads and the interface has no publish or receive surface. Define an explicit scoped link for signed synthetic exchange and a foreground-trip lifecycle before connecting either device. |
| Broker | Reuse `backend/docker/mqtt` and the Compose bench profile. Mosquitto already supports server TLS, exact topic ACLs, expiry and QoS 0 without retention or persistence. For a later LAN bench, supply an explicitly approved network binding, trusted CA, matching certificate SAN and firewall scope for both phones. |
| Enrollment | Reuse the authenticated scopes, join and credentials endpoints in `MqttBenchController`, with enrollment/revocation handled by `MqttBenchEnrollment` and `MqttBenchLeases`. Existing Android enrollment is receive-only with at most 120 seconds of lease lifetime. Add per-phone scoped publishing identity, safe signing-key generation and storage, session revocation and explicit disclosure consent. |
| Signed data | Reuse `SignedBenchPeer`, the existing signed fixtures and Python cross-checks. Connect synthetic receive callbacks to existing signature, exact scope, counterpart, freshness, clock and replay admission before exposing any observation. Keep link status separate from admitted peer evidence. |
| Two-phone gap | No LAN endpoint or trusted LAN certificate is provisioned, no bidirectional phone publication is wired and no real handset timing calibration has been verified. Use synthetic telemetry for the integration bench. Phase 3 owns peer caching and predictor wiring. Phase 4 owns physical installation and Wi-Fi activation. D18 and live-road validation remain separate gates. |

GitHub Desktop commit summary: `Simplify Phadi Maps navigation and add manual blind-curve marking`.

## Historical handoff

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

- Phase 4A was implemented from `647b442`. Use the [implementation record](designs/phase-4a-implementation.md), [telemetry contract](PHASE-4A-PROTOCOL.md) and [three focused reviews](designs/phase-4a-review.md) for current design and limitations. Phase 3C's 125 passing tests remain the accepted starting baseline.
- The 15:23 IST targeted regression passed all 18 PostGIS/REST cases and the signed broker bench. The 15:09 IST run established the remaining software gates. Use the two transcripts and the corresponding Failsafe, Surefire and Gradle reports for the 175-case combined result.
- The broker requires private TLS and exact scoped credentials. An abrupt issuer stop or a lease write failure leaves the prior grant bounded by its original lifetime, at most 120 seconds. A removal failure returns pending revocation while the HTTP session is already revoked. Live devices need separate clock, geometry, energy, lifecycle and handset radio evidence. Android's debug connection never shares actual GPS and leaves peer evidence unknown.
- Preserve D18, [deferred API and handset checks](PHASE-3C-ACCEPTANCE.md), and separately authorized safety validation.
- Suggested GitHub Desktop commit summary is `feat: add Phase 4A synthetic MQTT TLS bench`.

## Phase 4B implementation handoff

The Python and Kotlin predictors share 23 scenario cases. The Python adapter and Android debug replay use the same Python-signed [wire fixture](../simulation/scenarios/signed-encounter/phase4b-wire.txt) and [Phase 4A contract](PHASE-4A-PROTOCOL.md). Kotlin checks Ed25519, exact counterpart topic and scope, geometry, message bounds, strictly increasing capture and sequence, trusted clock uncertainty and the one-second upper acquisition age. The live transport does not supply encounter observations.

Debug Settings starts a short synthetic mode in the existing foreground service. It holds the trip reservation, subscribes to no GPS provider and opens no broker connection. Its signed fixture provides peer evidence, and a separate synthetic own track enters the predictor. The experimental TTS clip uses the existing offline voice, mute, DND and audio-focus policy. Evidence is rechecked immediately before the native playback request. Progress is observed separately and expiry or cancellation releases the player. Actual sound onset at the speaker remains an operator and physical-device evidence item.

From D:\BlindCurve run `.\test-all.ps1 -Phase4B -DeviceSerial emulator-5554 -RequireDevice` in normal Windows PowerShell. The Phase 4B flag selects the full regression including the signed broker bench. Require the new Android provider fixture instrumentation case to execute and pass on a capable emulator. A skip on a runtime without Ed25519 confirms the demo is unavailable there and leaves the runtime gate open. The earlier operator run stopped at Maven argument formatting in the broker stage.

In a debug APK with location permission granted and device location enabled, remain stationary, stop any live trip, and choose **Settings > Run signed synthetic encounter**. Allow the offline clip to initialize. Verify the synthetic notification, advisory activation, expiry and automatic stop. Run again and stop during warmup or immediately after activation. Repeat with app backgrounding, muted media and DND. Confirm no cue after stop or expiry and no specific warning in a normal live trip. The installed offline voice and native audio timing require device verification.

Keep D18, data privacy, synthetic/live isolation and offline bend advice independent of MQTT. Live signed admission still requires an independently verified geometry and clock mapping, motion-quality provenance and safety approval. Revocation, logout and disconnect clear any actual Phase 4A transport grant through its existing path. The offline fixture belongs to no account or broker session and is discarded when its synthetic trip ends. Handset and real-road validation remain separate. Do not start Phase 4C.

## Phase 4C checkpoint and Phase 5A handoff

Phase 4B software acceptance is closed with 213 distinct passes. Operator registration and connectivity succeeded. Physical audible playback was deferred because the emulator reported offline speech unavailable.

Phase 4C software acceptance is closed with 220 distinct passing tests across eight passing stages. The Android XML verifies 100 JVM tests. See [progress](PROGRESS.md) for the transcript and counts and [performance results](PERFORMANCE_RESULTS.md) for the operator measurements and sample sizes.

Phase 5A implements read-only Google Maps visualization using the existing location state. Follow the [setup and acceptance guide](PHASE-5A-MAPS.md) for the consolidated key-free regression and the separate keyed rendering checklist. Preserve single GPS ownership, D18, synthetic isolation, applicable deferred API checks, handset communication and physical audible playback. Routing, P2P, deployment and field trials require separate authorization.

The operator resolved both failed Android stages in the Phase 5A transcript and verified the renamed APK, lint, Home branding, keyed tiles, attribution and the marker with 5.0 m reported accuracy. Launcher, account, notification and accessibility label checks remain unverified on-device. See the [manual map checklist](PHASE-5A-MAPS.md#interactive-rendering-verification) for open interaction, location, offline and H9 evidence.

## Phase 5B handoff

Implementation covers guest Places search and signed-in route preview using an explicitly authorized current fix. Review the [operator guide](PHASE-5B-ROUTING.md) for Cloud setup, quota controls, endpoint contract, consolidated verification and the keyed stationary checklist. Use the prior Maps key and dedicated Places and Routes keys. Neither the route nor contextual hazard pins qualify as advisory evidence.

Collect the consolidated transcript, Android test and lint reports, and keyed evidence before closing Phase 5B. Keep D18, applicable deferred API checks, handset communication, physical audible playback, contractual review and real-road validation open. Phase 5C P2P work awaits separate authorization.

## Remaining limitations and evidence gates

| Boundary | What remains to establish |
| --- | --- |
| Mathematical model | Acceleration limits, GNSS allowance and causal motion signs are synthetic assumptions. Unseen reversals, bias and overlapping arms can produce misses or confidently wrong tracks. The 24 m width gate can reject even a centered cold-start fix above 4.5 m reported radius. Publish the resulting misses and unknown time. |
| Simulation | A longitudinal meeting is an encounter proxy. Lane conflict, actual visibility, grade, independent stacked roads, unequipped vehicles and human reaction cannot be validated by this fixture. Missing evidence remains unknown. |
| Security and radio | The simulator exercises trust inputs and time-boundary behavior. Real credential provisioning/revocation, confidential peer channels, drift bounds, replay handling across restart, SDK disclosure and end-to-end deadlines require two-device evidence. An enrolled sender can report plausible false positions. |
| Device and driver | The prototype passed operator-reported background, locked-screen and phone audio restriction checks. Mountain NLOS contact, first authenticated observation, service survival and warning behavior across field conditions and OS suspension, actual audio latency, energy and usefulness to a driver remain unverified. A frozen OS cannot guarantee a repaint deadline. No personal telemetry collection or field trial is authorized. |
| Performance | Nominal point gates: recall ≥90%, false-positive approaches ≤5%, ≥3 s lead for ≥80% of all nominal positives, warm all-trigger p95 ≤600 ms. Count missed onsets and unknown outcomes. At every specific use, upper observation age ≤1 s. All invariant cases must pass, including zero unauthorized disclosures, stale specific cues and clearance outputs. |

The Phase 0 design ledger has no unresolved design blocker. The Phase 2D live-road acceptance blocker remains open. Safety acceptance and measured performance require independent verification on future implementation evidence.

### Registration follow-up

Run `./scripts/test-registration.ps1` from the repository root in normal Windows PowerShell. Follow the [ADB reverse and debug registration instructions](../android/README.md#emulator-account-registration) for the live disposable-account check. Preserve the existing generic HTTP conflict response, BCrypt policy and auth throttling. The specific field that rejected the earlier operator submission remains unknown. This checkpoint leaves Phase 4B and D18 boundaries in force.

### Phase 5B route integration follow-up

The pre-correction eight-stage regression passed and the operator confirmed keyed Maps and Places behavior. The current correction addresses the remembered navigation state, route explanations and camera lifetime. See [progress](PROGRESS.md#phase-5b-navigation-correction). For the local keyed bench, the operator temporarily uses a Routes-API-only backend credential without an application restriction. Before deployment, use stable-egress IP restrictions or supported server-side OAuth and verify access controls. Keep backend/.env ignored.

After the Android-only regression, open Home and start location display while stationary. Sign in, select a destination and return to Home. Confirm the camera and current fix, then select **Calculate from my location**. Verify a route polyline, distance and estimated travel time. Repeat sign-out and stale-fix checks without submitting another live route. Phase 5C remains unauthorized.

### Replace the stale route backend

The running port 8080 backend denied the disposable USER before route validation. The newly packaged backend on a separate port accepted the same probe and rejected the input at validation. Stop the old backend in its terminal and start the new packaged backend with the existing `backend/start-backend.ps1` launcher so it loads local settings. The fresh jar is under `backend/target`.

From the repository root, use `.\scripts\test-route-authorization.ps1 -Live` for the single synthetic-coordinate keyed smoke check. The script checks authentication and admission first and prints only approved statuses, recognized codes and route measurements. Omit `-Live` for the zero-Google-call authorization check. Then verify the installed Android app draws the route and shows distance and ETA for a nearby destination. A locally configured key was confirmed by presence only. The deployment credential restrictions, D18, offline independence, physical device/audio and real-road acceptance gates remain open.

### Phase 5B final verification handoff

The new backend passed the live synthetic-coordinate probe, and the installed APK framed and rendered a signed-in route to Stanford University with distance and ETA. See [the evidence and test reconciliation](PROGRESS.md#phase-5b-keyed-verification-4-december-2026). Complete the affected REST and Android build, lint and targeted JVM checks in normal PowerShell with Docker running:

```powershell
& .\scripts\test-backend.ps1 -Mode Integration; $backendResult = $LASTEXITCODE; & .\android\gradlew.bat -p .\android :app:assembleDebug :app:lintDebug :app:testDebugUnitTest --tests com.blindcurve.app.ui.NavigationPreviewTest --tests com.blindcurve.app.remote.AccountSessionTest; if ($backendResult -ne 0 -or $LASTEXITCODE -ne 0) { throw 'Affected regression failed.' }
```

The live smoke has already passed. Manual hazard overlay provenance and expiry, account switching, offline recovery, renderer isolation and handset validation remain separate. Rotate the temporary Routes API key before deployment and restrict it by stable backend egress IP or use supported server-side OAuth.

### Phase 5C preparation

Phase 5C awaits explicit approval and remains experimental. Start with a stationary two-device bench using synthetic observations and the existing replaceable transport and evidence admission boundary. Compare candidate Android transports for API 26+ compatibility, permissions, hardware and Play services dependencies, internet independence, background behavior and provider terms. Document the device and OS support matrix before choosing a transport.

Use opt-in session-scoped discovery with opaque identifiers. Define explicit pairing and peer confirmation, authenticated and encrypted session setup, capability negotiation, bounded retry and teardown on cancellation, permission loss, disconnect or session expiry. Reuse signed evidence identity, freshness, ordering, replay rejection and withdrawal across MQTT and P2P. Loss of discovery or transport leaves coverage unknown. D18 and synthetic/live isolation stay in force.

Exercise two physical devices for discovery without internet, correct and incorrect peer identity, duplicate or stale messages, interruption, reconnection, clean teardown and evidence expiry. Keep handset communication, physical audible playback and real-road validation distinct. Live GPS sharing, deployment and road trials require separate authorization.

### Superseding Phase 5B checkpoint — 4 December 2026

Final-revision affected checks are present. Software acceptance is closed with 242 distinct cumulative passes. Skip the previous handoff regression and live smoke instructions for this revision. Carry forward the separate manual, D18 and physical checks in PROGRESS.md. Architecture review is authorized. Implementation of a successor milestone requires operator approval.

### Architecture approval boundary

The [regional architecture proposal](designs/regional-architecture.md), [proposed order](designs/regional-roadmap-proposed.md), [review findings](designs/regional-goldfish-review.md) and [next implementation prompt](designs/regional-pilot-prompt.md) are available for operator review. The proposed next milestone is the offline regional bend candidate pilot. Its real-corridor evidence gate is open. Deployment, P2P, road trials and implementation await their own approval.

### Regional pilot handoff

The local builder and prepared OSM pilot package are ready for operator inspection. See [runbook](../regional_bends/README.md), [measured results](REGIONAL-PILOT-RESULTS.md) and [independent implementation review](designs/regional-pilot-implementation-review.md). The regional pilot software passed its Python regression. The regional geometry gate is open. Review one connected directed itinerary against independently licensed evidence, including withheld spans and nearby alternatives. The proposed next milestone is the independent itinerary explorer after approval. Future route association, D18, P2P and deployment retain their own gates.

### Google Maps First Prototype handoff

Implementation and focused JVM checks are complete. The normal Gradle build and lint, targeted PostGIS cases, installation and stationary rendering rehearsal remain for acceptance. Use the [demo operator guide](GOOGLE-DEMO-OPERATOR.md) for the single verification command, install commands and short checklist. The pinned OSM sample is independent of the Google route and available as an offline schematic. Keep the existing builder available and pause geographic expansion. After acceptance, seek separate authorization for the experimental stationary two-handset P2P bench. See Phase 5C preparation for session-scoped discovery, consent and evidence requirements.

### Active-trip map verification handoff

The map camera, retained independent study layer and stationary debug controls have focused JVM evidence. Run the single targeted Gradle command in the [operator guide](ACTIVE-TRIP-MAP-OPERATOR.md), install the fresh APK, and verify the stationary start/end, gesture lock, route lifecycle, account/provenance and offline controls on the emulator. The separate synthetic procedure uses the existing signed replay and does not start live GPS. An emulator without a supported offline voice can verify visual activation and expiry only. D18, physical audible playback, real roads, P2P and deployment retain separate acceptance or approval requirements.

### Revised interaction and admin hazard handoff

The stationary-only map checklist is superseded. The [updated operator guide](ACTIVE-TRIP-MAP-OPERATOR.md) supplies the consolidated affected regression, V6 restart and APK installation steps, development admin provisioning link, and the live-trip reporting and informational pin checklist. Complete the Android, disposable PostGIS and stationary app acceptance on this revision before closing software acceptance. D18, handset audio and road-validation gates remain open. P2P and deployment remain separate.

### Admin map and community moderation handoff

The latest [operator guide](ACTIVE-TRIP-MAP-OPERATOR.md) supersedes the coordinate-grid checklist. Run the consolidated command with the device serial for the keyed-free camera instrumentation, restart the existing backend, then verify the three admin sections and Google rendering on the fresh APK. Enter test draft coordinates independently of Maps. Exercise review with a separate reporter account and verify UNKNOWN warning coverage remains outside administrator workflows. Validate a real foreground trip report and offline retry without adding a second GPS owner. Full Android, PostGIS and keyed rendering acceptance remain open.

## Unified moderation checkpoint

Run the [consolidated regression and fresh APK procedure](ACTIVE-TRIP-MAP-OPERATOR.md) before software acceptance. The earlier seven operator-reported PostGIS passes cover the preceding dashboard. This checkout adds V7 and an eighth affected integration case. Restart the local backend against the existing database, confirm Flyway V7, and verify the full stationary workflow with disposable test accounts.

From **Reports**, an ADMIN directly approves or rejects another account's report, then can publish an approved record as an expiring informational pin. The report remains private and the Home feed carries only presentation fields. Withdraw a current linked publication before withdrawing its approval. Use the **Admin pins** map to preview a location while authoring. The persistent coordinates come from independent evidence or the approved private report. Verify both USER and MODERATOR denials, edits returning published pins to draft, withdrawal, and separation from verified hazard and synthetic advisory paths.

Keep keyed rendering and end-to-end stationary checks open until observed. P2P, regional expansion and deployment remain outside this checkpoint.

## Final hazard management handoff

Use the [operator guide](ACTIVE-TRIP-MAP-OPERATOR.md) for local Demo Mode, the consolidated regression and a single-account stationary rehearsal. Enable the flag only against local university demonstration data. Starting without the flag keeps normal moderation and hides demo pins. Use a fresh V8 APK for new location-sharing consent. The V7 regression is historical evidence. Final V8 PostGIS, APK/lint and keyed operator acceptance are open.

The map and list now distinguish private reports, draft or published informational pins, and screen-only previews. If a source fails during verification, record the source label and displayed HTTP status or decoding category. Keep report bodies and credentials out of transcripts. After demo withdrawal, retrying the original report must not recreate the pin. D18 and the 23 bends, one hairpin and 48 withheld sections remain in scope for the stationary checks. P2P requires separate authorization.

### Backend-only V8 rerun

The previous consolidated run passed the Android stages and Flyway V1–V8. The single PostGIS startup error was corrected by explicitly disabling unrelated MQTT leases in the secondary University Demo test context. Its local-profile restriction and publication assertions still apply. Do not rerun Android for this test-only change. From the repository root, with Docker Desktop running Linux containers, run:

```powershell
. .\scripts\test-tools.ps1
Assert-TestDocker
$jdk = Resolve-TestJdk -Major 21 -Option '-BackendJdkPath'
$cases = @(
    'reportsDatabaseHealthWithoutDisclosingDetails',
    'rerunsFlywayWithoutPendingChanges',
    'informationalPinsEnforceRolesPrivacyRevisionAndWithdrawal',
    'publishesOneInformationalPinFromAnApprovedPrivateReport',
    'universityDemoPublishesOnceWithoutApprovingPrivateReport',
    'validatesReportInputAndProtectsIdempotencyAndOwnership',
    'moderationAndPublicationKeepSyntheticAndPrivateDataOut',
    'publishesAndWithdrawsWithDisposableApprovalFixture',
    'routePreviewRequiresAuthenticationAndSanitizesUnavailableAndInvalidRequests'
) -join '+'
Invoke-TestMaven -Jdk $jdk -MavenArguments @(
    'test-compile', 'failsafe:integration-test', 'failsafe:verify',
    "-Dit.test=PostgisBackendIT#$cases"
)
```

Pass requires nine green PostGIS cases in the refreshed Failsafe report. Preserve the existing credential audit and follow the stationary operator checklist for remaining demonstration acceptance.

### Persistent V8 upgrade
The restored V8 checksum is 2103131159. V9 carries the consent changes previously folded into V8. Stop the application, confirm the persistent database has successful V8 with that checksum and no V9, and take a local database dump outside the repository before restarting with the Maven launcher. Also check whether allow_demo_publication is already present. If so, or if the checksum/history differs, stop and inspect the schema before migrating. Do not repair Flyway history or reset the volume. After startup, confirm successful V9 and health. Rerun the nine backend cases above against disposable PostGIS for a fresh V1–V9 install. On the persistent development database, confirm one eligible consented report publishes once in local University Demo Mode and the existing records are available. The managed runner did not execute either database path.
