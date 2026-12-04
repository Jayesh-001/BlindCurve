# Phadi Maps backend

[Route preview API, server credentials and rate limits](../docs/PHASE-5B-ROUTING.md#backend-contract)

The Phadi Maps backend runs locally as a Spring Boot modular monolith backed by PostgreSQL and PostGIS. Phase 3B adds bearer authentication, private community reports, moderation, and verified hazard distribution. Follow the [Phase 3B API and operator guide](PHASE-3B.md) to add the local signing key to the existing .env before starting. The guide links the Postman collection and the Android integration contract.

Phase 4A adds local, opt-in synthetic MQTT enrollment and a digest-pinned Eclipse Mosquitto 2.0.23 TLS service under the Compose `mqtt` profile. Set `BC_MQTT_LEASE_DIR` only for the local or disposable test backend. The existing PostgreSQL service and volume are used as before. See the [Phase 4A setup and verification guide](../docs/PHASE-4A-ACCEPTANCE.md) and [telemetry contract](../docs/PHASE-4A-PROTOCOL.md).

| Component | Version |
| --- | --- |
| Java | 21 LTS. Temurin 21.0.13.1 was detected on the operator workstation. |
| Spring Boot | 4.1.2 with Spring MVC, Validation, JDBC and Actuator |
| Maven | 3.10.1, via Apache Maven Wrapper 3.3.4 with distribution checksum |
| PostgreSQL / PostGIS | 17 / 3.7, digest-pinned Linux AMD64 image in `compose.yml` |
| Flyway / PostgreSQL JDBC / HikariCP | 12.4.0 / 42.7.14 / 7.0.2, managed by Spring Boot |
| JUnit / Testcontainers | 5.14.4 / 2.0.5. JUnit is pinned to the requested 5.x line. |

Compatibility references: [Spring Boot 4.1 requirements](https://docs.spring.io/spring-boot/4.1/system-requirements.html), [Spring Boot 4.1.2 release](https://spring.io/blog/2026/10/23/spring-boot-4-1-2-available-now/), [Apache Maven 3.10.1](https://maven.apache.org/docs/3.10.1/release-notes.html), [Maven Wrapper](https://maven.apache.org/tools/wrapper/), [PostGIS image manifest](https://hub.docker.com/layers/postgis/postgis/17-3.7/images/sha256-ddf0b93cca990ee0ed3e600fb1cd96855871455676ab7eebbc902352e31e4a8d), [Flyway PostgreSQL support](https://documentation.red-gate.com/flyway/reference/database-driver-reference/postgresql-database).

## Windows PowerShell

Run these commands in one terminal with Docker Desktop running. The JDK setting applies to that terminal and child processes. The two ports default to `127.0.0.1:5432` (PostgreSQL) and `127.0.0.1:8080` (Spring). Change `BC_DB_PORT` or `BC_HTTP_PORT` in `.env` if the corresponding port is busy.

```powershell
Set-Location D:\BlindCurve\backend
$backendJdk = Join-Path $env:USERPROFILE '.jdks\temurin-21.0.13.1'
if (-not (Test-Path (Join-Path $backendJdk 'bin\javac.exe'))) {
    throw 'Set $backendJdk to the installed JDK 21 directory.'
}
$env:JAVA_HOME = $backendJdk
& (Join-Path $backendJdk 'bin\java.exe') -version
.\mvnw.cmd --version
```

Keep the passwords distinct and retain the same values across container restarts. To populate `.env` on the first run, copy `.env.example` and fill in the three values, or run the following. The snippet preserves an existing `.env`. Hexadecimal values avoid interpolation differences between Compose and the PowerShell loader below.

```powershell
if (-not (Test-Path .env)) {
    $passwordGenerator = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $localSettings = foreach ($key in 'BC_DB_ADMIN_PASSWORD', 'BC_DB_MIGRATION_PASSWORD', 'BC_DB_APP_PASSWORD') {
            $bytes = New-Object byte[] 24
            $passwordGenerator.GetBytes($bytes)
            "$key=$([BitConverter]::ToString($bytes).Replace('-', '').ToLowerInvariant())"
        }
        $localSettings + 'BC_DB_PORT=5432' + 'BC_HTTP_PORT=8080' |
            Set-Content -Encoding ascii .env
    } finally {
        $passwordGenerator.Dispose()
    }
}

docker compose config --quiet
docker compose pull db
docker compose up -d --wait --wait-timeout 120 db
docker compose ps
docker compose exec -T db psql -X -w -U blindcurve_migrator -d blindcurve -c 'SELECT version(), public.postgis_full_version();'
```

Run the Maven build and tests. `test` runs the Docker-independent tests. `verify` builds the JAR and also runs Failsafe's real PostGIS integration tests against a disposable Testcontainers database. The integration suite fails visibly if Docker is unavailable. It checks the real Spring context, both health paths, migration history and re-entry, role restrictions, spatial constraints and indexes, meter distance and nearby candidates.

```powershell
.\mvnw.cmd -B test
.\mvnw.cmd -B verify
```

From the backend directory, use the existing `.env` and Docker volume. The launcher loads only backend settings from the file without echoing them and restores the caller's process environment on exit. Write settings as unquoted `KEY=value` lines, as in the generated file. The launcher accepts `-JdkPath` if JDK 21 is installed elsewhere.

```powershell
.\start-backend.ps1
```

For Maven development, use the same settings with:

```powershell
.\start-backend.ps1 -Maven
```

The packaged launcher, Maven `spring-boot:run`, Surefire and Failsafe pass `-Duser.timezone=UTC` to Java at launch. The application entry point also sets UTC before loading Spring, so direct JAR launches use UTC for JDBC and Flyway. This addresses PostgreSQL rejecting the JVM's `Asia/Calcutta` timezone during the connection handshake. [Spring Boot Maven JVM arguments](https://docs.spring.io/spring-boot/maven-plugin/run.html).

Open a second PowerShell terminal for verification. Both requests should return HTTP 200 with `{"status":"UP"}`. A database connection or PostGIS probe failure returns HTTP 503 with `{"status":"DOWN"}`. Postman can send the same GET requests.

```powershell
Set-Location D:\BlindCurve\backend
$httpPort = 8080 # Set this to BC_HTTP_PORT if changed in .env.
curl.exe -i "http://127.0.0.1:$httpPort/api/v1/health"
curl.exe -i "http://127.0.0.1:$httpPort/actuator/health"
docker compose exec -T db psql -X -w -U blindcurve_migrator -d blindcurve -c '\dt blindcurve.*'
docker compose exec -T db psql -X -w -U blindcurve_migrator -d blindcurve -c 'SELECT installed_rank, version, description, success FROM blindcurve.flyway_schema_history ORDER BY installed_rank;'
```

Use **Ctrl+C** in the Java terminal to stop the backend. From the backend directory, run `docker compose stop db` to stop PostgreSQL and `docker compose up -d --wait --wait-timeout 120 db` to start it again. Restart Java with the same launch command and recheck both URLs. PostgreSQL uses the named `postgis-data` volume across restarts. Role creation and bootstrap passwords apply on first initialization only. Rotate existing passwords in PostgreSQL and update `.env` together. For startup failures, inspect `docker compose logs --tail 80 db` and preserve the volume for diagnosis.

For a database outage check, leave Java running. Stop only `db` with `docker compose stop db` and check both URLs for `503 DOWN`. Start `db` with `docker compose up -d --wait --wait-timeout 120 db` and check both URLs return `200 UP` with the same Java process. For the Flyway check, the history query above should show successful versions 1 and 2. Restart Java and check the same rows are present without additional migrations. The integration suite separately checks clean migration, Flyway re-entry, UTC on JDBC connections, and health recovery after releasing all pooled connections.

## IntelliJ IDEA

1. Open `D:\BlindCurve\backend\pom.xml` as a Maven project in its own window.
2. In **File → Project Structure → Project**, set **SDK** to the detected Temurin 21 directory and use the project language level from Maven.
3. In **Settings → Build, Execution, Deployment → Build Tools → Maven**, select the Maven Wrapper. In **Maven → Runner**, set **JRE** to the project JDK. In **Maven → Importing**, select **Project JDK** if IDEA needs an importer selection. Keep the Android project open separately in Android Studio with its existing Gradle JDK.
4. Use the launcher in IDEA's terminal, or create a private Run Configuration for `com.blindcurve.backend.BlindCurveBackendApplication` with project JDK 21 and the local profile. In **Modify options → Add VM options**, enter `-Duser.timezone=UTC`. Set the app and migration passwords and `BC_JWT_SECRET` from `.env` in **Environment variables**, plus any custom `BC_DB_URL`, `BC_DB_PORT` or `BC_HTTP_PORT`. Use the same VM option for JUnit configurations run directly by IntelliJ. [IntelliJ Maven SDK settings](https://www.jetbrains.com/help/idea/maven-support.html).

## Packages and persistence

| Location | Responsibility |
| --- | --- |
| `config` | Required runtime credential binding |
| `infrastructure.health` | Status-only HTTP health backed by a PostGIS query using the runtime account |
| `common.error` | Sanitized RFC 9457 problem details for Spring MVC errors |
| `hazard.persistence` | Parameterized internal road-candidate query |
| `src/main/resources/db/migration` | Flyway-owned schema and grants |
| `docker/db` | Fresh-volume role and schema bootstrap |
| `src/test` | JUnit, Testcontainers and synthetic SQL fixtures |

The database is `blindcurve`. The PostGIS image installs PostGIS in `public` on fresh initialization. The Compose-only `blindcurve_bootstrap` account provisions two non-superuser logins. `blindcurve_migrator` owns the application schema and applies Flyway. `blindcurve_app` checks PostGIS and can only read the application's road geometry versions. It has no application table write privileges and no access to report rows, zone rows or Flyway history.

| Migration | Result |
| --- | --- |
| `V1__hazard_foundation.sql` | UUID-backed community report pins, versioned road centerlines and hazard zone records. Includes data constraints, GiST indexes on geography expressions and update timestamp triggers. |
| `V2__runtime_read_privileges.sql` | Schema usage and SELECT on road geometry versions for the runtime account. |
| `V3__accounts_and_refresh.sql` | Accounts, hashed refresh tokens, session families and authority changes. |
| `V4__community_report_ownership.sql` | Private submitted reports, idempotency and owner/query indexes. |
| `V5__review_and_publication.sql` | Audited moderation, independent evidence, versioned publications, and revocations. |

All feature coordinates use 2D EPSG:4326 with longitude first (X), latitude second (Y), in degrees. GiST indexes and proximity queries cast to PostGIS geography so distance and radius use metres. A spatial candidate can be on a separate road or switchback. Road identity and approaches require independent evidence.

A report has its own review state and point provenance. A zone references a specific geometry version and uses station values in metres from that version's ordered centerline. The zone has one approach start per travel direction, with both constrained to lie on the appropriate side of the zone in station order. Verified and withdrawn zones require independent geometry and a verification reference and timestamp. Synthetic geometry is eligible only for drafts. Data provenance, licensing and digest fields record evidence references. They do not independently establish the evidence's validity. Full station-to-centerline, zone alignment, source/license validation, audit history and publication eligibility belong to later milestones. The migrations seed no operational data.

## Profiles and security boundary

`local` is the default and enables startup migrations under the migrator role. `test` uses an ephemeral PostgreSQL instance and HTTP port. `prod` is a placeholder that takes `BC_DB_URL` and the runtime password from the environment and disables startup migration. Production provisioning and external migration are future work.

Keep the Java and database bindings on loopback. The two health endpoints use unauthenticated HTTP, and the local database connection uses password authentication without TLS. The local Java process receives the migration password for startup Flyway runs. Docker administrators and other processes running as your user can inspect environment values. Keep `.env` private and avoid printing rendered Compose configuration. The HTTP app collects no location data. Phase 3B must introduce authentication at the HTTP boundary, authorization and audit around moderation, and explicit database grants for new operations before enabling mutations.

Phase 3A passed operator acceptance with 13 Maven tests, successful Flyway validation and re-entry, and live database outage recovery without restarting Spring Boot. See the [project progress](../docs/PROGRESS.md) for Phase 3B test results and acceptance status.
