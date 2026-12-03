# Preliminary safety analysis

BlindCurve is an experimental advisory concept. A device can observe only the inputs available to it. Silence, missing coverage or a lack of participating peers must never be presented as clearance to proceed.

| ID | Scenario and potential harm | Proposed control | Evidence required |
| --- | --- | --- | --- |
| H1 | A vehicle has no transmitter or its update expires. A driver could infer an empty road. | Distinguish unknown peer coverage from a confirmed observation. Exclude clear-road cues. | Replay a blind bend with no peer, then with a peer that drops out. Review cue wording. |
| H2 | Nearby road segments on a hairpin produce a wrong match and a misleading warning. | Represent ambiguity and use direction and uncertainty before attributing a conflict. | Evaluate labeled adjacent-road and opposite-direction pairs. |
| H3 | A reconnect, duplicate or clock jump makes an old position appear current. | Evaluate observation age, order and identity consistently across transports. | Replay delayed, repeated and clock-skewed observations. |
| H4 | Untrusted or misrouted telemetry creates a false alert or exposes a location. | Define identity, topic authorization, validation and retention per trust boundary. | Review a synthetic sender/receiver access matrix and rejected inputs. |
| H5 | Missing geometry, service suspension or permission loss interrupts detection. | Define a degraded state and bound the lifetime of active advisories. | Simulate each loss during an active advisory. |
| H6 | Repeated audio distracts a driver or a muted device masks an advisory. | Specify cue priority, repetition and audio-unavailable behavior. | Exercise overlapping, interrupted and muted cues in controlled evaluation. |
| H7 | A community pin, duplicate or wrong-branch report creates a misleading warning. | Require independent geometry, approach evidence and moderated verification. Keep report records out of the predictor. | Check a lone report, adjacent switchbacks and a verified point without geometry. |
| H8 | Pin placement or form interaction distracts a driver. | Guard all interactive report paths for safely parked or passenger use. Treat passenger confirmation as self-attested. | Check moving, uncertain and briefly stopped driver cases, passenger flow and direct entry. |
| H9 | A stale downloaded package or renderer dependency interrupts or misdirects local advisories. | Validate provenance and version; expire an unusable snapshot and process withdrawals on reconnection. Keep rendering and route-service data outside the warning path. | Check unknown coverage, corrupt replacement, offline expiry, withdrawal and map failure with otherwise identical inputs. |
| H10 | A simulated bend is mistaken for a live hazard. | The debug fixture and simulated fixes have their own source and session. Live loading accepts only the independent data type and missing live data displays hazards unknown. | Check debug demo and live trip separately, then confirm the release artifact has no demo asset or entry point. |
| H11 | Delayed audio or a background transition plays a warning after its evidence expires. | Check the acquisition deadline at playback submission and run a 100 ms watchdog. Cancel on expiry, GPS loss, focus loss and trip end. Playback respects media mute, ringer mode and Do Not Disturb. | Exercise silence and recovery, stale samples, focus interruption, backgrounding and trip/demonstration stop on device. Mixer latency and OS suspension remain unmeasured. |
| H12 | The compact-match gate rejects real device fixes or a biased fix matches the wrong arm. | Keep competing roads and arms ambiguous when plausible, show uncertain states, and keep all thresholds experimental. | Compare independently labeled traces across accuracy and bias strata before any live-road evaluation. |

Some controls have implementation and deterministic test coverage. No field validation, risk acceptance or safety approval has been recorded.

Phase 3B adds separate review and publication evidence, synthetic exclusion, regional validity and online invalidations for H7, H9 and H10. A proximity candidate cannot prove branch identity or visibility. An empty snapshot indicates unknown coverage. Real-road directional evidence and Phase 3C expiry and invalidation tests remain necessary.

Phase 4A adds synthetic controls for H1, H3, H4 and H10. Broker authentication and topic ownership guard disclosure. Signed counterpart scope, versioned geometry, monotonic order and conservative acquisition age guard admission. The Android debug bench discards peer payloads and has no device location publisher. Real-road matching coverage under D18, calibrated physical clocks, a handset bench, and professionally controlled road evidence remain outstanding. The transport bench establishes no oncoming alert behavior.

The [review ledger](designs/phase-0/goldfish_review_report.md) adds required cases for understated terminal speed, same-slab false meetings, stopped participants, full suspension, muted cues, expired authority and cross-transport chronology. The [handoff](HANDOFF.md) records residual limitations and verification boundaries.
