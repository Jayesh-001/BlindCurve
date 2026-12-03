# Phase 3C Android integration contract

This contract describes the Phase 3B backend boundary for a later Android implementation. The Phase 2D local advisory remains independent of network access. Android continues to use monotonic acquisition and cue expiry. Server UTC timestamps apply to observations, server receipts, and dataset validity.

## Mobile request flow

- Authenticate against `/api/v1/auth` over HTTPS for any remote connection. Store refresh tokens as sensitive credentials using Android Keystore-backed protection. Access tokens have a five-minute lifetime. Serialize refresh attempts per session, replace both tokens together, and return to login on a 401 refresh response. Logout revokes the token family. Never include tokens in crash or network logs.
- Report submission takes a client-generated UUID scoped to the account. Store the exact normalized request for retries. HTTP 201 creates, 200 returns the existing report and 409 requires resolving a content conflict. Retrying after connection loss uses the same ID and original observation timestamp. Use bounded exponential backoff for temporary failures and 429. Use `GET /hazard-reports/me` and owned detail for report status, independent of the dataset flow.
- Acquire report evidence in the parked or passenger flow. Client coordinates are unverified observations. Report history cannot enter the warning store or drive an advisory.
- Fetch `GET /api/v1/hazard-datasets/current` after reconnect. `GET /api/v1/hazards?latitude=…&longitude=…&radiusMeters=…&version=…` returns an atomic full regional snapshot. Use the previous query scope when replacing a snapshot, or explicitly evict the old scope. On 409, refresh metadata and retry. On 422, reduce the radius or partition using explicit separate scopes. Unknown, missing and empty coverage are degraded states with no clearance meaning.
- `GET /api/v1/hazard-datasets/changes?afterVersion=…` reports invalidated stable IDs, including superseded revisions and withdrawals. Apply known invalidations immediately and re-fetch a full snapshot. `refreshRequired` with `invalidationsTruncated` means invalidate the cached dataset and fetch again. This endpoint has no delta upsert payload. Natural expiry is represented by validity times even if the global version stays unchanged.
- Inspect authorization and freshness on receipt. An expired, malformed, unmatched, superseded or withdrawn record cannot warn. Keep the previous usable snapshot only until it expires or is explicitly invalidated. A connected phone learns revocation on its next poll. An offline phone cannot learn it before reconnection, so never extend the published horizon. Derive a conservative monotonic local expiry from trusted snapshot expiry and the measured request/response window. Expire on unreliable time, reboot or invalid elapsed-time reference.

## Geometry mapping

| API | Android mapping |
| --- | --- |
| `roads[].routeKey`, `segmentKey`, `version` | Stable tuple identifies the road segment. Encode the pair without collisions in `RoadKey.id` and use the decimal version as `RoadKey.version`. The UUID `geometryId` joins one hazard to an exact road version. |
| `origin.latitude`, `origin.longitude` | WGS84 degrees, named coordinates. Android `GeoPoint` takes latitude first. PostGIS X is longitude. Centerline is an ordered 2D EPSG:4326 LineString. |
| `vertices[].eastMeters`, `northMeters`, `stationMeters` | First vertex is the origin. LocalFrame uses spherical radius 6,371,000 m, easting scaled by cosine of origin latitude and station equal to accumulated horizontal local chord length from 0. Origin is within ±85° latitude, all points within 2 km and antimeridian crossings are refused. Every chord is longer than 1 micrometre. |
| `geometryEwkbHex`, `geometrySha256` | Decode hex to bytes and verify SHA-256 over those exact bytes. Validate XDR EWKB byte order, SRID, line type, dimension and vertices, then independently verify the supplied local projection and stations before use. The hash proves payload consistency. HTTPS and backend publication policy establish transport and authorization. |
| `mapErrorMeters` | Geometry uncertainty in metres, within the existing 0–25 m Android bound. |
| `hazards[].id`, `revision`, `geometryId`, `entryMeters`, `exitMeters`, `directions` | Stable ID becomes `BendKey.zoneId`. Both stations define the inclusive interval. +1 means approaching along increasing station toward entry, −1 means decreasing toward exit. The reviewed footprint includes the full 80 m Android advisory approach for each allowed sign. |
| `verificationStatus`, `evidenceId`, `sourceKind` | Accept only verified `BLIND_TURN` with `INDEPENDENT` geometry and a matching version and evidence identifier. Evidence details remain private. |

Wire timestamps use ISO 8601 UTC. A snapshot has `dataset.version`, `changedAt`, `snapshotAt`, `coverage`, request scope, `validUntil`, `hazards` and `roads`. Expiry is capped at 15 minutes and shortened to the earliest included hazard expiry. Only publish resolved, internally consistent references. The API accepts at most 1,000 vertices per road and returns at most 10 hazards per response. The network adapter needs its own bounded parser and acceptance tests. The signed-asset loader schema and its byte limit still apply to bundled assets.

Phase 3C acceptance must cover lost response and outbox restart, refresh concurrency, partial or corrupt downloads, offline expiry, online revocation, account changes, empty coverage, and map/rendering failure with identical prediction inputs. See [backend endpoint and operator reference](../backend/PHASE-3B.md).

## Android implementation notes

The client selects one region using a current precise fix after explicit parked-user consent. It rounds coordinates to three decimal places, starts with a 5 km radius and narrows up to three times on HTTP 422. Each scheduled download reuses that selected scope. The user never uploads rolling trip positions for sync.

The client checks regional updates on foreground or active-trip polling, nominally every 60 seconds, and on detected reconnection. The retirement revision in `changes` is a dataset version. A known retirement affects an active publication only if its revision is lower than the retirement revision. When the active snapshot includes a withdrawn revision, the client drops the complete snapshot so no part can outlive a known invalidation. The app also drops snapshots after truncated invalidations and revalidates exact payload bytes on restore. An interrupted invalidation check prevents restoring that cached snapshot after process death.

The cache uses the request-start elapsed time and the server-provided duration. Same-boot restore requires a matching Android boot count and an authenticated cache permit. An already admitted cache can survive temporary authentication failure under the same permit until its original deadline. Explicit sign-out or an account switch retires that permit immediately.

The Phase 3B feed lists hazard-bearing roads only. The client validates and caches that data, but withholds it from live advisory matching because a plausible ordinary road can be missing from the response. Live use requires independently verified matching coverage that includes plausible competing roads. The trip advisory pathway supports updates, expiry and withdrawals for eligible inputs. Signed offline bundles and the separate synthetic demonstration retain their existing pathways.
