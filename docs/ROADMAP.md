# Roadmap

The operator's 2 December 2026 assignment calls architecture and feasibility **Phase 0**. Environment setup is a completed prerequisite. The earlier roadmap called setup Phase 0 and specification Phase 1; this table preserves that crosswalk for historical records.

| Current phase | Earlier roadmap | Deliverable | Exit evidence and authorization |
| --- | --- | --- | --- |
| Prerequisite, environment setup | 0 | Six role definitions, limited concurrency, persistent Elephant and fresh Goldfish dispatch | Setup verification recorded in [progress](PROGRESS.md). |
| 0, architecture and feasibility | 1, specification | Technical specification, specialist research and four independent review assignments | [Final design and handoff](HANDOFF.md) submitted. Design acceptance is separate from an instruction to start development. |
| 1, offline simulation | 2 | One synthetic bend and two scripted vehicles, causal estimator, simulated transports, independent oracle | Freeze the experiment, replay analytical fixtures and report all held-out outcomes, including misses. |
| 2, local Android prototype | 3 | Kotlin foreground location, offline geometry, local prediction and audio | Desktop/device replay parity, permission and lifecycle failures, audio onset and energy evidence. |
| 3, connected bench | 4 | Two enrolled devices, Mosquitto and Spring Boot, followed by an isolated optional P2P experiment | Prove scope and freshness handling. Measure warm, reconnect and no-contact outcomes and incremental energy. |
| 4, evaluation | 5 | Independent QA, stratified performance and residual hazard review | Decide whether evidence warrants a separately scoped next experiment. |

Phases 1–4 are proposals. No implementation, benchmark, deployment, participant data collection or road trial has been authorized by the Phase 0 assignment.

## Phase 1 milestone boundaries

| Milestone | Approved scope when separately started | Evidence to checkpoint before stopping |
| --- | --- | --- |
| 1A | Python project initialization and one synthetic road geometry | Reproducible environment; endpoints, units, monotone station, both approach arms, closed zone and version/digest checked. |
| 1B | Two-vehicle motion simulation | Independent analytic truth for approach, pass, acceleration, braking and stop; continuity and zero-speed clamps verified in both directions. |
| 1C | Deterministic encounter prediction | Causal clean-input baseline, direction, exact in-zone meeting, outside/endpoint and stationary controls agree with independent labels. |
| 1D | Visualization and warning events | Local states, actual and suppressed onsets, expiry, retreat and rearming are observable; disabling visualization preserves predictor decisions. |
| 1E | GPS uncertainty and network impairment | Bounded matching and endpoint speed, clock/age rules, authenticated synthetic admissions, blackout, burst delay and duplicate traces replay identically. |
| 1F | Advanced prediction, benchmarks and independent verification | Compare the frozen baseline against justified alternatives on paired traces. Independent QA checks labeling, denominators, timing, safety invariants and all failed gates. |

Update progress and handoff, checkpoint the evidence and stop at each boundary. Review significant changes to the mathematical, security or safety contract before accepting them.
