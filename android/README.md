# BlindCurve Android

Phase 2A is the native Kotlin/Compose foundation for `com.blindcurve.app`. It includes Home, Destination search, Report a hazard and Settings, a location permission flow, trip-preview controls and an Android internet status indicator. The interface remains usable without Google credentials. Live vehicle detection is displayed as unavailable.

Phase 2B will add real GPS after approval. Google Maps integration is postponed.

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

The operator verified the debug build, Gradle unit tests and lint (0 errors, 9 warnings) with Gradle 9.4.1 and bundled JDK 25.0.3. On a OnePlus CPH2767 running Android 16, the operator verified installation and launch, Home, Settings, precise location permission and display of both status indicators. The rest of the manual checklist is pending. See [progress](../docs/PROGRESS.md) for agent-executed checks and [handoff](../docs/HANDOFF.md) for lint details and Phase 2B follow-ups.

[Android hardware-device setup](https://developer.android.com/studio/run/device) · [AGP 9.2 compatibility](https://developer.android.com/build/releases/agp-9-2-0-release-notes) · [Gradle Java compatibility](https://docs.gradle.org/current/userguide/compatibility.html)
