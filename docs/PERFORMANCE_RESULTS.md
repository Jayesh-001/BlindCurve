# Performance results

No benchmarks have run. The [Phase 0 specification](designs/phase-0/SPEC.md) defines the proposed baselines, numerical gates and denominators. This record contains no measured results.

| Measure | Proposed unit and denominator | Required breakdown |
| --- | --- | --- |
| Conflict recall | Detected labeled conflict encounters / all labeled conflict encounters | Geometry, GPS noise and peer availability |
| False advisories | False conflict episodes / hour of labeled nonconflict driving | Same-direction, nearby road and no-peer cases |
| Warning lead time | Seconds between first valid cue and ground-truth conflict reference time | Distribution for detected encounters, with missed encounters reported separately |
| Observation age at use | Milliseconds from observation to prediction under a documented clock model | MQTT, P2P and reconnect, including discarded observations |
| Local prediction cost | Milliseconds per update, including median and p95 | Device, sample rate and scenario |

For each future run record the date, code revision, dataset and geometry versions, seed, device or simulation environment, scenario counts, clock assumptions, expected labels and raw evidence location. Define the encounter window, conflict reference event and alert episode before comparison.
