# Requirements

These are planning requirements. The [Phase 0 specification](designs/phase-0/SPEC.md) defines provisional numerical gates, the synthetic scenarios and the measurement denominators. Evidence is pending.

| ID | Observable behavior | Planned verification |
| --- | --- | --- |
| R1 | With usable local geometry and device observations, the Android client can identify a candidate blind bend while offline. | Replay a known bend with cellular, P2P and map rendering unavailable. Compare with a straight-road control. |
| R2 | A specific potential oncoming conflict requires credible evidence of another participant on a compatible path. Missing peer data leaves oncoming traffic unknown. | Compare opposing, same-direction, adjacent-switchback and absent-peer trajectories against ground truth. |
| R3 | Delayed, duplicated or out-of-order telemetry cannot revive an expired conflict. | Replay a reconnect backlog and the same observation over both MQTT and P2P. Include clock disagreement. |
| R4 | The device can distinguish unavailable inputs or coverage from a detected conflict. Audio advisories have a defined lifetime and repeat policy. | Exercise missing geometry, permission loss, stale positions and interrupted audio. Define the cue policy before evaluating it. |
| R5 | The planned network path uses MQTT 5.0 over TLS with Mosquitto. A P2P experiment must declare its peer trust and data lifetime rules. | Review identity, authorization and retention boundaries. Test acceptance and rejection of synthetic observations. |
| R6 | Benchmarks can be reproduced against independent ground truth. | Record input provenance, seed, configuration, environment, labels and per-scenario results. |
