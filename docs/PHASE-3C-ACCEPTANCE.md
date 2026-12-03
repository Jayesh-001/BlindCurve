# Phase 3C OnePlus acceptance

Routine regression is automated via [test-all.ps1](../test-all.ps1). The [isolated REST suite](../scripts/test-rest.ps1) covers the Phase 3B API checks below. Use this handset procedure for device-specific evidence and to reproduce integrated behavior when an accessible phone is available.

Use the development database and a test account. Keep the OnePlus stationary except for controlled passenger checks. Record pass, fail or blocked for each row. Omit credentials, tokens and precise locations from the evidence. The Phase 3C software and field evidence are tracked separately in [PROGRESS.md](PROGRESS.md).

## Start and connect

Start Docker Desktop. Open PowerShell for the backend and use the existing `.env` and database volume. Consult the [backend operator guide](../backend/PHASE-3B.md) if the local signing key is missing.

```powershell
Set-Location D:\BlindCurve\backend
$env:JAVA_HOME = Join-Path $env:USERPROFILE '.jdks\temurin-21.0.13.1'
docker compose up -d --wait --wait-timeout 120 db
.\start-backend.ps1
```

In a second terminal, unlock the phone, connect over USB with USB debugging enabled, and approve the debugging prompt. Use Android Studio's JDK and the installed Android SDK. Verify the serial and select it with `-s` if multiple devices appear.

```powershell
Set-Location D:\BlindCurve\android
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
& $adb devices -l
& $adb reverse tcp:8080 tcp:8080
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
& $adb install -r .\app\build\outputs\apk\debug\app-debug.apk
& $adb shell am start -n com.blindcurve.app/.MainActivity
```

`adb reverse` gives the debug app a USB path to Windows loopback. It can still work with mobile data and Wi-Fi off. To test backend loss independently of internet loss, use `& $adb reverse --remove tcp:8080` and then re-add the mapping. Repeat the reverse command after reconnecting the device or rebooting. Use a separate approved HTTPS test deployment for remote transport testing.

## Android verification

| Exercise | Evidence to record |
| --- | --- |
| Register or sign into the development account. Check profile, incorrect-password handling, sign-out and guest access. | The correct account appears, requests fail visibly when appropriate and guest GPS and trips still work. The profile and outbox from the previous account are hidden after sign-out or switch. |
| Remove the reverse mapping before creating an authorized stationary test report. Close and reopen the app, then reboot the phone. Re-add the mapping. | The original queued item survives with its initial observation and UUID. Network recovery yields one server report. Refresh My reports and verify moderation state and local/server reconciliation. |
| Record a second test report under account A while disconnected, then sign out and sign into account B after reconnecting. | B cannot see or send A's queue. A can resume its own pending submission after signing in again. |
| Test missing precise location, stale or degraded GPS, revoked permission, backgrounding and service interruption. | Ineligible fixes cannot submit a new observation. The reporting gate requires parked/passenger confirmation. A stopped or interrupted trip clears active warnings, and an app restart starts idle. |
| Hold or interrupt a backend request with a test proxy under the operator's control. Recover network and check retry behavior. | Timed-out work ends visibly. UI stays responsive. Report retries keep the same ID. An ambiguous token rotation requires sign-in. The local advisory path continues independently. |
| Use the debug synthetic demonstration while offline, including restricted audio. | Synthetic warning and expiry remain isolated from live trip inputs. Check the visual state and audible onset separately. Repeat with the trip service interrupted. |
| Download a region with a test account on the development backend. Check online/offline indicators, force-stop/reopen and reboot. | Empty data displays unknown coverage. An eligible cached snapshot may continue only to its original deadline on the same boot. Reboot or an untrusted time reference yields unknown until a new snapshot is accepted. |
| Exercise positive verified publication, online withdrawal and geometry revocation if independently approved evidence is available. | The correct regional data caches and expires. Known withdrawal removes the affected cached revision before replacement. Live downloaded advisories require independently verified matching coverage, including plausible neighboring roads. Synthetic fixtures establish software behavior only. |

## Deferred Phase 3B Postman checks

Use the [Phase 3B collection and operator guide](../backend/PHASE-3B.md). Record the actual status and observation for each group.

1. Check `/users/me`, unauthenticated requests, explicit route permissions for USER, MODERATOR and ADMIN, and access to an owned report versus another user's report.
2. Exercise refresh rotation, old-token replay and logout. Check that subsequent protected requests with a revoked family fail.
3. Submit a unique report, replay the exact request, then change its payload while retaining the ID. Confirm 201, 200 with the same server ID, and 409 respectively. Read the owner's list and detail.
4. Review the moderation queue and candidates. Check allowed transitions, own-report restriction and a stale moderation revision.
5. Check synthetic publication rejection, dataset metadata, a full regional response, scope and version errors, and the invalidation endpoint. Complete the positive publication, withdrawal and geometry-revocation cases only with independently approved evidence.

Physical-device checks and deterministic fixtures provide software evidence. GPS uncertainty on mountainous roads, actual hazard coverage, field audio timing and real-road safety acceptance require separate evidence and authorization.
