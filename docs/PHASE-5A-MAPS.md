# Phadi Maps Google Maps setup and acceptance

Phase 5A adds the Google basemap to Home. It uses the existing trip fix or a stationary diagnostics fix and keeps map availability separate from GPS, trips, reports and advisories. Map tiles and road shapes never enter warning eligibility. D18 remains in force. During the synthetic encounter, the app pauses the map and displays no live location marker.

## Presentation decisions

- The app paints its own marker and reported accuracy circle instead of enabling the SDK My Location layer. This reuses the app's location subscription and its freshness and permission checks. The SDK loads only after the user opens the map from the Home disclosure.
- Recenter is explicit. Continuous follow would keep moving the viewport with each fix, make inspection harder and disclose more of the route to Google. The app keeps camera state in memory, and resets a recentered view to the overview when its fix is lost. Changing permission, leaving Home, losing connectivity or starting the synthetic encounter disposes the view. During live trip ownership an already open map is read-only, keeping gesture, recenter and retry controls out of the driving UI.
- A bounded load attempt with retry gives the user a way out of a blank renderer. Offline caching would require a separately approved map source and licensing assessment. The Android renderer supplies no hazard evidence.

## Configure a development key

1. Open [Google Cloud Console](https://console.cloud.google.com/). Use the project selector to create a project or select an existing development project. Link a billing account to that project from **Billing**. Google requires billing even though its current global and India price lists show unlimited usage for the native **Maps SDK** 2D SKU used here. Other SKUs, including Dynamic Maps and Dynamic Street View, have separate pricing. See [SDK usage and billing](https://developers.google.com/maps/documentation/android-sdk/usage-and-billing), [global prices](https://developers.google.com/maps/billing-and-pricing/pricing) and [India prices](https://developers.google.com/maps/billing-and-pricing/pricing-india).
2. Open **APIs & Services → Library** in that project, search for **Maps SDK for Android** and select **Enable**. Phase 5A requires this API only. See [SDK setup](https://developers.google.com/maps/documentation/android-sdk/get-api-key).
3. In normal Windows PowerShell, use the Android Studio JDK or the configured project JDK. From the repository root, run the commands below. In the report, find the `debug` variant and copy its **SHA1**. Use the fingerprint from the machine that signs the APK installed on your emulator or phone. When installing a differently signed APK, its signing certificate needs its own matching Android restriction. See [Android signing fingerprints](https://developers.google.com/android/guides/client-auth).

   ```powershell
   Set-Location D:\BlindCurve\android
   .\gradlew.bat :app:signingReport
   ```

4. Open **APIs & Services → Credentials → Create credentials → API key**. Edit the new key. Under **Application restrictions**, select **Android apps** and add package `com.blindcurve.app` with the debug SHA-1 from the report. Under **API restrictions**, select **Restrict key** and choose **Maps SDK for Android**. Save. The APK carries the client key, so Google Cloud restrictions protect its scope. For any later authorized release, use `BC_MAPS_RELEASE_API_KEY` with the fingerprint of the certificate that signs the installed release APK. Debug and release read different configuration names. See [Google Maps key security](https://developers.google.com/maps/api-security-best-practices).
5. Create or edit `D:\BlindCurve\android\secrets.properties`, which Git ignores, and add the following line. Replace the placeholder with your restricted key, without quotes. Alternatively, set the `BC_MAPS_API_KEY` environment variable before launching Gradle. If present, the environment variable takes precedence, even when blank. Rebuild and reinstall the debug APK to apply changes. Avoid sharing the file, environment value, built APK or its merged manifest.

   ```properties
   BC_MAPS_API_KEY=PASTE_KEY_HERE
   ```

6. In **Billing → Budgets & alerts**, create a monthly budget scoped to your development project, choose an amount and configure email thresholds such as 50%, 90% and 100%. An alerts-only budget sends notifications and spending can continue after a threshold. In **Google Maps Platform → Quotas**, inspect the quotas that are adjustable for the SDK. Native mobile map usage is unlimited. Street View has separate adjustable quota controls and Phase 5A makes no Street View requests. See [budget setup](https://docs.cloud.google.com/billing/docs/how-to/budgets) and [SDK quotas](https://developers.google.com/maps/documentation/android-sdk/usage-and-billing#adjust_quota).

## Automated verification

From the repository root in normal Windows PowerShell, with Docker Linux and the emulator running, use:

```powershell
.\test-all.ps1 -Phase5A -DeviceSerial emulator-5554 -RequireDevice
```

The suite includes the Phase 4C registration, MQTT and resilience regressions plus the Android map-state tests. The tests use synthetic presentation inputs and need no real key. An emulator test checks that the packaged manifest and renderer gate agree without printing the key. To exercise the no-key build even with a local key file, set `$env:BC_MAPS_API_KEY = 'BLINDCURVE_MAPS_DISABLED'` in that shell. Remove the override afterward with `Remove-Item Env:BC_MAPS_API_KEY` before rebuilding the keyed APK. Android dependency downloads still require access to the configured Gradle repositories when the artifacts are absent.

Maps Compose 6.9.0 publishes Kotlin 2.2.10 and a Compose BOM older than the app's existing 2025.12.00 BOM. Its Maps KTX dependency 5.2.0 brings in Maps SDK 19.2.0, which supports native light and dark styling. The project retains AGP 9.2.0, built-in Kotlin, the Java 17 source target, the Gradle JDK 25 toolchain and SDK 37/36/26 (compile/target/min). See [Maps Compose metadata](https://central.sonatype.com/artifact/com.google.maps.android/maps-compose/6.9.0), [Maps KTX metadata](https://central.sonatype.com/artifact/com.google.maps.android/maps-ktx/5.2.0) and [Maps SDK release notes](https://developers.google.com/maps/documentation/android-sdk/release-notes). The consolidated APK build and lint are the integration gate.

## Interactive rendering verification

The operator confirmed real Google tiles and attribution in the Android emulator with local key configuration and active Cloud billing. The interaction, location, lifecycle, failure and isolation checks below remain open unless recorded separately.

Use a Play services emulator image or a compatible handset while stationary. Record the build variant, device and result for each check. Keep API keys and precise coordinates out of shared screenshots and logs.

| Check | Expected behavior |
| --- | --- |
| No-key APK | Home shows the map-unavailable message. Guest mode, account actions, trip controls and the debug synthetic demonstration remain reachable. |
| Valid restricted key and internet | Read the Home disclosure and select **Open Google Maps**. Google tiles and attribution appear. Pan and pinch inside the map. Scroll Home outside it. Switch device light/dark mode and confirm the basemap follows. Navigate away and back and background/resume Home. |
| Current location | While stationary and outside a trip, select **Show my location** and then **Recenter** after a fresh fix. Confirm the point and circle when accuracy exists. Pan away and confirm new fixes leave the camera alone. Recenter again, then stop diagnostics or let the fix expire and verify the marker clears and the camera returns to the overview. Start a trip and verify the map cannot be panned, zoomed or recentered. |
| Degraded location | Check denied, blocked, approximate, disabled and lost/stale fixes. The marker and recenter action require a usable fix at the current permission level. Approximate fixes use a wider view when reported uncertainty is larger. |
| Offline and unavailable tiles | Disconnect the internet during an active trip. Expect an honest map-unavailable message and continued trip status. Reconnect to retry. Separately test a misconfigured debug key while stationary and outside a trip and verify a timed fallback and **Retry map**. Continue to observe the live unknown state and queued reports. |
| Synthetic isolation | While the renderer is unavailable, run the signed debug demonstration. The map is paused, the fixture cannot appear as a live map location, and the demonstration remains stoppable. |

The SDK supplies a callback when a viewport finishes rendering. Phadi Maps bounds the initial wait to 15 seconds in the resumed UI and retries on demand or when validated connectivity returns. The SDK provides no continuous per-tile health signal after the initial viewport loads. Online partial tile failures after panning may still be visible in the map itself. Phadi Maps manages no offline tile cache. Google receives SDK traffic for map views, and a recentered viewport can reveal the area viewed. The SDK My Location layer stays off. Phadi Maps does not send fixes to its backend or MQTT as part of mapping, and camera targets are kept in app memory. See [map load callback](https://developers.google.com/android/reference/com/google/android/gms/maps/GoogleMap.OnMapLoadedCallback) and [SDK data disclosure](https://developers.google.com/maps/documentation/android-sdk/play-data-disclosure).

For the H9 renderer isolation check, use the same stationary emulator, location trace, backend configuration, downloaded hazard state and connected network for two runs. In one run open a functioning keyed map before starting the trip. For the second, leave the map unopened or use a separate disabled-key debug build and confirm the fallback. Compare the GPS/trip transitions, the live advisory panel and its expiry/unknown behavior. This paired check can exercise unknown coverage with the current live data. A paired eligible offline-warning comparison still requires independently verified input that is eligible under D18. The signed synthetic demo provides separate offline advisory evidence with the map disabled by design.
