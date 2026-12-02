# Phase 3B API, security and operator verification

Base path is `/api/v1` except Actuator. Bodies and responses use JSON. Authorization uses a bearer JWT. Errors use `application/problem+json` with status and a generic or validation-specific detail. Requests have 16 KiB body limits except geometry import at 256 KiB, supported on synchronous JSON requests with or without Content-Length. Role hierarchy here means explicit route grants in the table. Public auth routes require their documented credential body.

| Method and path | Access | Request and outcome |
| --- | --- | --- |
| GET /api/v1/health, GET /actuator/health | Public | 200 UP or 503 DOWN, status only |
| POST /auth/register | Public | Email, displayName, password. 201 profile, 409 duplicate, 400 invalid. Registration assigns USER. |
| POST /auth/login | Public | Email and password. 200 accessToken, refreshToken, tokenType and expiresInSeconds, or generic 401. |
| POST /auth/refresh | Refresh credential | refreshToken. 200 rotated pair, or generic 401 for invalid, expired, replayed or revoked family. |
| POST /auth/logout | Refresh credential | refreshToken. 204, including already-invalidated tokens. |
| GET /users/me | USER, MODERATOR, ADMIN | Profile with id, email, displayName and role. |
| POST /hazard-reports | Any signed-in role | hazardType, latitude, longitude, horizontalAccuracyMeters, description, observedAt, clientReportId. 201 create, 200 identical repeat, 409 changed content. |
| GET /hazard-reports/me | Any signed-in role | Owner-only report array. limit 1–100, default 20 and offset 0–10,000, default 0. Newest first with UUID tiebreaker. |
| GET /hazard-reports/{id} | Owner | Report or 404. |
| GET /moderation/reports | MODERATOR, ADMIN | Report array. Filter by status, default PENDING. Same pagination. |
| GET /moderation/reports/{id} | MODERATOR, ADMIN | Report or 404. |
| GET /moderation/reports/{id}/candidates | MODERATOR, ADMIN | Other report ID, distanceMeters, observedAt. radiusMeters greater than zero through 500, default 50, same pagination. |
| POST /moderation/reports/{id}/decisions | MODERATOR, ADMIN | status, revision, reason. 200 updated report, 409 stale revision, invalid transition or own report. |
| POST /admin/road-geometries | ADMIN | routeKey, segmentKey, positive version, sourceKind, sourceReference, licenseReference, evidenceReference, mapErrorMeters and ordered vertices with latitude and longitude. 201 draft id/status. |
| POST /admin/hazards | ADMIN | hazardId UUID, expectedRevision, geometryId, evidenceId, optional reportId, entryMeters, exitMeters, directions, validUntil. 201 stable hazard ID and datasetVersion. |
| POST /admin/hazards/{id}/withdraw | ADMIN | expectedRevision and reason. 200 stable hazard ID and new datasetVersion. |
| GET /hazard-datasets/current | Any signed-in role | version, changedAt, snapshotAt and coverage. |
| GET /hazard-datasets/changes | Any signed-in role | afterVersion. Returns current version, refreshRequired, invalidationsTruncated and up to 100 invalidated IDs with retirement revisions. On truncation discard prior scope and fetch a new snapshot. Unsupported versions return 409. |
| GET /hazards | Any signed-in role | latitude, longitude, radiusMeters >0 through 20,000, optional version and limit 1–10. Returns a full atomic snapshot of all matching active hazard/approach footprints. 409 version mismatch, 422 region exceeds capacity. |
| GET /hazards/{id}, GET /road-geometries/{id} | Any signed-in role | Current public projection or 404. Geometry requires a current eligible hazard. |

Report responses contain id, clientReportId, hazardType, named coordinates in degrees, optional accuracy and description, observedAt, submittedAt, status, reviewFeedback and revision. Only BLIND_TURN is supported. Accuracy, when supplied, is >0 through 500 m. Description and feedback are limited to 500 characters. New observation times can be up to 30 days old or five minutes ahead of server time. Existing identical requests remain replayable after that window. PostgreSQL holds times at microsecond precision. Scope idempotency by owner and client report UUID. Proximity candidates use a seven-day observation window on either side and are ordered by distance and UUID. A candidate remains an independent report pin; the distance cannot establish road or switchback identity.

Moderation starts at PENDING, can enter UNDER_REVIEW or REJECTED, then NEEDS_EVIDENCE, REVIEWED or REJECTED. NEEDS_EVIDENCE can re-enter review or be rejected. REVIEWED can be withdrawn after any linked publication is retired. Decisions persist reviewer, reason, revision and time. Reporter-facing reasons should omit private notes or coordinates.

Publication checks independently approved hazard evidence keyed to the geometry digest, exact stations and allowed directions, including verification of the supported 80 m approaches. A linked reviewed report is informational. Never infer directional visibility from proximity or curvature. Set expectedRevision=0 to create with a stable caller-generated hazard UUID. On any uncertain outcome, fetch that ID before issuing a different command. Retries with an already-used UUID or stale revision fail with 409 without cloning or reversing the prior result. Replacement and withdrawal require the exact current revision. The dataset starts at version 0. Every committed publication, replacement or withdrawal advances it, and an operator can revoke a geometry version and retire all its hazards atomically. Expiry also makes content ineligible. Versions order changes across regions. Coverage remains UNKNOWN. No reporter or raw evidence references appear in published responses.

## Security and database boundaries

- BCrypt cost 12 protects stored passwords. Registration accepts 12 Unicode code points through 72 UTF-8 bytes. Email is normalized case-insensitively. Duplicate registration returns 409 with a generic detail and can still disclose that an address was registered. Login uses the same 401 detail for missing, disabled and bad-password accounts.
- Spring Security issues and verifies HS256 JWTs with a Base64 key of at least 32 random bytes. Issuer is `https://blindcurve.local` and audience is `blindcurve-api`. Tokens carry UUID subject, token ID, token family and one role, without contacts or coordinates. Each protected request checks the current database role, account status and family state. A revocation stops requests admitted afterward. Work already admitted can finish. The moderation and publish database rules check the actor again.
- Refresh tokens use 32 secure random bytes, stored only as SHA-256 hashes. Each family expires after 14 days from login. Rotation locks the family. Reuse of a rotated token revokes that family, including the token returned to a concurrent winner. Clients should never parallelize refresh. Logout revokes the specified family. Operators can prune expired rows under the migrator account after setting a retention policy.
- Bearer authentication is stateless and uses no session cookies. Browser cross-origin authorization is not enabled. Public health shows no internals. The local server is loopback-only by default. Require HTTPS and an operational security review before exposing remote authentication.
- Single-process rate limits cap each auth route per source IP and report submission per account. Deploy distributed quota and monitoring before public exposure. Listening behind a reverse proxy requires a trusted proxy strategy and normalization. Avoid logging raw report bodies, token responses or secrets.
- V3 adds accounts and refresh families/tokens. V4 extends the report store, adds owner/idempotency constraints and keeps the runtime role off the base report table. V5 adds audited moderation, sealed evidence records, publication, retirement and dataset state. Raw moderation writes and evidence approval stay outside the runtime role. Publication cannot unretire records or decrease a dataset version. Shared runtime database credentials remain inside the server trust boundary, never on a phone. V1 and V2 were preserved.

## Windows operator check

Run in the backend directory, preserving the current volume and credentials. First add the signing key to the existing ignored `.env`. The command below appends it only when the setting is absent. If it already has an empty entry, fill that entry before starting.

```powershell
Set-Location D:\BlindCurve\backend
$env:JAVA_HOME = Join-Path $env:USERPROFILE '.jdks\temurin-21.0.13.1'
if (-not (Select-String -LiteralPath .env -Pattern '^BC_JWT_SECRET=' -Quiet)) {
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    $key = New-Object byte[] 32
    try {
        $rng.GetBytes($key)
        Add-Content -LiteralPath .env -Value "BC_JWT_SECRET=$([Convert]::ToBase64String($key))"
    } finally { $rng.Dispose(); [Array]::Clear($key, 0, $key.Length) }
}
docker compose up -d --wait --wait-timeout 120 db
.\mvnw.cmd -B test
.\mvnw.cmd -B verify
.\start-backend.ps1
```

For the integration-test correction, use the existing configuration and Docker Desktop. Run the two affected cases individually, then run the complete suite. Failsafe starts a disposable PostgreSQL container for each run.

```powershell
Set-Location D:\BlindCurve\backend
$env:JAVA_HOME = Join-Path $env:USERPROFILE '.jdks\temurin-21.0.13.1'
.\mvnw.cmd -B '-Dit.test=PostgisBackendIT#createsGistIndexes' verify
.\mvnw.cmd -B '-Dit.test=PostgisBackendIT#insertsSyntheticPointAndQueriesMeterDistanceAndNearbyCandidates' verify
.\mvnw.cmd -B verify
```

Flyway validates V1-V2 and applies V3-V5 at local Spring startup. From another terminal verify successful entries and restart the app once to check migration re-entry.

```powershell
Set-Location D:\BlindCurve\backend
docker compose exec -T db psql -X -w -U blindcurve_migrator -d blindcurve -c 'SELECT version, success FROM blindcurve.flyway_schema_history ORDER BY installed_rank;'
docker compose exec db psql -X -w -U blindcurve_migrator -d blindcurve
```

Import the [Postman collection](postman/BlindCurve-Phase-3B.postman_collection.json) and [example environment](postman/BlindCurve-Local.postman_environment.json), select that environment, and enter passwords in Postman local values. Before database promotion, send `POST {{baseUrl}}/api/v1/auth/register` for each development account. For the moderator, send `{"email":"{{moderatorEmail}}","displayName":"Development Moderator","password":"{{moderatorPassword}}"}` as JSON. Repeat with `{{adminEmail}}` and `{{adminPassword}}` for the administrator. Both new accounts should return HTTP 201 and role `USER`.

The following SQL updates existing account rows. If a command returns no row, check that registration succeeded for the matching email and that the account still has role `USER`. Once each command returns the intended role, run the collection's **Moderator login** and **Administrator login** requests to obtain fresh tokens.

```sql
\prompt 'Registered moderator email: ' mod_email
UPDATE blindcurve.accounts SET role='MODERATOR' WHERE email=lower(btrim(:'mod_email')) AND role='USER' RETURNING id, role;
\prompt 'Registered administrator email: ' admin_email
UPDATE blindcurve.accounts SET role='ADMIN' WHERE email=lower(btrim(:'admin_email')) AND role='USER' RETURNING id, role;
\q
```

Run health, ordinary-user registration and login, reporting, moderation, synthetic publication restrictions and authorization checks. Run logout last. Regenerate fixture route/version identifiers for repeated draft imports. Verify a retry produces the same report ID, a mismatched retry gives 409, ordinary users cannot moderate, and a synthetic draft remains unpublished. Check the new dataset and invalidation endpoints. Use the [Phase 3C contract](../docs/PHASE-3C-ANDROID-CONTRACT.md) for payload coordinates and client behavior.

Positive publication and withdrawal require independently verified real-world inputs. Import a genuine independent draft only after confirming licensing, branch identity and coordinate/station sources separately. Use the local migrator session below only when the operator has reviewed actual visibility and the appropriate 80 m approaches. Leave publication empty when genuine evidence is unavailable.

```sql
\prompt 'Independently reviewed geometry UUID: ' geom_id
\prompt 'Reviewed entry station in metres: ' entry_m
\prompt 'Reviewed exit station in metres: ' exit_m
\prompt 'Reviewed directions as -1, 1, or -1,1: ' signs
\prompt 'Approved validity expiry in UTC: ' valid_until
\prompt 'Private directional evidence reference: ' evidence
BEGIN;
UPDATE blindcurve.road_evidence SET approved_at=now(), valid_until=:'valid_until'::timestamptz
WHERE geometry_id=:'geom_id'::uuid AND source_kind='INDEPENDENT' AND approved_at IS NULL;
INSERT INTO blindcurve.approved_hazard_evidence
    (geometry_id, geometry_sha256, entry_m, exit_m, directions, private_reference, valid_until)
SELECT id, geometry_sha256, :'entry_m'::double precision, :'exit_m'::double precision,
       string_to_array(:'signs', ',')::integer[], :'evidence', :'valid_until'::timestamptz
FROM blindcurve.approved_road_versions WHERE id=:'geom_id'::uuid
RETURNING id;
COMMIT;
```

Use the returned ID and exact inputs in the optional Postman publication requests. Withdraw the current revision and verify removal and invalidation, or call `SELECT blindcurve.revoke_road(geometry_uuid, operator_account_uuid, reason)` in the local migrator session to revoke geometry and retire dependent hazards together.
