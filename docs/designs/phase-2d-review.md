# Phase 2D independent review

The original Goldfish stopped at a usage limit without findings. One replacement completed a fresh-context, read-only review of `BendMatcher.kt` lines 1–167 at checkpoint `6dc222f`, with the bundled Design Critic persona and feature specification standard. Its reading list covered Phase 0 sections 4 and 7, road geometry, the hazard loader, exporter, warning session, foreground service, audio and warning UI. All supplied files were accessible.

| Severity | Finding | Disposition |
| --- | --- | --- |
| Blocker for live-road acceptance | Normal trips have no independent, verified fixture. The APK digest confirms packaged bytes. A source digest field alone does not independently substantiate provenance. | Open. Keep live trips at hazards unknown and keep the synthetic asset and locations debug-only. The trip observer is exercised with fake fixes and known geometry in an integration test. A controlled test build with independently reviewed source and a straight control is required for a positive live/background device check. |
| Major | A measurable reversal could leave an earlier signed approach eligible. | Check all qualifying recent displacements against the motion sign and reset on a conclusive contradiction. Test the review's 105 m, 125 m, 113 m reversal. |
| Major | A definite stop could leave a pre-stop sample as the direction baseline. | Reset the motion baseline on each definite stop. Test the review's 105 m, 112 m, 118 m trace. |
| Major | Successful playback submission consumed a traversal even if playback was canceled before onset. | Track advancement of the prepared local player's timeline separately from submission. Cancel an unadvanced attempt on invalidation, policy change or the 500 ms attempt deadline. A still-eligible later attempt can retry. Verify actual audible onset timing on device. |

The final implementation uses a 1 s acquisition deadline, and both the app's playback gate and the visual state check it. Mixer timing and OS suspension remain outside deterministic evidence. This review is a source audit. The device and provenance acceptance gates above remain open.
