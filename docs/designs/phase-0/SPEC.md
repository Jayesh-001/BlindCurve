# BlindCurve Phase 0 technical specification

Revision B, 2 December 2026. Final Phase 0 design submitted for acceptance. All numbers are fixture parameters, budgets or experimental gates. One synthetic blind turn, two simulated vehicles, one scored ego (A). Distances are horizontal centerline metres and times are seconds unless marked otherwise. [Review dispositions](goldfish_review_report.md) and [milestone boundaries](../../ROADMAP.md).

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

Treat own acquisition age above 1 s, missing permission or an invalid local clock as unavailable. During a user-initiated session, a later Kotlin location foreground service captures fixes, preserves acquisition elapsed time, validates permission, freshness and map digest, and updates a bounded motion history. Run on fix, peer arrival and a 100 ms watchdog. Recheck evidence immediately before emitting any cue. The simulator implements these as timestamped events. Audio latency begins at the decision and ends at actual onset in a later bench test. An event-log cue is the simulated equivalent.

Evaluate local position, travel direction and peer evidence separately. A unique compact own station interval wholly inside closed Z yields “In blind bend” even when stopped or direction is unknown. Outside Z, “Blind bend ahead” requires a confirmed direction toward entry and the whole interval within 80 m along that direction. A straddling interval yields uncertain boundary context. Without a usable match show “Location or route uncertain.” Always display “Other traffic unknown.” A moving ego on an eligible approach or inside Z may receive a specific cue. Test a confirmed stopped B before requiring peer direction. Prioritize possible oncoming, then reported stopped vehicle, then generic bend. Expiry or downgrade never sounds an all-clear or a generic reminder.

The presentation controller receives a deadline on its own monotonic clock, bounded by both fixes, authority and calibration (§10). Expire the visual state and cancel pending audio on invalidation or deadline. Check again at draw, audio dispatch and simulated onset. During an active, independently scheduled presentation loop clear within 100 ms of cutoff; specific onset is forbidden after cutoff. Freeze the evaluator alone and test the advancing presentation clock. If the whole app/OS is frozen it cannot guarantee repaint or cancel already audible sound. Use no persistent specific notification or scheduled sound outside the active presentation session. Invalidate before the first frame/audio on resume, record suspension as unavailable time, and require fresh evidence.

Keep visual decisions continuous. A generic audio cue can sound once on entry to a traversal. Re-arm it after confirmed retreat or exit when the entire station interval is at least 30 m from Z and moving away, including turn-away before entry. A specific episode starts on rising eligibility and ends immediately on invalidation. Only actual onset consumes the episode cue. On unmute or canceled playback, consider a new onset only if still eligible. Rate-limit the same specific type to one actual onset per 2 s, then allow a new still-valid episode; release the delayed attempt if eligibility lapses. Log every suppressed, expired, canceled and actual cue separately. Restart discards all pending cues and histories. Test early false eligibility, sustained mute, a later genuine re-entry and near-threshold flapping.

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

Record time from eligibility to discovery, authentication and first usable fix. Treat no contact before the event as a missed opportunity. Compare cold and already-established links. Model a complete RF shadow at the apex, late exit from shadow and both paths unavailable. Any later real-radio tests use stationary consenting test devices first. [E7–E10](SOURCES.md) For a common example trace set a truth event at 10 s. Replay broker-only, direct-only, local-only and hybrid with the identical source observations: broker outage [4,12] s; direct contact opens at 4 s, 10.5 s or never, in separate cases. Cold discovery takes 1 s and authenticated setup a further 1 s in this fixture; warm setup takes zero. Use 50 ms direct delivery after authentication. Include a shared blackout over [0,12] s. These are synthetic schedules. Save discovery, setup, first fresh fix and timely cue counts, including all failures, and report the paired difference against each single path.

## 7. GNSS and offline matching

For fix p and each nondegenerate edge from a to b, compute u=clamp(((p−a)·(b−a))/||b−a||²,0,1), cross-track residual ||p−(a+u(b−a))|| and station s=S_a+u(S_b−S_a). Normalize forward course against local tangent for either travel sign. Compute road-relative distance |s₂−s₁| only on the same versioned route. A chord between arms can be much shorter.

Effective fix-disk radius e=2*r68+1 m map allowance+2 m lateral placement. This empirical multiplier has no guaranteed coverage. Intersect the disk with every edge, interpolate station endpoints, and union touching intervals. At cold start use this set directly. Otherwise intersect it with the previous feasible set expanded in both directions by 25 m/s times the acquisition gap; the input sets already contain position uncertainty. Empty set or acquisition gap >2 s clears history and requires reacquisition. Retain distinct surviving components for continuity only. A usable match requires one component of width ≤24 m; otherwise clear motion history and report ambiguous. On a centered straight, radius 4.5 m is the inclusive cold-start limit. Test 4.49, 4.50, 4.51 and 8 m; report rejected time and misses. Long-lived bias can still select a wrong arm. [E1–E3](SOURCES.md)

Use the oldest unique fix in the uninterrupted current history acquired 0.8–2.0 s before this fix; discard duplicate acquisition ticks. For earlier [l0,h0] and current [l1,h1], D=[l1−h0,h1−l0]. Direction is + if min(D)>0.5 m, − if max(D)<−0.5 m, otherwise unknown. Orient D with the confirmed sign, reorder endpoints, and divide by elapsed time Δ to obtain mean-speed bounds [mL,mU]. For motion without reversal and acceleration in [−b,a], endpoint speed lies in **[max(0,mL−bΔ/2), min(vcap,mU+aΔ/2)]**: a past velocity differs from terminal velocity by at most the acceleration limit times its lag, whose mean is Δ/2. Intersect with a valid same-acquisition speed interval if provided. Empty intersection invalidates motion. A 10→14 m/s acceleration across 2 s must admit 14 m/s; verify braking and both travel signs with independent truth. Stop or sign reversal clears the moving baseline. A confirmed flip is treated as reacquisition, preserving only the current fix. Unobserved reversals remain a limitation.

For the synthetic baseline a valid speed interval is finite, ordered, acquisition-aligned, quality-marked and within [0,25] m/s. Course is optional: use only when the speed lower bound exceeds 2 m/s and reported course uncertainty is ≤15°. Reject a direction only if its course differs by more than 60° from every compatible oriented tangent. Missing course supplies no veto. Stationary requires the current fix and the oldest qualifying prior fix plus all intervening fixes to have valid speed upper bounds ≤0.5 m/s and overlapping station intervals with a nonempty common intersection. Use unique intervals of width ≤24 m throughout. Stationary can have unknown sign. Any inconsistent fresh sample invalidates the affected status.

## 8. Mathematical risk prediction

Treat acquisition-time station interval I and speed interval [uₗ,uₕ] as hypotheses. At the common decision instant each observation has a plausible age τ∈[τₗ,τₕ]. Work in the oriented coordinate q=d·s with d=+1 or −1; reorder bounds after reflection. Define lower distance L(x)=∫₀ˣ max(0,uₗ−b t)dt and upper U(x)=∫₀ˣ min(vcap,uₕ+a t)dt. Propose a=2 m/s², b=5 m/s², vcap=25 m/s, H=6 s. They represent a synthetic operating envelope. Stopping before reaching the zone is allowed. Movement after a sign reversal requires a new hypothesis.

At future time t, Q(t)=[q_low+L(τₗ+t),q_high+U(τₕ+t)]; reflect back to station and intersect with mapped domain to obtain S(t). The curve occupancy set is T={t∈[0,H]: S(t)∩Z≠∅}. Nominal constant-speed meeting is a diagnostic. For definite approaching order at decision time, require max S_plus(0) < min S_minus(0). Permit a possible-oncoming advisory only for opposite signed credible tracks on the same route and version when there exists a common t with S_A(t)∩S_B(t)∩Z≠∅. A shared occupancy time alone does not imply a meeting in the zone.

The common-time predicate is operative. A 0.1 s swept slab may cheaply reject candidates but cannot accept one. In each surviving period of piecewise quadratic motion, test whether all three lower endpoints (A, B, Z) are ≤ all three upper endpoints at the same time. Split at stop/speed-cap times for each age extreme and at real roots of the pairwise lower-minus-upper polynomials. Include 0, H, the breakpoints and one midpoint of each open interval. Clip Z to the route domain. A passing point is a witness; a shared station at different times is insufficient. Treat numerical indeterminacy as unknown and count it. Check A=119.2+10t and B=120.2−10t: the constant-speed crossing at 119.7 m is outside Z. With the specified bounds neither vehicle can occupy the entry together in that first slab. Also check an exact endpoint meeting. Compare causal constant-speed baseline against the envelope on identical inputs. Defer online HMM, per-branch Kalman and multi-model filters until held-out data justify their cost and delay.

A fresh confirmed stationary B whose entire current interval lies in Z can trigger “Stopped vehicle reported in bend” if a moving eligible ego can reach that interval within H. This is the last reported stationary position. Movement or expiry can invalidate it immediately. A stopped ego inside Z retains the local context only. Check unknown-sign B inside vs outside, moving B after a stop, own stop and restart. Score stationary passage separately from a moving oncoming encounter.

## 9. Degradation and recovery

| Lost or ambiguous input | Immediate result on next decision/watchdog | Recovery |
| --- | --- | --- |
| Broker, peer radio, or both | Existing observation valid only to its own deadline. Retain local bend capability. | New valid sample from either permitted path. |
| Wrong geometry, impossible match, missing permission or stale ego | Invalidate specific state and local location-dependent advice. Show degraded cause. | Valid bundle and fresh unambiguous own history. |
| Peer too old, incompatible branch, clock bound lost, or neither confirmed moving nor stopped | Local bend advice with peer status unknown. | New eligible peer evidence. |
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

At enrollment bind exactly A and B, each origin key, boot, active epoch, mapping version, authorization window and allowed counterpart. For A→B, A may send only on its authorized sender topic via the authenticated broker or a confidential direct channel authenticated to B. B accepts only a signed origin A, received on A's exact topic or a confidential direct channel authenticated as A, in the active A/B scope. Mirror for B→A. Reject self-origin, mismatched channel/topic, nonmember, insecure transport or retired scope. Gate disclosure before every send, including queued sends on existing links. Public discovery carries no position. A relay would need its own reviewed binding before use.

After authentication and structural, scope, geometry and age checks, require both seq and original capture tick to increase strictly within the current sender boot/epoch, atomically across transports. Duplicate/equal ticks, old capture with higher seq and invalid messages cannot mutate high-water marks, restore state or refresh a deadline. A fresh, authorized, chronologically newer unknown-quality sample supersedes earlier specific evidence. A fresh motion inconsistency withdraws specific eligibility and requires reinitialization. Retain high-water marks until scope retirement. Boot/epoch or calibration replacement invalidates cached evidence; resume only with a newly authorized mapping and fresh capture, preserving replay state for the same boot/epoch. Lost replay state requires a new test session. Recheck authorization and calibrated capture-time age before admission, send, decision and onset. Use the earliest applicable local monotonic cutoff of source TTL, own eligibility, enrollment/session/credentials, and time-mapping validity. At authorization or calibration expiry discard cached peer evidence and queued position sends immediately, even if a connection remains open. Age exactly 1 s is admissible only while all other validity windows are open; authorization/calibration windows exclude their expiry instant. No post-cutoff specific onset. Local bend remains independently eligible.

## 11. Experimental latency budget

| Stage | Nominal synthetic allocation | Timestamp pair |
| --- | ---: | --- |
| Physical change to next usable sample | 200 ms at 5 Hz | change → acquisition |
| Capture, matching, scheduling and encoding at origin | 40 ms | acquisition → release |
| Uplink / broker / downlink | 100 / 20 / 100 ms | release → receipt |
| Receiver validation, local evaluation, watchdog/scheduling | 120 ms | receipt → decision |
| Cue delivery/onset | 100 ms | decision → simulated onset |
| End-to-end warm-path budget | 580 ms | change → onset |

The allocations total 580 ms. Measure a separate warm response cohort using a predeclared truth change: B has been stationary inside Z, then begins a scripted motion regime with an externally observable change in reported motion. Direction acquisition can require multiple fixes, so report this cold-motion case separately. For the gated warm case, both cars already have 2 s of valid signed history, B approaches, and A's true station crosses the signed 80 m approach boundary at t0 with a known in-zone meeting within H. Define membership from truth, pre-trigger inputs and warm connection before examining any post-trigger delivery. Measure first actual oncoming onset at or after t0; count pre-trigger cues separately and no qualifying onset as a deadline miss. Include sample phases just before/after t0, isolated drops and blackout as separate strata. Report fraction with onset within 600 ms over all eligible triggers and conditional onset p50/p95/p99 with counts. For the nominal warm gate use nearest-rank p95 over all eligible trials, assigning missing onsets +infinity. If no eligible triggers, the gate is unevaluated. Stress runs stay visible separately. Also report time to first valid track, capture-to-use age and event lead. The 3 s lead threshold is experimental.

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

One trial is one ego approach over the declared run interval. The first actual specific onset within [t*−H,t*) yields one TP; no such onset yields one FN. Count other early, late or repeat onsets separately. A negative approach with any specific oncoming onset is FP. Count visual false episodes separately per hour of negative exposure from trial start to end. Count each continuous eligibility episode once and publish audible suppression. Report recall, false-positive approaches/negative approaches, conditional leads beside misses, ≥3 s lead/all truth positives, stopped-event confusion, wrong-confident branch and unknown time by reason. Report 95% Wilson intervals for independent trial proportions and paired differences for paired variants; avoid treating a fix or counterfactual replay as a new independent approach.

Freeze the synthetic holdout before tuning. Nominal matrix: radius r68 ∈ {1,3,4.5,8} m × speed v ∈ {9,12} m/s × 15 independent seeds per cell and truth class = 120 positive and 120 negative approaches. Use t in [0,10] s, s_A(t)=c+v(t−7), s_B(t)=c−v(t−7); choose c=120+15π m for positives, alternate c=100 m or 120+30π+20 m for negatives. Seed per-trial sample phase uniformly in [0,0.2) s per car, sample at 5 Hz, add independent 2D zero-mean Gaussian errors (per-axis standard deviation r68/1.51 m), provide acquisition-aligned speed bounds v±0.25 m/s. Use the §11 nominal stage allocations without extra loss; store immutable draws and labels. Pin engine, seed table and files before evaluation. For each class report all eight cells plus the full unweighted aggregate even if the high-radius group makes a target infeasible. 4.49/4.51 m and same-direction/retreat controls are additional deterministic cases. For the separate warm timing fixture start 2 s before t0. Set s_A(t0)=40 m and s_B(t0)=200 m with velocities +20 and −12 m/s. A reaches the 80 m approach boundary at t0, and the cars meet at station 140 m after 5 s. Generate pre-trigger history on the same geometry. Schedule nominal fixes just before and just after t0 in paired variants. Pre-register independent labels, time interval and per-case expected states; two scorers must agree on the same event rows before quoting a gate.

Stress variants use identical truth: add 10 m lateral bias for 3 s, one 20 m jump, 2 s GNSS dropout, 1 Hz sampling, braking at 5 m/s² or acceleration at 2 m/s² with recomputed truth, one 2 s TCP stall, obsolete duplicate and both paths silent. Report these cases separately. Radius and timing choices are experimental inputs, not handset population estimates.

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
| Offline independence | Identical own data must produce identical local state transitions when broker, direct and renderer disappear. A usable approach has a mapped bend cue; a clipped straight approach with Z beyond 80 m has none. Score presentation separately. Verify fresh-to-expired peer during outage and true encounter with two silent links. |
| Deterministic correctness | All hand-labeled cases agree with expected state/cue and replay hash. Zero unauthorized disclosures, stale/duplicate/rejected-origin onsets or clearance outputs. Active presentation expires within 100 ms of cutoff; suspended/resumed presentation must pass §4 lifecycle checks. |
| Nominal synthetic discrimination | Freeze at least 100 independent positive and 100 negative approaches on holdout. Proposed point gates recall ≥90%, false-positive approaches ≤5%, lead ≥3 s on ≥80% of all nominal positives. Always show 95% intervals and stratum counts. |
| Timing | Warm nominal all-trigger p95 change-to-onset ≤600 ms (§11). Age upper bound ≤1 s at every specific decision and onset. Publish delivered-only latency, counts and deadline success over all triggers. |
| Degraded cases | Publish all-event results under stress including outage misses, false episodes, unknown time and uncertainty coverage. No recall target in zero-contact runs. Invariants still apply. |
| Deferred feasibility | On a named device later measure predictor p95 ≤20 ms/update as a candidate budget, current/energy per hour vs matched local-only and fixed-frequency controls, cold setup and actual cue onset. No extrapolation from virtual time. |

The operator provisionally approved the offline-first architecture, road-relative encounter, MQTT 5/TLS, experimental P2P, independent synthetic geometry and experimental targets, subject to critical review resolution. The design corrections and remaining evidence gaps are in the [review ledger](goldfish_review_report.md) and [handoff](../../HANDOFF.md). A separate instruction is required to start Phase 1A.
