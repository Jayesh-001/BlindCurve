# Phadi Maps | Stationary university demonstration

## Recovered verification and review

The interrupted session left the overlay, offline schematic and pin provenance changes in the working tree. Two independent Goldfish findings were recoverable. The first concerned competing camera effects and study lines hidden under the route. The correction gives the route a single deterministic automatic fit, keeps independent study lines visible over the route and provides an explicit study focus. The second concerned retained cache permits after session expiry. The map now checks a current matching owner, permit and deadline without changing snapshot storage or warning admission.

The resumed standalone Kotlin and Compose compilation covered the five changed UI source files against cached app dependencies and previously compiled unchanged app classes. JUnit passed **44 tests** across StudyArea, NavigationPreview, HomeMapState, AccountSession, HazardWire, HazardValidity and ReportPolicy in 0.715 s. The interrupted session ran **19 passing regional Python tests** in 1.96 s. All 72 packaged features matched IDs and geometry in the pinned edition. The asset SHA-256 is `a15ac4063ceae8463243afc757584c5109419158ea17b951cc0dc50178a70e8e`.

Gradle's wrapper lock and project-directory writability checks blocked the normal APK and lint build in the managed runner. Docker Desktop's engine pipe denied access. Normal Gradle, lint, PostGIS and device rendering therefore remain open. The installed or cached earlier APK cannot verify this milestone. No live Google request was made in the resumed session.

## Build and install

Run from `D:\BlindCurve` in normal Windows PowerShell with Docker Desktop running. The command builds the debug APK, runs lint, runs only the relevant Android JVM suites and uses disposable PostGIS for four targeted integration cases. It makes no live Google Routes calls. Preserve the existing restricted debug credentials and use [Phase 5B setup](PHASE-5B-ROUTING.md) for the keyed rehearsal.

```powershell
.\scripts\test-google-demo.ps1
```

After the Android build passes, install the new APK on the stationary emulator or substitute the intended debug device serial. Use USB debugging for a handset.

```powershell
adb devices
adb -s emulator-5554 install -r .\android\app\build\outputs\apk\debug\app-debug.apk
adb -s emulator-5554 reverse tcp:8080 tcp:8080
```

Use the existing local backend from the Phase 5B guide. The ADB reverse connects only the backend path. Google needs a verified internet connection and correctly restricted credentials. Existing backend routes, ownership, moderation and snapshot admission remain the source of truth.

## Minimal rehearsal

1. On the stationary emulator, use a public test fix near Dehradun. Open Google Maps, sign in with a disposable account, search for Mussoorie through Places, and explicitly calculate the route once. Check that the route, distance, ETA and Google attribution appear. Use established location notice and consent.
2. Tap **Show Dehradun-Mussoorie study area**. If the route camera is wider, tap **Study area · OSM**. Point out the teal bend intervals, magenta hairpin candidate and dashed grey withheld sections. The sample summary reads **23 bend candidates, 1 hairpin candidate, 48 withheld sections**. Use **Clear route**, change destination, or choose an existing alternate if available. The study counts and shapes stay fixed. Record completion of this check before making any additional keyed request.
3. Open the existing report flow with the disposable account and verify a recent owner-only draft or report appears as a blue pin when locally available. Switch users and confirm it disappears. An orange marker requires a valid, approved, nonexpired and unwithdrawn published snapshot. Verify expiry and withdrawal using the disposable integration cases and any authorized local snapshot. If none is available, say so and show the Python fixture. Keep synthetic data out of publication.
4. Disable internet after closing the live preview, then return to Home and open the study area. Verify the independent schematic and counts load without Google tiles. Restore connectivity and check that an expired preview does not reopen. The schematic offers study geometry independently of the map renderer. Start the existing synthetic encounter separately if desired. The study layer hides while the trip owns location.

For a reproducible algorithm walkthrough, run the golden synthetic segmentation tests from the project Python environment.

```powershell
python -m pytest .\regional_bends\tests\test_pilot.py -k segmentation_golden -v
```

## Provenance and limits

The asset references edition `92075f283839de009a5cccff2422eb23540a2f70e9146533d19aa463217c0aa7`. The rectangle is west 78.074, south 30.430, east 78.085, north 30.445. It includes the 24 candidate geometries fully inside those bounds and a sample of withheld features. The sample selects the 16 longest contained spans each for sparse vertices and long chords and eight each for chain boundaries and ambiguous branches. Tie-break by chain ID and start station. The original IDs or chain/station references and original coordinates are retained. Full source and licence information are in the [regional dataset edition and results](REGIONAL-PILOT-RESULTS.md).

Counts describe the sample. Withheld and unsampled geometry leave coverage incomplete. Google route geometry supplies the navigation preview. Independent data supplies the study layer, and neither enters D18 eligibility. Location privacy, existing authenticated publication, and synthetic/live isolation govern the demonstration. Road validation and any Google-derived curvature or route matching remain separate approval gates.

## Next phase

After this milestone's verification, request separate authorization for an experimental **P2P stationary two-handset bench**. Start with Nearby Connections point-to-point, explicit discovery and peer consent, authenticated session establishment, and reuse of signed synthetic messages. Validate teardown, withdrawal, duplicate and stale rejection, and operation with internet disabled before considering broader trials. D18, credential scoping, and a separate control for physical road and audio validation remain in force.
