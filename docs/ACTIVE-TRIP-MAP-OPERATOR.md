# Active-trip map and informational hazards

## Consolidated verification and restart

From `D:\BlindCurve` in normal Windows PowerShell with the emulator and Docker Desktop's Linux engine running:

```powershell
.\scripts\test-active-trip-map.ps1 -DeviceSerial emulator-5554
```

This builds and lints the APK, runs focused Android JVM tests and the five admin camera and offline queue instrumentation cases, and uses disposable PostGIS for the affected backend checks. It makes no live Google calls. The earlier 38-test active-trip evidence predates the policy replacement and the informational schema. Verify this revision before closing software acceptance.

## University Demo Mode and restart

Use the existing local development database or a separate local demonstration database. Open the ignored `backend/.env` in your editor and set a single line:

```dotenv
BC_UNIVERSITY_DEMO_ENABLED=true
```

The flag defaults to false, applies only to the `local` profile, and is ignored under `prod`. To turn the mode off, remove the line or set it to `false` and restart. The published demo markers are then hidden, and their audit history is retained. Keep this file local and use the existing restricted Google keys documented in [Phase 5B setup](PHASE-5B-ROUTING.md).

Stop the old backend with Ctrl+C. From `D:\BlindCurve`, start the database and backend, then leave the terminal open:

```powershell
docker compose -f .\backend\compose.yml up -d --wait db
.\backend\start-backend.ps1 -Maven
```

Confirm the startup reports Flyway V8. From a second terminal, confirm health and install the APK built by the consolidated command:

```powershell
Invoke-RestMethod http://127.0.0.1:8080/api/v1/health
adb -s emulator-5554 install -r .\android\app\build\outputs\apk\debug\app-debug.apk
adb -s emulator-5554 reverse tcp:8080 tcp:8080
```

## Stationary demonstration with one account

1. Sign in as ADMIN once if you also want to demonstrate editing and cleanup. Use the [existing local role setup](../backend/PHASE-3B.md#windows-operator-check) before the demo. A USER can demonstrate reporting and Home display with the same account.
2. While safely parked, open **Report hazard**, accept a fresh precise location and submit after reading the sharing notice. If testing the offline queue, reconnect and refresh **My reports**. Confirm one synchronized unverified demo report, then open Home and allow the informational layer to refresh. The new unverified marker carries a generic public description. The report description and account stay private.
3. As the same ADMIN, open **Account → Manage hazards**. The default list includes private reports and informational pins. Select the published row to focus the marker, then tap its marker to open the same record. Try optional filters and separate report and pin pagination. A failure shows its source and HTTP or response category. Transient failures preserve the other source and previously loaded pages.
4. Tap or hold the map after **Add hazard**. The visible coordinates update as the marker moves. **Keep demo preview** retains the pin in this screen only. For a persistent draft, select **Enter independent coordinates**, type coordinates from independent evidence, and complete the expandable provenance section. Report-linked pins keep their original location. Edits to a published informational pin return it to draft. Withdraw the demo report's published pin as the same ADMIN, return Home and verify that it disappears after refresh.
5. On Home, check the 23 bend candidates, one hairpin and 48 withheld sections. Confirm a route change leaves the study counts fixed and informational pins never act as verified warnings. Repeat trip navigation, follow/recenter and reporting with an active stationary trip, then check the study schematic offline.

In ordinary local mode, an ADMIN can still review another account's pending report, approve or reject with a reason, and publish an eligible approved report with separate public copy. Demo publications need no staff review. Both publishing paths preserve the private report. Older queued submissions without consent remain private. Existing verified hazard snapshots and warning coverage use their separate pipeline.

## Signed synthetic encounter and audio

End the live trip before starting **Settings → Run signed synthetic encounter** on a stationary debug device. Keep location permission and device location enabled for foreground-service prerequisites. The signed fixture supplies synthetic evidence independently of live GPS. Verify activation, expiry and early stop. If Android reports **Offline speech unavailable**, record visual behavior separately and leave physical audible playback open. Keep real-road and handset validation separate.

