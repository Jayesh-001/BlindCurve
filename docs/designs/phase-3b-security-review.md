# Phase 3B independent security and publication review

One fresh-context Goldfish read the installed design critic persona and feature-spec standard, both project context documents, the security and hazard code, and migrations V3–V5. The reviewer reported no unavailable reads. This was a static review of the initial implementation. The reviewer ran no tests.

| Severity | Finding | Disposition |
| --- | --- | --- |
| Blocker | An approved centerline and free-form claims could turn unverified boundaries, directions or an unrelated report into a warning. | Require an operator-approved hazard evidence row bound to an exact geometry digest, stations and signs, with 80 m directional approaches and an expiry. SQL and service checks are both required. Report provenance is explicitly client-reported, and linked reports are informational. |
| High | A disabled, demoted, logged-out or replay-compromised session could continue protected requests. | Bind tokens to a family and check current role, status and revocation on admission. Added disablement and logout controls to Testcontainers cases. |
| High | Geometry could not be revoked and withdrawal metadata was missing. | Added an audited operator-only geometry revocation procedure, an atomic retirement of dependent hazards, and a bounded invalidation endpoint. Superseding geometry still requires deliberate retirement of old publications, including expired rows that have yet to be retired. |
| High | Direct database writes could bypass moderation history, regress versions or unretire a hazard. | Moved moderation writes into a restricted database function and added monotonic-version and immutable-retirement triggers. The shared runtime DB account remains a trust boundary and cannot authenticate individual users by itself. |
| High | Repeated creates or stale replace/withdraw requests could duplicate or overwrite a publication. | Require a stable caller-selected UUID and expected revision. Retries conflict without a second mutation. |
| High | Snapshot digests lacked canonical bytes and geography used whole centerlines rather than hazards. | Deliver exact XDR EWKB, query the station-sliced directional footprint with its GiST index, and test the local-frame station and slice calculations. |
| High | Free-form provenance could expose private notes through public hazard responses. | Publish only typed source kind, digest, geometry identity and an opaque evidence ID. Keep evidence references out of distribution DTOs. |
| Verification blocker | Old test assertions used pre-security HTTP codes and two migrations only. | Retained all eight baseline integration cases and updated expectations for the authenticated API and additive migrations. Added Phase 3B cases. Docker access was denied in the agent session, so integration execution remains an operator acceptance check. |

The fixes require independent runtime verification before Phase 3B acceptance. No production or real-road safety approval is recorded.
