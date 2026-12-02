# Application-first direction review

2 December 2026. A focused coordinator review covered the changed [architecture](../ARCHITECTURE.md), [requirements](../REQUIREMENTS.md) and [roadmap](../ROADMAP.md) against the [Phase 0 design](phase-0/SPEC.md) and its [review findings](phase-0/goldfish_review_report.md). This was a single design review. Independent verification and safety approval remain open.

| Review finding | Disposition and evidence required |
| --- | --- |
| Adding mapping and route previews can accidentally gate local warnings or seed the warning geometry with provider content. | Architecture isolates the data paths. Phase 2D requires valid-approach and straight-road controls under disabled renderer and routing. Phase 2B/2C require applicable Google terms and service-boundary verification. |
| A moderator status or nearby pin could be mistaken for a validated road hazard, particularly on adjacent switchbacks. | Reports and published geometry are separate records. Phase 3B/3C require lone-report, insufficient-geometry and adjacent-branch rejection cases. |
| A reporting control could encourage a moving driver to interact, especially when stopped briefly in traffic. | Block pin/edit/submit entry points for moving or uncertain driver use. Passenger is explicit self-attestation. Safe stationary policy and interaction testing remain Phase 3C work. |
| A disconnected device can retain a withdrawn hazard or stale participant cue. | Separate bundle validity and withdrawals from the peer freshness deadline. Recheck at cue onset. Test offline expiry, reconnection withdrawal, expired authorization and queued cue cancellation. |
| An internet status label could imply that live vehicle detection is active. | The product requirements and Phase 2A UI separate internet connectivity from live detection. Later acceptance checks online-without-peer, admitted peer and expiry. |
| Porting the simulator predictor could use its own outputs as truth. | Keep independent ground-truth labels and retain Phase 0 negative controls and frozen denominators for shared Python/Kotlin fixtures. |

No change to the Phase 0 encounter mathematics or numerical gates was accepted in this review. Proposed controls still require implementation evidence.
