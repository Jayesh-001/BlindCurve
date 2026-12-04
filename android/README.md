# Phadi Maps for Android

[Google Maps setup and rendering verification](../docs/PHASE-5A-MAPS.md)

[Destination search, route previews and Android Places credentials](../docs/PHASE-5B-ROUTING.md)

Phase 2A is the native Kotlin/Compose foundation for `com.blindcurve.app`. It includes Home, Destination search, Report a hazard and Settings, a location permission flow, trip-preview controls and an Android internet status indicator. The interface remains usable without Google credentials. Live vehicle detection is displayed as unavailable.

Phase 2B adds foreground GPS diagnostics. The app uses the Google Play services location library where available and Android location providers elsewhere. Google Maps integration is postponed. GPS diagnostics require no API key, Cloud billing or internet connection in the app.

Phase 4A adds a debug-only, consented MQTT 5 diagnostics connector using Eclipse Paho 1.2.5. It shares the foreground trip lifecycle and existing account identity. Android sends no location through MQTT and always leaves peer evidence unknown. Guest tracking and offline alerts use their existing local paths. For the ignored bench CA asset, private ADB port forwards and join instructions, see the [Phase 4A operator guide](../docs/PHASE-4A-ACCEPTANCE.md#optional-development-broker-and-android-diagnostics).

## Build and run on Windows

1. Open Android Studio and choose **File → Open**. Select `D:\BlindCurve\android`, the directory containing `settings.gradle.kts`.
2. In **Tools → SDK Manager**, select **Android SDK Platform 37**, **Android SDK Build-Tools 36.0.0** and **Android SDK Platform-Tools**. Point Android Studio to the SDK if it is already installed. Studio can generate the ignored `local.properties` file.
3. Set **Gradle JDK** to Android Studio's bundled JDK 25 or a compatible JDK such as 17 or 21. Sync the project with access to `services.gradle.org`, its download redirects, Google Maven, Maven Central and the Gradle Plugin Portal. The first sync downloads the pinned Gradle distribution and dependencies.
4. On a phone running Android 8.0 or later, enable **Developer options** and **USB debugging**. Connect with a data-capable cable, unlock the phone and approve its USB debugging prompt. If Windows does not recognize the phone, install its OEM USB driver or pair through **Wireless debugging** where supported.
5. Select the **app** configuration and your device in Android Studio, then click **Run**. Follow the Phase 2 regression checklist below.

If editing `local.properties` manually, escape Windows backslashes as `\\` or use forward slashes, for example `sdk.dir=C:/Users/YourName/AppData/Local/Android/Sdk`. Git excludes `local.properties`, Gradle caches, build outputs, credential properties and signing keystores under this project.

For a PowerShell build, use the wrapper from this directory. Set `JAVA_HOME` to the selected JDK if Java is absent from PATH. Set `ANDROID_HOME` to the SDK directory or let Studio create `local.properties`.

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

After a successful build, the APK is at `app\build\outputs\apk\debug\app-debug.apk`. The unit tests cover GPS diagnostics, trip tracking, bend matching and warning lifecycle.

The corrected Phase 2B GPS smoke test and Phase 2C build and trip smoke test passed on the OnePlus CPH2767 running Android 16. See [progress](../docs/PROGRESS.md) and [handoff](../docs/HANDOFF.md) for current verification status.

## Phase 2B device acceptance

Build with the wrapper command above on the Windows host, with DNS access to Google Maven for the new Play services location dependency. Use Android Studio **Run**, or from this project directory use:

```powershell
& "$env:ANDROID_HOME\platform-tools\adb.exe" devices -l
& "$env:ANDROID_HOME\platform-tools\adb.exe" install -r .\app\build\outputs\apk\debug\app-debug.apk
& "$env:ANDROID_HOME\platform-tools\adb.exe" shell am start -n com.blindcurve.app/.MainActivity
```

Run the following while safely stationary. Record states and approximate fix age/rate, without copying precise coordinates.

| Check | Expected result |
| --- | --- |
| Home → Current location, confirm stationary use and grant precise access. Test outdoors with an open view of the sky. | A fresh fix shows live coordinates, available quality, fix age and actual received rate after several observations. Speed and travel bearing can read Unknown. Live vehicle detection stays unavailable. |
| Stop GPS diagnostics, reopen, then leave Home, press Home or lock the phone. | The fix clears, acquisition stops and returning requires a new start. Rapid start/stop does not leave duplicate callbacks running. Trip tracking stays separate. |
| Deny access, repeat until Android stops offering the prompt, and use app settings to restore permission. Also test approximate access and revoke an existing grant. | Permission state is visible. Blocked access offers settings. Approximate fixes are degraded. Revocation clears coordinates and stops diagnostics. |
| Toggle device location off and back on, preferably from Quick Settings. | GPS reports disabled and clears coordinates. If the activity pauses, return and restart diagnostics. A new fix recovers the state after re-enable. |
| Disable Wi-Fi first, disable mobile data, and try airplane mode where the phone allows location. Restore the networks afterward. | The connectivity status tracks validated internet independently. A fresh fix may still be available. If none arrives, diagnostics show waiting, unavailable or stale and hide expired coordinates. Internet restoration does not enable vehicle detection. |
| Start under poor reception indoors, or take a stationary handset with an existing fix into an area of weak reception and wait. | Poor accuracy is labeled degraded. Missing or expired fixes do not appear current. Return to open sky and check recovery. |
| Check launcher, system light/dark themes, Destination Search and Report a Hazard. | The launcher icon is visible, status-bar icons are readable, and the Phase 2A placeholder screens still work. |

The requested interval is 1 second with experimental 5-second stale, 10-second missing and 50 m accuracy thresholds. GPS delivery varies with device and environment, especially during offline cold starts. The app keeps only the current diagnostic fix in memory and does not transmit it.

## Phase 2C targeted device acceptance

Rebuild with the wrapper command above and install the resulting debug APK. Use a stationary setup for controls and a controlled passenger test for motion. Leave precise coordinates out of reports.

| Check | Expected result |
| --- | --- |
| Start with location disabled or permission denied, then enable location and start again. | No false active state. After any permission prompt, return to Home and explicitly confirm Start trip again. |
| Allow notifications, start a trip, then press Home, open another app, lock the screen and return. | Ongoing notification, advancing elapsed time, and fresh updates when location is available. The app returns to the same session. Rotate and confirm the same behavior. The notification shows tracking status and no coordinates. |
| End from the notification and from Home in separate trips. Try rapid start/end and a diagnostics-to-trip handoff. | One session and subscription at a time. Ending clears the fix and removes the notification. A later trip starts with a new session. |
| Deny notifications and repeat Start. | Android 13+ may show the service only under Active apps. Home explains how to end the trip when drawer notifications are off. |
| Disable location during a trip, restore it, then revoke location permission in a separate run. | Device location loss hides the fix and degrades the trip. A usable new fix restores quality. Permission revocation ends tracking or the OS kills the app. Opening the app after process death is idle. |
| Disconnect internet, restore it, and test a controlled route with a deliberate location gap. | Internet status changes independently. Distance grows only from eligible observations and does not bridge a missing-data gap. |
| Force-stop the app during a trip and launch it again. | The app is idle with no restored trip or coordinates. The service never starts itself. |

Trip distance sums short, straight-line segments. Each endpoint must have reported horizontal accuracy of 25 m or better and credible motion. The estimator rejects gaps over 3 seconds, small movement consistent with drift, and implausible jumps (over 60 m/s or inconsistent with the reported speeds). Slow movement and curves can be undercounted. The one-second target is a request, and the UI reports delivered cadence. Android or OEM battery management can throttle or end tracking, including while locked. A new trip always requires user action. Full Phase 2 manual regression follows Phase 2D.

## Phase 2D synthetic demonstration

While stationary, open **Settings** in a debug build and choose **Run synthetic demo**, with no active trip. The demo can run in airplane mode. It approaches the Python hairpin, enters the bend, then loses its fix. Expect an approach advisory, an in-bend visual and later an uncertain state. An installed English offline TTS voice and normal audio settings allow a spoken approach advisory. With media muted, Do Not Disturb enabled, or an offline voice unavailable, the visual remains. Use **Stop synthetic demo** or leave Settings to end the replay.

The debug demonstration cannot feed live trip tracking. The app ships no verified live-road hazard bundle. A live trip shows **Offline hazard data unavailable** and **Hazards unknown**. Google Maps and live vehicle detection remain unavailable.

## Phase 2 manual regression checklist

Run the build, unit-test and lint tasks above on the operator host, then install the debug build. Record pass, fail or blocked per scenario on the OnePlus, without precise coordinates. Use stationary setups, synthetic replay or a controlled passenger test. Keep hands-on controls out of the driver's workflow.

| Phase | Exercise | Expected result |
| --- | --- | --- |
| 2A | Launcher, light/dark and status bar, Home, Settings, Destination Search and Report a Hazard navigation | Screen renders and navigation returns normally. Map, search and reporting remain placeholders. |
| 2A–2B | Precise, approximate, first and repeated denial, settings recovery, and permission revocation | Correct permission state. Approximate and unavailable fixes are identified. Revocation clears readings. |
| 2B | Stationary diagnostics in open sky, Stop, backgrounding, lock, weak reception, location disabled/re-enabled, airplane mode and network restoration | Fresh values and actual observed cadence when available. Zero speed and unknown bearing remain distinct. Stale or stopped sessions clear readings. Internet status is independent. |
| 2C | Disabled-location start, rapid start/end, diagnostics handoff, rotation, another app, screen lock, notification and Home stop, notification denial, process death | Follow every case in [Phase 2C device acceptance](#phase-2c-targeted-device-acceptance). Confirm one session, clean stop and idle after relaunch. |
| 2C | Stationary and controlled passenger trip, brief quality loss, and a location gap | Elapsed summary works. Estimated distance stays near zero while stationary and never bridges a missing-data gap. The app reacquires only from a usable fix. |
| 2D | Debug demo with offline voice, no network, normal audio and no competing focus | One approach cue, then in-bend visual, then expiry with no replay. |
| 2D | Muted media, silent mode, Do Not Disturb, denied or interrupted focus, unavailable offline voice | A visual advisory remains eligible. Audio never bypasses silence or plays an expired cue. |
| 2D | Stop demo, leave Settings, background, rotate, or open a live trip after the demo | Demo cleanup stops speech and clears its state. Live tracking never reads demo positions or hazards. |
| 2D | Live trip with absent verified data, plus a release build inspection | Live trips indicate hazards unknown. Release has no demo controls or fixture. Live vehicle detection remains unavailable. |

For the future verified-dataset path, independently verify both approach directions, moving away, stationary inside, adjacent-road ambiguity, stale fixes, loss and recovery, locked-screen advisory delivery and end-trip cancellation on a controlled setup. This is blocked until a verified live dataset is available.

[Android hardware-device setup](https://developer.android.com/studio/run/device) · [AGP 9.2 compatibility](https://developer.android.com/build/releases/agp-9-2-0-release-notes) · [Gradle Java compatibility](https://docs.gradle.org/current/userguide/compatibility.html)

## Emulator account registration

Start the local backend on the workstation's port 8080. From PowerShell, forward the emulator's loopback port to the workstation and verify the mapping.

```powershell
adb -s emulator-5554 reverse tcp:8080 tcp:8080
adb -s emulator-5554 reverse --list
```

The debug APK defaults to `http://127.0.0.1:8080`. If a Gradle property or environment variable overrides `BC_BACKEND_URL`, rebuild the debug APK with that loopback URL. Keep PostGIS on the workstation. Run `./scripts/test-registration.ps1` from the repository root for the targeted checks. After rebuilding and restarting Spring Boot and installing the new debug APK, use a disposable email and a password of at least 12 characters and at most 72 UTF-8 bytes. Record the HTTP status and redacted validation message if registration fails. Keep passwords and tokens out of logs.

**Run signed synthetic encounter** appears in debug Settings when no trip owns location and the platform exposes Ed25519 key and signature support. During this synthetic run Settings shows its Stop control. A live trip hides the synthetic control. To start, keep the app resumed, grant location permission, and enable device location. The service needs those for foreground promotion and acquires no GPS fixes in this mode. Account sign-in and backend connectivity are independent of the demo. Spoken output requires an installed offline English voice and eligible audio settings.

Phase 4C debug Settings distinguishes MQTT connect, reconnect, unavailable, expired and retry-limit states, and separately reports clock width, sampled peer age and rejection/expiry counts for the signed synthetic replay. Use `./test-all.ps1 -Phase4C -DeviceSerial emulator-5554 -RequireDevice` from the repository root for the full regression. The real GPS and offline bend advisory paths continue independently.
