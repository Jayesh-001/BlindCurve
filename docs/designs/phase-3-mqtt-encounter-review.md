# Phase 3 synthetic MQTT encounter review

Two opted-in debug participants replay the existing fixture's opposing roles in bounded shared-clock slots. Each device submits only its own successfully published synthetic track and its exact authorized, accepted counterpart track to the existing predictor. A brief link break retains the cached observation only until its existing deadline. The separate warning loop updates expiry and uses the existing synthetic audio onset controller. Revocation, trip end, account switch and consent withdrawal clear eligibility. D18 and all live GPS, manual map and backend inference paths remain separate.


## Goldfish dispositions

- Preserve a separate interrupted-link snapshot with original own and peer acquisition bounds. Discard link history without resetting replay watermarks. The first accepted new-link sample drops the old snapshot, and one new packet cannot requalify a movement track.
- Treat an observed broker revocation as terminal even when the same transport tick throws an I/O error. Clear warning eligibility before disconnect cleanup.
- Evaluate the existing fixture motion from its second-capture anchor at the actual common-clock slot time. The positions on each side therefore move consistently at the fixture's 10 m/s through slot jitter.
- Preserve the existing 800–2000 ms station-history window for deriving speed, with only the newest admitted station propagated. Older history was admitted while fresh, never independently renews eligibility and is cleared on reconnect or a gap beyond the existing bound. Both propagated tracks and the warning require the original one-second cutoff. Requiring both derivative samples to remain fresh would cut off the existing track estimator and its 800–2000 ms admissible baseline.
- Keep one audio onset per enrollment because all slots replay the same encounter. Re-arming per slot would repeat that cue. The existing audio controller tests verify that clearing and a later eligible result do not restart playback.
