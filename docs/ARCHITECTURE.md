# Architecture

**Phase 0 design submitted under provisional operator approval.** The [technical specification](designs/phase-0/SPEC.md) defines the components, mathematics, interfaces and failure behavior. The [review record](designs/phase-0/goldfish_review_report.md) links the frozen revision to findings and required verification.

| Responsibility | Owner and contract | Behavior on loss |
| --- | --- | --- |
| Geometry | Independent, versioned metric centerline, ordered station and restricted-sight zone. MVP uses one synthetic hairpin. | Unknown local context on missing, incompatible or ambiguous geometry. |
| Local bend recognition | Causal on-device matcher combines own fixes and route continuity. The Kotlin client is the later device target. | Runs without broker, peer and renderer while own inputs remain usable. |
| Encounter prediction | Compare credible signed station trajectories at a common time and station inside the zone. Evaluate fresh stopped-vehicle occupancy separately. | An unobserved road user remains unknown. |
| Telemetry admission | Shared receiver verifies authorization, epoch, capture-time age, sequence, geometry and motion. Adapters cannot extend a sample's lifetime. | Watchdog expires evidence, queued cues and peer-specific state. |
| Connected bench | MQTT 5 over TLS. Mosquitto forwards scoped updates between the two test clients. Spring Boot provisions and authorizes sessions outside the warning path. | Existing in-scope operation is limited by authorization expiry. Independent local prediction continues. |
| Direct bench | Pair enrolled peers, compare Nearby Connections against broker and local controls, use BLE or Wi-Fi Direct as alternatives. | Late discovery or zero contact counts as a coverage failure. |
| Presentation | Local state and cue controller owns priority, deduplication and validity. Google Maps is a read-only inspection surface. | Renderer failure cannot change a decision. Audio failures are measured separately. |
| Evaluation | Standalone Python simulator isolates ground truth and scorer from the predictor's observations. | A missing or mismatched oracle invalidates a benchmark run. |

See the [roadmap](ROADMAP.md) for phase boundaries. No product components have been implemented or measured.
