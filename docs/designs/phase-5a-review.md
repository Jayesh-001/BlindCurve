# Phase 5A focused review

One independent fresh-context Goldfish completed a static review and confirmed all requested reads. The [setup and acceptance guide](../PHASE-5A-MAPS.md) was reviewed at lines 1–50 and now spans lines 1–58. The review covered configuration, dependency fit, lifecycle, offline independence, UI, privacy and the advisory boundary.

| Severity | Finding | Disposition |
| --- | --- | --- |
| Major | Home lacked notice of viewport disclosure, and a recentered camera could keep a previous location in view after loss. | Show the disclosure before opening the map. Keep the camera in memory and return a recentered view to the overview when a fix becomes unusable. The device checklist covers this transition. |
| Major | Pan, zoom and recenter were available while a trip owned location. | Existing map views are read-only during trip ownership. The user can operate map controls outside a trip. The synthetic session disposes the map. |
| Major | Checking connectivity loss and unchanged trip state did not exercise the H9 renderer-only comparison. | Added a fixed-input renderer-ready versus renderer-unavailable check. Operator execution is pending. Eligible live offline-warning comparison requires independently verified D18 inputs. |
| Major | The presentation choices and their trade-offs were missing from the guide. | Recorded the reasons for the app-provided marker, explicit recenter, bounded timeout and renderer isolation. |
| Nit | Debug and release originally shared one key setting. | Configured separate key inputs and added a manifest-versus-renderer-gate instrumentation check without printing the key. |

Seven map-state tests passed using standalone Kotlin/JUnit. The Android instrumentation configuration check, APK build and lint, and keyed rendering checklist await the operator runner. The static review supplies no device rendering or field evidence.
