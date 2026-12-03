# Phase 4A operator setup and acceptance

Use normal Windows PowerShell from `D:\BlindCurve` with Docker Desktop running Linux containers, both existing JDKs and Android SDK configured, OpenSSL on PATH, and a booted emulator. The full runner uses disposable PostgreSQL/PostGIS and Mosquitto instances for Phase 4A. It does not use the persistent backend database or the development broker.

Install the pinned synthetic bench dependencies into the same Python environment the runner uses. The commands below use the existing `.venv313` if that is your configured simulation environment. If you use another environment, use its interpreter for installation and pass its path as `-PythonPath` on the verification command.

```powershell
& .\simulation\.venv313\Scripts\python.exe -m pip install -r .\simulation\requirements-mqtt.txt
```

Run the consolidated verification and the two-client demonstration together.

```powershell
.\test-all.ps1 -Phase4A -DeviceSerial emulator-5554 -RequireDevice
```

The final `Signed synthetic MQTT bench` stage runs the Python protocol tests, generates unique development trust material outside the checkout, starts the disposable broker on a dynamically allocated IPv4 loopback port and runs `MqttBenchAcceptance` against a new PostGIS database. The demonstration prints outcomes for TLS trust and hostname failures, exact subscriptions, authenticated two-way exchange, duplicate, spoofed and stale inputs, evidence expiry, restart and fresh delivery, and logout eviction. It checks for absent retained or queued samples before and after a broker outage. The transcript appears in `test-logs/`. Maven XML for this stage is under `backend/target/failsafe-reports/TEST-com.blindcurve.backend.MqttBenchAcceptance.xml`. The earlier Failsafe report contains the existing REST suite and the added enrollment cases. Android XML, APK, lint and emulator evidence must come from the same checkout. The demonstrated clock is a shared host monotonic clock, and Python generates synthetic road-relative positions. The results establish no handset radio, GNSS or road-safety measurement.

## Optional development broker and Android diagnostics

Generate a dedicated local CA and server certificate, then start the Compose broker. The existing backend `.env` is still required for Compose interpolation. The MQTT profile leaves the existing PostGIS service and volume in place.

```powershell
Set-Location D:\BlindCurve
.\scripts\Initialize-MqttBench.ps1
$bench = Join-Path $env:LOCALAPPDATA 'BlindCurve\mqtt-bench'
$env:BC_MQTT_LEASE_DIR = Join-Path $bench 'leases'
docker compose -f .\backend\compose.yml --env-file .\backend\.env --profile mqtt up -d --build --wait mqtt
```

Run the backend in its existing `local` profile with `BC_MQTT_LEASE_DIR` in the launcher process environment. An unset variable disables enrollment. Use synthetic accounts and keep the loopback development scope separate from any real trip. A private CA signing key lives in `authority`, while the read-only `tls` mount contains the server certificate and its private key. Clients receive only `tls/ca.crt`. The generated CA lasts 30 days and the server certificate lasts 7 days. To rotate, generate into a new private directory, stop the bench, switch `BC_MQTT_BENCH_DIR` and `BC_MQTT_LEASE_DIR` together, update the clients' CA and restart. Re-enroll both clients. Retire the old directory and keys once they are no longer needed. The broker's hostname verification expects `localhost` or `127.0.0.1` from the issued certificate.

For a stationary Android debug bench check, copy the development CA to the ignored `android/app/src/debug/assets/mqtt-bench-ca.pem` before building the debug APK. Set ADB reverse for `tcp:8080` and `tcp:8883` on the selected emulator or authorized handset. An independently authenticated synthetic account creates a scope at `POST /api/v1/mqtt/bench/scopes` with a raw Ed25519 public key in lowercase hex and shares the scope and invitation privately. Generate a fresh, separate receiver public key for the Android identity. Only the public half goes into the app. Sign in online with the second synthetic account, open **Settings → Developer · MQTT bench**, enter the scope, invitation and receiver public key, and opt in. An optional join uses the account's current access token and leaves refresh rotation to ordinary account workflows. Check state with a precise permitted active trip, then withdraw consent, end the trip, revoke the grant, remove location permission and sign out in separate runs. Connectivity and account state can vary independently. Confirm that ordinary local tracking and advisories continue to follow their existing eligibility rules. Android confines the connection to the debug bench, subscribes to the authorized topic and discards payloads. Real device observations never enter the MQTT path.

Generate a receiver key from the same Python environment used for the demonstration. The command prints a public key only and discards the ephemeral private key.

```powershell
& .\simulation\.venv313\Scripts\python.exe -c "from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey; print(Ed25519PrivateKey.generate().public_key().public_bytes_raw().hex())"
```

## Acceptance boundary

Require current passes for the inherited suite and new Phase 4A stages. Preserve the [Phase 3C pending handset and manual API checks](PHASE-3C-ACCEPTANCE.md), verified matching geometry under D18, and separate professionally controlled physical and real-road validation. Phase 4B requires its own authorization.

Suggested GitHub Desktop summary after verification: `feat: add Phase 4A synthetic MQTT TLS bench`.
