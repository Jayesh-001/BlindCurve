# Independent specialist research

Three native child threads ran concurrently with fresh conversations. Each read its on-disk project role through the generic native dispatch interface, researched independently and returned findings without editing the repository. These are the Elephant's attributed records of their reports. Source keys refer to [the evidence notes](SOURCES.md).

## geospatial_engineer

Mountain masking, vegetation and multipath can remove fixes or produce persistent offsets. The Android confidence radius and measured course describe estimates. A sideways bias can leave successive residuals small. Use synthetic ENU geometry with an ordered centerline, cumulative station and a separately labeled sight-restricted interval. Consider all plausible projections, movement along the route, reliable course versus tangent and branch continuity. Adjacent arms of the same road can yield two distinct stations. Ambiguity should disable a specific claim. Derive direction from movement in station across time, invalidate it after a stop or reversal. Preserve disjoint hypotheses rather than averaging stations across a switchback. Sources E1–E3.

Bound future station using speed, acceleration, observation age and position error. First intersect each trajectory with the curve zone, then check whether the two station intervals can meet there at a common time in approaching order. A stationary vehicle can occupy the zone without evidence that it is oncoming. The sign-change and stopped cases require separate tests. For zone [0,60] m and positions −20+10t and 100−10t the vehicles meet at 40 m after 6 s. Starting the second at 160 m moves the meeting to 70 m outside the zone. These are analytic checks.

Compare deterministic causal continuity, an online HMM and a per-leg Kalman filter under identical observation histories. Fixed-lag smoothing spends warning time. One Gaussian can erase a competing arm. Multi-hypothesis/particle filters add calibration and runtime. Compare confidently wrong matches, fraction unknown, empirical tube coverage, event recall, false episodes and low-percentile lead across bias/dropout cases. No handset accuracy inferred from survey equipment.

## network_engineer

Keep an offline bend-only control. Add MQTT for enrolled participants, then measure incremental usable encounters from a direct link. QoS 0 suits superseding observations. Compare negotiated QoS 1 and duplicates on identical traces. Both remain subject to TCP head-of-line blocking. A PUBACK acknowledges a hop. Whole-second broker expiry cannot expire an already delivered observation at the receiver. Use latest-only queues, independent expiry timers, a shared identifier across transports and explicit boot/session handling. Diagnose delay from sample capture, including clock uncertainty, to actual cue. Sources E1, E4–E6.

Scoped mutual authentication and ACLs limit who can subscribe or publish. Authenticate and validate before replay-state mutation. Preserve original sample time and identity across routing. Two monotonic clocks cannot be subtracted without calibration. Direct links need enrollment, discovery and authentication before disclosing position. Nearby, BLE and Wi-Fi Direct all have setup and energy costs. NLOS contact may begin after the encounter or never occur. Scoped identifiers and road-relative positions remain linkable. Sources E7–E10.

Measure warm transport and cold first authenticated contact separately. Include failed contacts, stale rejects, correlated path outages, actual sample cadence and device-specific battery cost. Compare control, MQTT only, direct only and hybrid on common disturbances. No transfer of urban radio-model results to smartphone mountain range.

## simulation_engineer

Use one synthetic 180-degree bend with 120 m approaches and 30 m radius as nominal geometry. Two cars follow independently defined piecewise kinematic scripts. Keep analytic truth, timestamps and labels inaccessible to the predictor. A longitudinal meeting in the restricted interval is an oncoming encounter surrogate. Separate lanes may suffice for safe passing. Co-occupancy without a meeting supplies a valuable negative control. Source E12.

Keep both vehicles physically present for a paired fresh-peer versus blackout experiment. The blackout remains a positive truth encounter and a missed specific warning even when the receiver correctly reports unknown. Use the same two-car fixture for negatives with no in-zone encounter. Use separate streams for each car's white noise, correlated bias, jumps, dropout and network delay/loss. Freeze generated inputs and oracle labels in addition to seeds and software versions. Source E11.

Score at most one timely detection per ego encounter. Separate late, early and repeated cues. Report missed positives beside lead time, false cues per negative approach and per unit exposure, and coverage by reason. True second independently stacked roads, field accuracy, physical crashes and human response require other evidence. No simulations run.

## Reconciliation

| Different proposals | Elephant disposition | Comparison or reopening condition |
| --- | --- | --- |
| Co-occupancy vs a meeting | Use simultaneous possible meeting within the zone for the specific cue. Report stopped occupancy separately. | Same-zone, no in-zone meeting control. |
| Relay service or broker forwarding | Enrolled two-phone bench can use broker fan-out. Spring Boot provisions sessions off path. Preserve a route for a later scoped relay if access control requires it. | Review authorization feasibility and measure additional hop before changing topology. |
| Ideal clock vs interoperable phones | Use perfect simulated time only for the oracle. Give the predictor bounded clock mappings with injected uncertainty. | Clock discontinuity and no-bound rejection. |
| 1 Hz observation stress vs more frequent updates | Nominal 5 Hz for the synthetic budget and 1 Hz as a stress stratum. | Sensitivity and later measured energy/lead with the same motion. |
| Absent or silent second vehicle | Keep exactly two simulated vehicles. Use silent positives and non-meeting, non-transmitting negatives. | Report physical-event labels independently of received packets. |
