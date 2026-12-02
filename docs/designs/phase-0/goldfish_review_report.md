# Phase 0 independent review and resolution

The reviewers read the frozen [revision A](REVIEWED-SPEC.md), lines 1-171, and the requirements and source register. Safety and security also received the hazard register. The recorded checkpoint is `b2e52ef`. This ledger preserves findings from distinct fresh-context threads, with duplicate observations attributed to both reviewers. Dispositions refer to the [final specification](SPEC.md). Verification cases remain unexecuted.

| Reviewer, severity, revision A lines | Finding and consequence | Resolution and verification |
| --- | --- | --- |
| Geometry, Blocker; safety, Major. 62, 66-70 | A 10 to 14 m/s acceleration over 2 s produces a 12 m/s average. Treating it as terminal speed can exclude truth or reject a correct sensor fix. | Bound endpoint speed from both acceleration limits before sensor fusion. Check both travel signs and braking, including a true meeting near the bound. |
| Geometry, Major. 68-70 | A at 119.2 m and B at 120.2 m approaching at 10 m/s cross outside the zone. Both sweeps touch 120 m in one slab. | Require a common continuous time. Check the outside crossing and an exact endpoint meeting. |
| Geometry, Major. 60-62, 72 | At 8 m/s with 5 m station uncertainty either a 0.8 s or 2 s baseline is allowed. Direction can depend on implementer choice. | Define history selection, reachable-set intersection, stop criteria and reset. Check identical state transitions on replay. |
| Geometry, architecture and safety, Major / corroborating coverage observation. 60-62, 133-147, 165-166 | Centered straight-arm interval width is 4*r68+6 m. The 24 m limit excludes cold fixes above 4.5 m. A change in the nominal mix can change the acceptance result. | Freeze the trial mix, exposure and scoring. Publish all-truth results by radius, speed and initialization, with explicit boundary cases. |
| Geometry and architecture, Major. 23, 32-34, 139-145, 164 | Identical but erroneous offline/online states can pass. A specific cue may legitimately supersede generic audio. | Compare local state transitions independently of presentation. Require a positive bend approach and a straight-only negative control, plus prior-peer expiry during an outage. |
| Architecture, Major. 30, 99-110, 147, 167 | A delivered-only p95 and undefined physical trigger can hide missed deadlines. | Freeze the trigger before delivery. Score all eligible triggers including missing onsets and report the conditional p95 separately. Test sample boundaries, isolated loss and blackout. |
| Architecture, Major. 40-54, 135-137, 155, 169 | Arbitrary discovery and common-outage timings can manufacture a hybrid benefit. | Share a contact schedule across variants and report no-contact, late-contact and incremental timely encounters. |
| Safety, Major. 32, 62, 72, 80 | A stopped vehicle has unknown sign. A sign-first gate suppresses its occupancy or a stopped ego's local context. | Give confirmed stationary status explicit precedence. Check inside, outside, stale, restart and stationary ego. |
| Safety, Major. 30-34, 79, 82, 126, 165 | A suspended evaluator cannot clear an old display or queued sound on a watchdog tick. | Carry a presentation deadline. Test frozen evaluator with advancing renderer clock and fully suspended resume. Record the physical OS limitation. |
| Safety, Major. 32-34, 127, 147 | A traversal latch consumed by an early or muted cue can silence a later genuine encounter; retreat before entry has no reset. | Separate visual eligibility, audible onset and episode state. Test muted/canceled onset, false then genuine episode and retreat/reapproach. |

The geometry, architecture and safety reports were recovered from their completed native thread returns. Their assessments were not rerun.

### Security review

The interrupted security dispatch had no recoverable report. One fresh, read-only security reviewer completed the missing assignment using the installed design critic and feature specification standard. It read the full frozen target, requirements, hazards and source register. It returned three Major findings, with no Blocker or Nit.

| Severity and revision A lines | Evidence and consequence | Resolution and required negative control |
| --- | --- | --- |
| Major. 38, 48-52, 90-97, 114 | A signed origin and topic ACL alone do not establish that the frame came from the expected other participant. A former peer might receive station data during discovery. | Bind counterpart, topic or authenticated channel, signed origin, scope and epoch. Require a confidential direct channel before disclosure. Verify self-origin on peer topic, wrong scope and unprotected direct channel. |
| Major. 25, 30-32, 90-97, 114-116 | Sample TTL can outlive session, credential or clock calibration. A cached cue or queued send can cross the cutoff. | Enforce the earliest applicable deadline at admission, send, decision and onset. Test a still-fresh sample across each cutoff, with only timers and queued work. |
| Major. 90-97, 125, 145 | A higher sequence can carry an older capture tick and revive motion after a newer unknown. | Require advancement of both sequence and original acquisition tick in the active mapping and boot. Test higher-sequence stale chronology, equal ticks, mapping resets and transport reordering. |

**Disposition.** All listed findings were accepted for design repair. The coordinator applied geometry and endpoint-speed fixes in sections 7-8, state and lifetime fixes in sections 4 and 9-10, contact and timing fixes in sections 6 and 11, and scoring/holdout fixes in sections 14 and 16 of revision B. Security repairs appear in section 10. No finding was contested or severity downgraded. This closes the design defects at the document level. There is no independent re-review of revision B, benchmark evidence or claim of review-loop convergence.
