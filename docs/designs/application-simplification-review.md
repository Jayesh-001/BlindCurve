# Phase 1 focused Goldfish review

Completed 4 December 2026 in one independent, fresh-context reviewer thread. The design critic read the assigned architecture section, requirements, Android activity and navigation, marking screen, trip service, retired worker paths and backend mark controller against the feature-spec standard. Target bounds were lines 3–10 before and after the edits. The review was static. The reviewer did not execute the app or independently verify the migration, authorization filter or provider cleanup.

| Finding | Severity | Resolution and verification |
| --- | --- | --- |
| The marking screen could retain a previous GPS-centered camera after location access changed. | Major | Key the marking screen to location access and the account lease, which clears the temporary camera, preview and form. Add a permission-change check to handset acceptance. |
| Documentation omitted private contributor data handling and the provenance trust limit. | Major | Document the local attribution purpose, prototype retention, private database access and self-attestation. The PostGIS integration case asserts that the response exposes only the published marker projection. |
| The architecture omitted the reasons for preserving the tracker across Search, disabling scheduled sync and using online exact-coordinate confirmation. | Major | Record the alternatives and trade-offs under D42 and D43 and link them from the architecture. |

The reviewer confirmed by inspection that queued legacy report workers have no send path, temporary map picks stay in presentation memory and manual points have no warning input path. Operator evidence remains required for runtime behavior.
