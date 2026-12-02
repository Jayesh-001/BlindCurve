# BlindCurve Phase 0 technical specification

Revision A • Independent review target • 2 December 2026. All numerical values below are proposed fixture parameters, budgets or decision gates. No experiment has run. The scope is one synthetic blind turn, two simulated vehicles and an advisory evaluated from vehicle A. Distances are horizontal centerline metres and times are seconds unless marked otherwise.

## 1. Requirements and meaning of a warning

An active device with usable local geometry and motion can advise of a mapped blind bend ahead. A separate advisory, “Possible oncoming vehicle in bend,” requires fresh authorized evidence and a predicted meeting inside the designated zone. It means participants might pass at the same longitudinal station. Lane occupancy, collision probability, braking instructions and clearance to proceed are outside this observable. A stopped participant has a distinct cue. The display always carries “Other traffic unknown.” Silence has no clearance meaning. R1–R6 in the project requirements govern this design.

Local evaluation must survive loss of the broker, both wireless paths and map tiles. Reject stale traffic, preserve ambiguity on closely spaced arms, bound repeated cues, and report missed detections even when a receiver degraded as designed. All event labels are independent of delivery. The simulator uses no external service.

## 2. Minimum viable prototype and fixture

Future implementation starts with a standalone Python process, a synthetic geometry bundle, two scripted point vehicles, noisy fix and virtual message streams, an event log and a scorer. Only one directional ego is scored per run. A is the receiver, B the peer. Scoring B separately would require a separately declared experiment. Socket servers, phones, a map SDK, ML training and live driving are outside this MVP.

Nominal geometry in local east/north metres: line from (−120,0) to (0,0), rightward-facing semicircle centered at (0,30) via (30,30) to (0,60), then line to (−120,60). Station increases from 0 to 240+30π. The restricted zone Z is the closed arc station interval [120,120+30π]. Both tangents are legitimate arms of the same road. A fixture-defined opaque inside obstruction labels the zone for both directions. Curvature alone cannot establish restricted sight. Generate truth analytically and distribute only a polyline tessellated at ≤1 m spacing with the reference station at every vertex, geometry version, digest, route/zone IDs, direction flags, horizontal units and declared map-error allowance. Independent stack/overpass geometry is deferred. Narrow-arm stress changes the radius of this single bend as an ablation and regenerates its geometry/version.

## 3. System architecture and boundaries

| Component | Inputs → outputs | Unavailability |
| --- | --- | --- |
| Local geometry + own observation adapter | Versioned centerline, fix times and uncertainty → plausible station and motion | Mark local input unavailable and expire specific cues. |
| Optional transport adapters | Simulated or authenticated observations → one bounded validation/ordering gate | Age existing evidence from acquisition. Losing contact cannot create evidence. |
| Local predictor and cue controller | Matched states + time → bend, occupied or possible-oncoming event and reason codes | Re-evaluate on timer, input invalidation and lifecycle changes. |
| Python evaluator | Independent truth + recorded cues → encounter labels, timing, misses, exposure | Fail the run for missing manifest/labels. Never feed truth into predictor. |
| Future Android, Mosquitto and Spring Boot | Kotlin device owns decisions. Broker forwards scoped messages. Spring Boot issues test sessions and scope bindings outside the hot path. | Existing authorized bench sessions last only until expiry. |
| Google Maps | Read-only inspection of emitted decisions and independent geometry | Disabling the renderer changes no predictor input or output. |

## 4. Local processing and cue lifetime

During a user-initiated session, a later Kotlin location foreground service captures fixes, preserves acquisition elapsed time, validates permission, freshness and map digest, and updates a bounded motion history. Run on fix, peer arrival and a 100 ms watchdog. Recheck evidence immediately before emitting any cue. The simulator implements these as timestamped events. Audio latency begins at the decision and ends at actual onset in a later bench test. An event-log cue is the simulated equivalent.

Evaluate local capability, bend context and peer evidence as separate state fields. Without a unique usable own match/direction show “Location or route uncertain” and keep other traffic unknown. With a reliable approach show “Blind bend ahead” if the next zone entry is within 80 m along the signed route, or “In blind bend” inside Z. With usable approach/inside and specific evidence, prioritize possible oncoming, then observed stopped vehicle, then generic bend. Losing peer validity cancels the peer advisory on the next watchdog tick; expiry cannot trigger a fresh generic audio cue. Suppress delayed/queued audio after invalidation. Record muted or interrupted audio separately from the visual decision. No all-clear cue or audible downgrade.

One generic entry cue and one cue per specific type per traversal, only on rising eligibility. Generic cannot mask a specific escalation. Re-arm after ego has exited and is confidently ≥30 m outside Z moving away; reversing before exit stays in the same traversal. Restart clears pending audio and requires new own motion and peer evidence. A degraded/unknown display persists while inputs are unavailable.

## 5. Connected architecture

For later bench work both enrolled clients connect to Mosquitto using MQTT 5 over authenticated TLS with hostname verification and unique client credentials. Use an opaque test-session prefix, with one subtopic per enrolled origin. A publishes only to A's topic and subscribes only to B's topic, and vice versa. Deny wildcards, unauthenticated access, out-of-session topics and retained telemetry. Spring Boot provisions this two-member scope. A relay, if later introduced, must preserve signed origin and timestamp. No HTTP call, map or remote scorer in the decision path.

QoS 0 for replaceable telemetry; compare QoS 1 with matching subscription QoS on the same trace. Acknowledgements are hop-local, duplicates possible. TCP loss can hold all later frames on that connection. Latest-only unsent slot per publisher, bounded inflight/socket buffers, discard on disconnect, no application/offline spool, Clean Start, Session Expiry 0, RETAIN false. Use Message Expiry Interval 1 s as a broker hygiene setting, with an independent receiver age gate. A partially delivered frame can still arrive late. On rejoin send a newly acquired fix and discard pending sends. Compare warm, reconnect, and cold-start separately. See [E4–E6](SOURCES.md).

Experiment with 5 Hz near/inside Z and 1 Hz outside, a fresh-fix send on motion change, at most 5 Hz total and at most one packet per new fix. Adapt on 80 m entry/110 m exit hysteresis. Never manufacture a new acquisition time for a repeated fix. Compare against fixed 1 and 5 Hz. Measure lead and energy together, plus bytes, radio duty and thermal/lifecycle status. A slow source naturally yields gaps in peer coverage.

## 6. Experimental direct communication

| Candidate | Benefit to test | Cost or failure to model |
| --- | --- | --- |
| Nearby Connections | Offline authenticated pair, encrypted byte exchange, radio choice handled by SDK. First handset candidate. | Discovery/acceptance, Play services dependency, SDK diagnostics and cold setup. Pre-enroll while stationary. |
| BLE | Short burst discovery and small payloads | Scan duty, payload limits, authentication, connection time and background restrictions. Never broadcast position in advertisements. |
| Wi-Fi Direct | Direct IP link with control over payload | Group negotiation, permissions, radio coexistence and energy. Wi-Fi link establishment alone does not identify an authorized participant. |
| MQTT only / local only | Connected and offline comparison baselines | Internet outage removes broker evidence. Local bend remains available. |
| MQTT + direct | First fresh authorized copy can extend coverage | Shared origin, deduplication, correlated outages and energy. No guaranteed NLOS distance. |

Record time from eligibility to discovery, authentication and first usable fix. Treat no contact before the event as a missed opportunity. Compare cold and already-established links. Model a complete RF shadow at the apex, late exit from shadow and both paths unavailable. Any later real-radio tests use stationary consenting test devices first. [E7–E10](SOURCES.md)

## 7. GNSS and offline matching

For fix p and each nondegenerate edge from a to b, compute u=clamp(((p−a)·(b−a))/||b−a||²,0,1), cross-track residual ||p−(a+u(b−a))|| and station s=S_a+u(S_b−S_a). Normalize forward course against local tangent for either travel sign. Compute road-relative distance |s₂−s₁| only on the same versioned route. A chord between arms can be much shorter.

Fixture engineering allowances: horizontal reported radius r68 from 1 to 8 m nominally, effective position allowance e=2r68+1 m map allowance+2 m lateral placement. The multiplier is a tunable hypothesis with no formal confidence guarantee. Keep every portion of the polyline inside the fix disk of radius e; interpolate the resulting station endpoints and union touching intervals. This also allows adjacent edges of a legitimate smooth bend to merge. Reject empty matches or >1 disjoint station interval after applying causal continuity. Reject intervals wider than 24 m. At cold start evaluate all candidates. Given an earlier feasible set, retain current stations reachable within 25 m/s times elapsed fix time plus prior/current station uncertainty. A gap >2 s resets continuity. Long-lived multipath can still yield a confident wrong match. [E1–E3](SOURCES.md)

Direction needs two distinct fixes spanning 0.8–2.0 s. For earlier interval I₀=[l₀,h₀] and current I₁=[l₁,h₁], displacement D=[l₁−h₀,h₁−l₀]. Establish + if min(D)>0.5 m, − if max(D)<−0.5 m; else direction unresolved. Use magnitude speed interval from D/Δt intersect [0,25] after orienting D; a reliable speed observation can narrow bounds after accounting for acceleration across the window. A reliable fresh course can reject incompatible direction (nominal 60° tolerance), never substitute for station progress. Define stopped separately by successive stationary speed measurements and current compact interior match. Treat a direction flip, incompatible speed, poor quality or impossible jump as an immediate invalidation; require new motion evidence. No filtering with future fixes.

## 8. Mathematical risk prediction

Treat acquisition-time station interval I and speed interval [uₗ,uₕ] as hypotheses. At the common decision instant each observation has a plausible age τ∈[τₗ,τₕ]. Work in the oriented coordinate q=d·s with d=+1 or −1; reorder bounds after reflection. Define lower distance L(x)=∫₀ˣ max(0,uₗ−b t)dt and upper U(x)=∫₀ˣ min(vcap,uₕ+a t)dt. Propose a=2 m/s², b=5 m/s², vcap=25 m/s, H=6 s. They represent a synthetic operating envelope. Stopping before reaching the zone is allowed. Movement after a sign reversal requires a new hypothesis.

At future time t, Q(t)=[q_low+L(τₗ+t),q_high+U(τₕ+t)]; reflect back to station and intersect with mapped domain to obtain S(t). The curve occupancy set is T={t∈[0,H]: S(t)∩Z≠∅}. Nominal constant-speed meeting is a diagnostic. For definite approaching order at decision time, require max S_plus(0) < min S_minus(0). Permit a possible-oncoming advisory only for opposite signed credible tracks on the same route and version when there exists a common t with S_A(t)∩S_B(t)∩Z≠∅. A shared occupancy time alone does not imply a meeting in the zone.

Use 0.1 s time slabs over the horizon. Construct each swept station interval conservatively from its outward endpoints over a slab. A shared station in a common slab is an approximation to the simultaneous predicate; the skew is bounded by one slab, and false alerts are measured at slab/zone boundaries. Confidence is a gate on the underlying evidence. No probabilistic collision score is claimed. Compare a causal constant-speed point baseline to the envelope on the same accepted samples. Defer online HMM, per-candidate Kalman or multi-model particle filtering until a held-out comparison materially improves recall/false alerts without unacceptable unknown time, cost or lag.

If B supplies fresh stationary evidence (two speed estimates over ≥0.8 s with speed upper bound ≤0.5 m/s and compact station set wholly in Z), and moving ego's reachable set can meet B's current station within H, issue “Stopped vehicle reported in bend.” A stationary observation expires normally. A stopped ego receives the local in-bend context only. On restart/reversal, return to unknown until directional or stopped criteria hold anew. This cue is scored separately from oncoming.

## 9. Degradation and recovery

| Lost or ambiguous input | Immediate result on next decision/watchdog | Recovery |
| --- | --- | --- |
| Broker, peer radio, or both | Existing observation valid only to its own deadline. Retain local bend capability. | New valid sample from either permitted path. |
| Wrong geometry, impossible match, missing permission or stale ego | Invalidate specific state and local location-dependent advice. Show degraded cause. | Valid bundle and fresh unambiguous own history. |
| Peer too old, incompatible branch, clock bound lost or unknown sign | Local bend advice with peer status unknown. | New credible motion/stationary evidence. |
| Peer is absent or unequipped | No evidence of that road user. Count actual missed encounter if truth positive. | New authenticated observation only. |
| Renderer or audio fails | Core still emits decision records. Muted/failed onset recorded. | Display state restored from current evidence, no replay of queued cues. |

## 10. Telemetry, ordering and clock contract

Simulation wire analogue and later authenticated message, one fix per logical observation. Use a small versioned JSON object for bench inspection; reject unknown major versions, malformed, oversize (>2 KiB), nonfinite and out-of-range values before admission. Origin produces the motion state with the same causal matcher. Peer receives its interval and quality, never an oracle label.

| Group | Required fields and meaning |
| --- | --- |
| Envelope | version, test scope, issuer-bound sender pseudonym, random authorized session_epoch, strictly increasing uint sequence, geometry digest, route ID. Use (scope,sender,epoch,seq) across both transports. |
| Time | observation tick in sender monotonic ms, mapped acquisition time interval via trusted session clock mapping/version, per-origin mapping uncertainty, fix timestamp provenance. Local receipt tick stamped by adapter. |
| Motion | station_lo_m, station_hi_m, direction (+/−/unknown), motion quality (moving/stopped/unknown), speed_lo_mps, speed_hi_mps, quality/ambiguity flags. Disjoint matches carry unknown only. |
| Provenance | Origin authentication bound to all bytes/fields including scope and expiry. Later bench uses provisioned test keys and standard authenticated envelopes across transports. Simulation injects verified/invalid fixtures at the trust boundary. |

For receiver now [rₗ,rₕ] and sample acquisition [sₗ,sₕ] in the same calibrated timebase, Amax=rₕ−sₗ, Amin=max(0,rₗ−sₕ). Reject definitely future sₗ>rₕ, unbounded mapping, or Amax>1.0 s. Recompute age at use including time since arrival. Sender-reported time or MQTT receipt alone cannot bound age. Simulation supplies per-origin offsets/errors; physical clocks require an authenticated calibration with measured round-trip and drift allowance, expiry and reset detection before eligibility. Suspend on clock jump or reboot. The local clock within one boot handles watchdog expiry.

Authenticate, validate version/scope/geometry/time/ranges and plausible motion, then compare with high-water sequence for the only authorized current epoch. Ignore duplicate/older sequence across all paths; neither can refresh a deadline. Unknown/new epoch requires explicit re-enrollment; retire old keys/epochs. Newly authorized sessions flush histories. If the receiver restarts without replay state, require a new shared test session before accepting evidence. Maintain latest state per enrolled origin, no unbounded queue. A newer authenticated unknown-quality observation supersedes the last valid motion state. Log reject reason counts separately.

## 11. Experimental latency budget

| Stage | Nominal synthetic allocation | Timestamp pair |
| --- | ---: | --- |
| Physical change to next usable sample | 200 ms at 5 Hz | change → acquisition |
| Capture, matching, scheduling and encoding at origin | 40 ms | acquisition → release |
| Uplink / broker / downlink | 100 / 20 / 100 ms | release → receipt |
| Receiver validation, local evaluation, watchdog/scheduling | 120 ms | receipt → decision |
| Cue delivery/onset | 100 ms | decision → simulated onset |
| End-to-end warm-path budget | 580 ms | change → onset |

This sum is an allocation, not an estimated percentile. Candidate warm p95 change-to-onset gate ≤600 ms on already tracked, eligible nominal trials. Count non-deliveries separately and in encounter recall. Characterize sample-to-use age independently (≤1 s upper age at every use), p50/p95/p99 per path with sample counts, cold-start time, reacquisition warm-up, missed deadlines and event-to-first-cue lead. Vary 1 Hz sensing, delay bursts of seconds and full outage. Warm onset budgets do not cover cold discovery, direction initialization or actual audio hardware. An assumed 3 s lead is a comparison threshold with no driver response claim.

## 12. Security and privacy

Enroll only two authorized test identities in a time-limited scope. Provision keys out-of-band while stationary; use TLS broker authentication, client authentication, least-privilege ACLs plus origin binding on both transports. Verify session, signature, timestamp and monotonic progression before accepting. Authenticate a direct peer before disclosing station. No public discovery location, coordinates in topics, analytics payloads, raw persistent phone traces or production identity infrastructure in MVP. Rate-limit per authenticated origin, bound parser size, queue length and concurrent senders. Prioritize local timers even under malformed traffic.

The recipient and permitted broker can infer route and time from station. A pseudonym does not remove linkability. Keep latest motion in volatile memory only to expiry, epoch high-water until session termination. Default logs contain aggregate reasons and timing buckets. Reproducible traces in this phase's plan are synthetic. Later retention changes, SDK diagnostics, consent, key storage/revocation and replay persistence require separate approval before any personal telemetry collection. A compromised enrolled handset can fabricate plausible fresh motion. No independent physical verification is assumed.

## 13. Failure modes

| Failure → consequence | Control | Required fault injection |
| --- | --- | --- |
| Shadowed/unequipped peer → missed meeting | Unknown coverage and local bend cue | Positive truth with zero deliveries. |
| GNSS bias on neighboring arm → wrong direction/cue | Feasible station intervals, continuity, direction gates | Persistent bias larger than declared uncertainty; report confidently wrong matches. |
| Sudden stop or reversal → stale signed trajectory | Stop-aware dynamics, invalidate contradicting evidence, stop cue | Brake before entry, stop inside, reverse near apex. |
| Delay, QoS duplicate, reboot or clock skew → revived cue | Bound age at use, epoch/sequence, monotonic expiry | Same observation via both paths; cold receiver and retired epoch. |
| Geometry drift, missing map or sensor suspension → unavailable location | Digest binding and degraded state | Timer-only expiry during service loss, then clean restart. |
| Excessive cues, mute or wide reachability → distraction/miss | Cue priority, traversal latch, validity gate | Flapping threshold, audio backlog, simultaneous cues. |
| Exposure, forged report, flooding → privacy loss or false cue | Scoped keys, ACLs, validation/rate limits | Wrong scope/origin, duplicate high sequence and overload fixtures. |
| Energy saving → late first sample/contact | Bound active sampling and compare cadence | Fixed vs adaptive duty on identical trips, screen off on bench later. |

## 14. Testing and benchmarking plan

Define truth from scripted continuous station trajectories with piecewise constant acceleration and zero-speed clamps. A separate oracle solves the first approaching opposite-sign centerline crossing inside closed Z (including endpoints); for a stop, separately label the first ego passage of a stationary B inside Z. No lane-level conflict interpretation. Store hand-derived meeting and non-meeting cases, then run noiseless, degraded and no-evidence pairs. The predictor reads only geometry, noisy observations and deliveries up to now.

The runner uses Python, NumPy, a deterministic event queue and CSV/JSON fixtures. Independent seeded streams per car/sensor and network leg produce white EN error, correlated bias, jumps, fix loss, signed clock drift, one-way delays, burst loss and duplicates. Simulated TCP head-of-line delays hold later frames until recovery; drop unsent superseded samples. Compare MQTT-like versus direct-like virtual paths, including correlated outages. These are impairment models, not measurements of specific radios or brokers.

Prerecord geometry/label hashes, truth scripts, manifest with all units, scenario class, seed tree, PRNG and package versions, event ordering, sample/sender cadence and all input/output traces. Break equal times by state invalidation, capture, delivery, evaluation and cue in that order with deterministic origin/seq tie breaks. Tune on development traces, then freeze decision parameters and hold out seeds and motion/bias scenarios. Match variants on the same replay and causal cutoff. Static examples should expose zone endpoints, exact TTL and late arrival without any random noise.

| Pair/control | What must be visible |
| --- | --- |
| Opposed in-zone meeting with fresh updates vs same truth with blackout | Timely specific vs unknown/miss; truth count identical. |
| Both occupy Z yet meet outside; same-direction opposite compass headings; moving apart | No timely oncoming event in truth. Track erroneous cues. |
| Stopped inside vs outside; sudden braking vs uninterrupted transit | Separate stationary label and generic fallback. |
| Arm ambiguity, persistent bias and narrowed hairpin vs clean trace | Wrong-confident matches, fraction unknown and lost lead. |
| Duplicate, reorder, stale queue, fresh after outage, forged, scope mismatch, clock reset | Invalid observations never revive state; count each reject and cue. |

For each positive ego approach with event time t*, count TP if first qualifying oncoming cue onset lies in [t*−H,t*); otherwise FN. Late/extraneous onsets and repeats recorded separately. For negative approaches count any oncoming episode as a false-positive approach. Report recall, false-positive approaches/negative approaches, false episodes/hour of negative exposure, missing/late counts, coverage seconds by reason, conditional lead t*−onset with misses alongside, and lead≥3 s/all truth positives. Separate stopped-event confusion. Report per stratum and both conditional-on-valid-evidence and all-encounter rates. Report interval estimates by independent seeded approach; two ego views or individual fixes are not independent trials.

## 15. Development plan and relative effort

| Future work, separately authorized | Estimated engineering effort for one engineer | Exit evidence |
| --- | --- | --- |
| Phase 1, Python simulation only | 2–4 engineer-weeks | Independent analytic fixtures, reproducible replay, held-out results and failures. |
| Phase 2, Kotlin offline parity and local UI/audio | 3–5 engineer-weeks | Matched desktop/handset event traces, lifecycle, mute and battery measurements. |
| Phase 3, two-device broker and isolated P2P bench | 3–6 engineer-weeks | Scope isolation, clock bound, cold/warm latency, energy and incremental hybrid coverage. |
| Phase 4, evaluation and residual hazard review | 2–4 engineer-weeks | Stratified performance, independent QA and decision on whether further validation is warranted. |

Estimates assume two provisionable Android test devices, a single fixture, no new radio hardware and no road trials. They exclude approvals, procurement and field validation. Geometry collection, real-road sight labels, NLOS coverage and human-factors evidence require separate proposals.

## 16. Proposed acceptance criteria and approval boundary

| Gate | Proposed decision rule |
| --- | --- |
| Offline independence | Replay fixed inputs with broker/P2P/renderer disabled. Local bend events identical; no specific oncoming cue on an approach without valid peer evidence. |
| Deterministic correctness | All hand-labeled cases meet expected state/cue and replay hash on the pinned environment. In invariant suite zero stale/duplicate/rejected-origin specific onsets, zero clearance outputs. Expiry of displayed evidence within 100 ms after cutoff. |
| Nominal synthetic discrimination | Freeze at least 100 independent positive and 100 negative approaches on holdout. Proposed point gates recall ≥90%, false-positive approaches ≤5%, lead ≥3 s on ≥80% of all nominal positives. Always show 95% intervals and stratum counts. |
| Timing | Warm nominal p95 change-to-onset ≤600 ms as defined in §11, actual observation-age upper bound ≤1 s at every decision. Report number unresolved or missing. |
| Degraded cases | Publish all-event results under stress including outage misses, false episodes, unknown time and uncertainty coverage. No recall target in zero-contact runs. Invariants still apply. |
| Deferred feasibility | On a named device later measure predictor p95 ≤20 ms/update as a candidate budget, current/energy per hour vs matched local-only and fixed-frequency controls, cold setup and actual cue onset. No extrapolation from virtual time. |

Approval requested for the encounter/stop semantics, proposed synthetic gates and sequence of future work. All default thresholds are experimental. Phase 0 delivers the design and review evidence for a human decision. Phase 1 requires a separate start instruction.
