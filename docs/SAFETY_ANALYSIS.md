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

All controls are proposals. No field validation, risk acceptance or safety approval has been recorded.

The [review ledger](designs/phase-0/goldfish_review_report.md) adds required cases for understated terminal speed, same-slab false meetings, stopped participants, full suspension, muted cues, expired authority and cross-transport chronology. The [handoff](HANDOFF.md) records residual limitations and verification boundaries.
