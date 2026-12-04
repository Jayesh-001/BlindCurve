# Phase 6A Android UI review

Review Home map allocation and attribution, destination and route control access, speed and warning presentation, and blind-curve input and confirmation. Check layout for compact height, large text and both themes. Check preservation of single GPS ownership, permission gating, camera and route behavior, explicit map consent, coordinate provenance and signed synthetic warning expiry. Phase 4 and Phase 5 physical acceptance remain open.

## Focused Goldfish findings and resolution

| Severity | Finding | Resolution and evidence |
| --- | --- | --- |
| Major | Offline cached-marker selection granted online map access on reconnect. | Separate choices now gate the cached renderer and live Google Maps. Added a regression to HomeMapStateTest. |
| Major | A warning could appear above the visible scroll offset of a compact controls panel. | The warning is above the scrollable panel in its own surface. On-emulator checks at large text size and in both themes remain open. |
| Major | A warning could outlive its trip or account during runtime cleanup. | Home and Settings scope the runtime view to the current tracking trip and account lease. Added a regression for the deadline, trip stop, account switch, synthetic isolation and cleared runtime state. |

Static review confirmed that marking uses the trip's eligible fix when the trip owns location, bounds idle GPS acquisition and keeps map-derived coordinates ineligible for storage. The compact display, map attribution and real UI lifecycle still require the emulator checks in the handoff.
