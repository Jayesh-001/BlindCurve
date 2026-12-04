# Phadi Maps product requirements

## Active delivery scope

The prototype provides Android navigation preview and foreground trip tracking. The delivery sequence adds server-assisted vehicle communication and on-device encounter prediction under the [revised roadmap](ROADMAP.md).

| Surface | Phase 1 behavior |
| --- | --- |
| Home | Google Maps, current location and follow controls, entry to destination search, route alternatives with distance and ETA, start/end trip, unavailable vehicle communication and unknown oncoming traffic. |
| Search | Google Places destination lookup and selection. A route preview remains an explicit authenticated action. |
| Account | Register, sign in, view account details and sign out. USER, MODERATOR and ADMIN share the ordinary Android experience. Server roles still govern privileged APIs. |
| Settings | Synthetic advisory audio preference, Wi-Fi settings, backend connectivity and essential GPS diagnostics. GPS diagnostics and an active trip are mutually exclusive owners. |
| Mark blind curve | Authenticated Home action. Tap the map to place or reposition an in-memory pin and read its coordinates. Confirm independently sourced coordinates and provide a source reference to save. Recent saved markers are visible to other signed-in prototype users. |

Only the independent-coordinate confirmation discloses a marker for storage. A manual marker is an informational point. It has no directed road geometry, verified coverage or warning eligibility. General reporting, moderation, hazard synchronization, the university hazard demo and study overlays are deferred. D18, signed admission, freshness, location privacy and synthetic/live isolation continue to govern future phases. Ordinary trips share no GPS telemetry with peers in Phase 1 and produce no live-road warnings.

## Historical baseline

The following requirements describe prior milestones. Phase 0 retains the numerical gates, independent synthetic scenarios and measurement denominators in its [historical specification](designs/phase-0/SPEC.md). Acceptance evidence is tracked by [milestone](ROADMAP.md).

| ID | Observable behavior | Acceptance check |
| --- | --- | --- |
| R1 | With usable independent geometry and device observations, the Android client identifies a known blind approach offline. | Replay valid approach and straight-road control with network, map renderer and both peer paths unavailable. Compare local states with the online run. |
| R2 | A possible oncoming advisory requires fresh authorized telemetry, credible opposing motion on compatible geometry and potential simultaneous overlap inside the blind zone. Other traffic remains unknown. | Check in-zone, outside-zone, exact endpoint, same-direction, adjacent branch, stopped and absent-peer cases against independent truth. Preserve separate stopped-participant logic. |
| R3 | Delayed, duplicate, reordered, unauthorized or expired observations cannot revive a specific alert. | Replay reconnect backlogs, origin mismatch, expiry, clock disagreement and duplicates across permitted transports. Check actual audio onset. |
| R4 | Show usable or degraded live vehicle detection independently from internet status and local warning availability. Audio advisories are hands-free, time-bounded and repeat-limited. | Turn internet on with no peer, then admit a fresh peer and expire it. Exercise invalid geometry, missing permission, mute, suspension and restart. |
| R5 | Connected telemetry uses MQTT 5.0/TLS with Mosquitto and a shared admission boundary. Experimental P2P must declare equivalent trust and expiry. | Verify two-device topic scope, earliest deadline, counterpart binding, confidentiality and prohibited disclosures. |
| R6 | Benchmark inputs, seed, environment, labels and denominators are reproducible. Scoring truth stays independent of the evaluated predictor. | Replay shared fixture inputs in Python/Kotlin and compare both to independent labels. Report misses, unknown time, sample counts and unmeasured gates. |
| R7 | Open an interactive Google Map and show or recenter on current GPS location when available. | Test pan/zoom, granted, approximate, denied, stale and disabled location and map failure. |
| R8 | Search for and select a destination, view available routes with estimated travel information, and optionally hand off to Google Maps. | Exercise success, no results, one or multiple routes, offline/service failure and handoff fallback. Route service loss leaves local advisory behavior independent. |
| R9 | Start and end a driving session. Local warnings can operate with the UI backgrounded while the device supplies usable observations and audio. | Check foreground start, explicit stop, permission loss, suspension and resume, including expiration of queued cues. |
| R10 | Long-press to drop a report pin and report a personally observed blind turn or dangerous road segment. Interactive reporting is limited to safely parked or passenger use. | Check guarded, parked and passenger paths. Moving driver and uncertain driver state cannot pin, edit or submit. Exercise navigation and direct entry. |
| R11 | View previously reported hazards with status. Capture unique report ID, coordinates, GPS accuracy where available, hazard category, description, source and observation timestamp. | Verify pending, verified and rejected states, missing optional accuracy, authenticated idempotent submission, audited state changes and privacy limits. |
| R12 | Deduplicate reports using proximity and independent road-segment/approach evidence. Verification requires review and corroboration. | Check same-segment duplicates and adjacent switchback reports. A single report and a bare pin cannot enable prediction. |
| R13 | Download verified hazard bundles for offline use. Verified hazards eligible for warnings contain independent geometry and approach information. | Test clean install, restart offline, interrupted sync, stale/corrupt bundle and withdrawal. Report pins cannot enter the predictor. |
| R14 | Present experimental cautionary advisories without collision-prevention guarantees or road-clear cues. | Check copy, audio, degraded UI and evaluation protocol. Controlled experiments exclude dangerous public-road scenarios. |

The inherited Phase 0 safety and timing gates remain experimental evaluation targets. Their achieved values remain unmeasured.
