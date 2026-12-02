# BlindCurve Android

Phase 2A is the native Kotlin/Compose foundation for `com.blindcurve.app`. It includes Home, Destination search, Report a hazard and Settings, a location permission flow, trip-preview controls and an Android internet status indicator. The interface remains usable without Google credentials. Live vehicle detection is displayed as unavailable.

Phase 2B adds foreground GPS diagnostics. The app uses the Google Play services location library where available and Android location providers elsewhere. Google Maps integration is postponed. GPS diagnostics require no API key, Cloud billing or internet connection in the app.

## Build and run on Windows

1. Open Android Studio and choose **File → Open**. Select `D:\BlindCurve\android`, the directory containing `settings.gradle.kts`.
2. In **Tools → SDK Manager**, select **Android SDK Platform 37**, **Android SDK Build-Tools 36.0.0** and **Android SDK Platform-Tools**. Point Android Studio to the SDK if it is already installed. Studio can generate the ignored `local.properties` file.
3. Set **Gradle JDK** to Android Studio's bundled JDK 25 or a compatible JDK such as 17 or 21. Sync the project with access to `services.gradle.org`, its download redirects, Google Maven, Maven Central and the Gradle Plugin Portal. The first sync downloads the pinned Gradle distribution and dependencies.
4. On a phone running Android 8.0 or later, enable **Developer options** and **USB debugging**. Connect with a data-capable cable, unlock the phone and approve its USB debugging prompt. If Windows does not recognize the phone, install its OEM USB driver or pair through **Wireless debugging** where supported.
5. Select the **app** configuration and your device in Android Studio, then click **Run**. Open each screen and try approximate, precise and denied location access. Start and end the trip preview, then change internet connectivity and confirm that live vehicle detection still reads unavailable.

If editing `local.properties` manually, escape Windows backslashes as `\\` or use forward slashes, for example `sdk.dir=C:/Users/YourName/AppData/Local/Android/Sdk`. Git excludes `local.properties`, Gradle caches, build outputs, credential properties and signing keystores under this project.

For a PowerShell build, use the wrapper from this directory. Set `JAVA_HOME` to the selected JDK if Java is absent from PATH. Set `ANDROID_HOME` to the SDK directory or let Studio create `local.properties`.

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

After a successful build, the APK is at `app\build\outputs\apk\debug\app-debug.apk`. The unit tests exercise permission classification and trip-preview state.

The corrected Phase 2B build and essential stationary GPS smoke test passed on the OnePlus CPH2767 running Android 16. See [progress](../docs/PROGRESS.md) and [handoff](../docs/HANDOFF.md) for evidence and the current Phase 2C verification status.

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
| Stop GPS diagnostics, reopen, then leave Home, press Home or lock the phone. | The fix clears, acquisition stops and returning requires a new start. Rapid start/stop does not leave duplicate callbacks running. Trip Preview stays separate. |
| Deny access, repeat until Android stops offering the prompt, and use app settings to restore permission. Also test approximate access and revoke an existing grant. | Permission state is visible. Blocked access offers settings. Approximate fixes are degraded. Revocation clears coordinates and stops diagnostics. |
| Toggle device location off and back on, preferably from Quick Settings. | GPS reports disabled and clears coordinates. If the activity pauses, return and restart diagnostics. A new fix recovers the state after re-enable. |
| Disable Wi-Fi first, disable mobile data, and try airplane mode where the phone allows location. Restore the networks afterward. | The connectivity status tracks validated internet independently. A fresh fix may still be available. If none arrives, diagnostics show waiting, unavailable or stale and hide expired coordinates. Internet restoration does not enable vehicle detection. |
| Start under poor reception indoors, or take a stationary handset with an existing fix into an area of weak reception and wait. | Poor accuracy is labeled degraded. Missing or expired fixes do not appear current. Return to open sky and check recovery. |
| Check launcher, system light/dark themes, Destination Search, Report a Hazard and trip-preview start/end. | The launcher icon is visible, status-bar icons are readable, and the Phase 2A placeholder screens and trip-preview controls still work. |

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

[Android hardware-device setup](https://developer.android.com/studio/run/device) · [AGP 9.2 compatibility](https://developer.android.com/build/releases/agp-9-2-0-release-notes) · [Gradle Java compatibility](https://docs.gradle.org/current/userguide/compatibility.html)
