# Phase 4B signed-peer and audio review

The earlier review stopped at its usage limit before delivering findings. A fresh focused reviewer inspected signed admission, the synthetic service branch, media submission and trip cancellation. The original predictor review was reused.

| Severity | Finding | Correction and verification |
| --- | --- | --- |
| Major | Platform Ed25519 could be absent and silently prevent verification. | Check the runtime provider in Settings and before trip reservation. Require the first packaged signature to verify before the run proceeds. A new instrumentation test exercises the actual provider on a capable Android emulator. Operator execution is pending. |
| Major | A submitted native start could outlive eligibility. The UI-facing cue previously treated submission as playback and cancellation relied on asynchronously updated `isPlaying`. | Distinguish submission from observed progress, recheck against current monotonic evidence after policy calls just before `MediaPlayer.start()`, and release submitted or playing synthetic clips on loss of eligibility. The service bounds the next wake-up by the cue deadline. Standalone JUnit exercises withdrawal at submission, pending expiry and deduplication. Speaker onset remains unmeasured. |

The service reserves one trip slot, exits before live GPS, broker and hazard startup, and keeps the Phase 4A live-path boundary. The current synthetic clock mapping is local to the signed fixture.
