# BlindCurve operator handoff

**2 December 2026. Phase 1B complete.** Two vehicles now move independently on the Phase 1A hairpin. Phase 1C awaits approval.

Read the [final specification](designs/phase-0/SPEC.md), [review dispositions](designs/phase-0/goldfish_review_report.md) and [Phase 1 milestone table](ROADMAP.md). The original [review target](designs/phase-0/REVIEWED-SPEC.md), [specialist research](designs/phase-0/SPECIALISTS.md) and [source register](designs/phase-0/SOURCES.md) remain available at checkpoint `b2e52ef`. Reuse them when relevant.

## Phase 0 acceptance

- All four independent assignments returned findings on revision A. Revision B corrects terminal speed after acceleration/braking, requires a simultaneous in-zone meeting, and defines stopped-vehicle priority, presentation expiry and repeat cues.
- The receiver binds observation origin to counterpart and transport, checks original acquisition chronology, and enforces the earliest evidence/authorization/clock cutoff. The same privacy boundary applies before sending station data.
- The offline control, fixed holdout mix, common impairment traces and warm timing denominator distinguish local capability from delivery and audio outcomes. The acceptance gates are specified. Their outcomes remain unmeasured.
- Revision B and its review dispositions at `f7371b1` satisfied the design gate for the operator's conditional Phase 1A authorization. Future safety and performance verification remain open.

## Phase 1A checkpoint

- Use `simulation.geometry.synthetic_hairpin()`. The fixture has 337 ordered coordinates, reference length 334.2477796076938 m, and a closed zone from 120 m to 214.2477796076938 m. Route ID is `synthetic-hairpin`, geometry version is `1`, and this run's digest is `cd50f357618f77eeb3d10c074e2450a94c7968cdfc7b266144ea59aded6bedfb`.
- Ten analytic and validation tests passed in the isolated Python 3.13.9 environment. Matplotlib generated a verified PNG. Setup and run commands are in the [simulation guide](../simulation/README.md). The locally sourced NumPy build emitted an MKL initialization warning during rendering. The render and image integrity check succeeded.
- The geometry uses a planar centerline and a labeled blind interval. Reference stations follow the analytic arc, while interpolation follows nearby polyline chords. The fixture provides no real sight-distance, terrain or lane model.

## Phase 1B checkpoint

- Load the [sample scenario](../simulation/scenarios/two_vehicles.json) with `load_scenario`. Construct `MotionSimulation` with the road and the loaded scenario. Query `truth_at(t)` for continuous reference states and use `observations()` for sampled states with east/north coordinates.
- Pytest passed 23 cases. The animation command in the [simulation guide](../simulation/README.md) generated an 81-frame demo. The Python environment is unchanged from Phase 1A.
- Motion follows each vehicle's fixed direction and piecewise constant acceleration. Braking stops at zero. A later positive acceleration can restart travel in the same direction. A route endpoint is absorbing. Observations are exact samples of the synthetic truth at this milestone.
- Once Phase 1C is approved, use the continuous trajectory as the reference for independent encounter labels. Keep truth outside predictor inputs, and use the acceptance boundary in the [roadmap](ROADMAP.md).

## Remaining limitations and evidence gates

| Boundary | What remains to establish |
| --- | --- |
| Mathematical model | Acceleration limits, GNSS allowance and causal motion signs are synthetic assumptions. Unseen reversals, bias and overlapping arms can produce misses or confidently wrong tracks. The 24 m width gate can reject even a centered cold-start fix above 4.5 m reported radius. Publish the resulting misses and unknown time. |
| Simulation | A longitudinal meeting is an encounter proxy. Lane conflict, actual visibility, grade, independent stacked roads, unequipped vehicles and human reaction cannot be validated by this fixture. Missing evidence remains unknown. |
| Security and radio | The simulator exercises trust inputs and time-boundary behavior. Real credential provisioning/revocation, confidential peer channels, drift bounds, replay handling across restart, SDK disclosure and end-to-end deadlines require two-device evidence. An enrolled sender can report plausible false positions. |
| Device and driver | Mountain NLOS contact, first authenticated observation, background service survival, mute/OS suspension, actual audio latency, energy and usefulness to a driver remain unverified. A frozen OS cannot guarantee a repaint deadline. No personal telemetry collection or field trial is authorized. |
| Performance | Nominal point gates: recall ≥90%, false-positive approaches ≤5%, ≥3 s lead for ≥80% of all nominal positives, warm all-trigger p95 ≤600 ms. Count missed onsets and unknown outcomes. At every specific use, upper observation age ≤1 s. All invariant cases must pass, including zero unauthorized disclosures, stale specific cues and clearance outputs. |

There is no unresolved design Blocker in the ledger. The corrective text has undergone coordinator review only. Safety acceptance and measured performance require independent verification on future implementation evidence.
