# Performance results

The [Phase 0 specification](designs/phase-0/SPEC.md) defines the proposed baselines, numerical gates and denominators. The Phase 4C experiment below measures a single deterministic synthetic trace.

| Measure | Proposed unit and denominator | Required breakdown |
| --- | --- | --- |
| Conflict recall | Detected labeled conflict encounters / all labeled conflict encounters | Geometry, GPS noise and peer availability |
| False advisories | False conflict episodes / hour of labeled nonconflict driving | Same-direction, nearby road and no-peer cases |
| Warning lead time | Seconds between first valid cue and ground-truth conflict reference time | Distribution for detected encounters, with missed encounters reported separately |
| Observation age at use | Milliseconds from observation to prediction under a documented clock model | MQTT, P2P and reconnect, including discarded observations |
| Local prediction cost | Milliseconds per update, including median and p95 | Device, sample rate and scenario |

For each future run record the date, code revision, dataset and geometry versions, seed, device or simulation environment, scenario counts, clock assumptions, expected labels and raw evidence location. Define the encounter window, conflict reference event and alert episode before comparison.

## Phase 4C seed 41

Run `python -m simulation.resilience_bench --seed 41` with the signed bench dependencies. This Windows host run used the Phase 1 two-vehicle motion fixture, 100 ms base delay, 50 ms jitter, 10% independent loss/duplicate/reorder draws, a 2,800–3,700 ms outage, 1 m reported accuracy and 10% missing GPS draws. Separate seed streams drive each vehicle and sender clock. The capture-to-eligibility metric counts peer-arrival-triggered rising edges after admission. p95 and p99 use nearest-rank percentiles. This is one trace, not the Phase 0 recall holdout.

| Operation or simulated event | Unit | n | Median | p95 | p99 | Max |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Local JSON body serialization | µs | 82 | 19.6 | 28.1 | 36.5 | 36.5 |
| Local serialize and sign | µs | 82 | 68.1 | 94.5 | 257.1 | 257.1 |
| Local standalone envelope and body decode | µs | 82 | 20.35 | 30.9 | 45.8 | 45.8 |
| Local standalone Ed25519 verification | µs | 82 | 101.3 | 108.8 | 119.1 | 119.1 |
| Local decode, verify and admit | µs | 77 | 158.1 | 200.6 | 246.9 | 246.9 |
| Local track lookup and prediction | µs | 339 | 86.3 | 232.5 | 274.2 | 498.0 |
| Simulated delivery | ms | 36 | 107.5 | 380 | 424 | 424 |
| Simulated capture to eligibility | ms | 2 | 79 | 102 | 102 | 102 |
| Simulated recovery to first admission | ms | 1 | 174 | 174 | 174 | 174 |
| Simulated recovery to usable track | ms | 1 | 1322 | 1322 | 1322 | 1322 |
| Simulated expiry until observed by watchdog | ms | 1 | 8 | 8 | 8 | 8 |

The replay logged 31 accepted and five rejected peer deliveries. Of 261 watchdog ticks, 130 were eligible and 131 unknown. Road digest lookup was hoisted out of the prediction timing loop. Local wall timings vary by run. The new disposable broker measurements emit publish-to-admission observations and restart-to-two-authorized-subscriptions timing in the operator run. Phase 4C has no measured Docker latency, emulator timing, handset timing, playback submission timing or actual audible onset.
