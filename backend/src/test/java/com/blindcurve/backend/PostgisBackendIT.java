package com.blindcurve.backend;

import java.net.URI;
import java.net.InetAddress;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import javax.sql.DataSource;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.blindcurve.backend.hazard.persistence.RoadGeometryCandidates;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PostgisBackendIT {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TEST_PASSWORD = "fixture-password-only";
    private static final String APP_PASSWORD = "synthetic-app-integration-password";
    private static final String MIGRATION_PASSWORD = "synthetic-migration-integration-password";
    private static final String MQTT_SCOPES = "/mqtt/bench/scopes";
    private static final String MQTT_ORIGIN_KEY = "d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a";
    private static final String MQTT_PEER_KEY = "3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c";
    private static final UUID SYNTHETIC_REPORT = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID NEAR_LINE = UUID.fromString("00000000-0000-4000-8000-000000000002");

    private final GenericContainer<?> database = new GenericContainer<>(DockerImageName.parse(
            "postgis/postgis@sha256:ddf0b93cca990ee0ed3e600fb1cd96855871455676ab7eebbc902352e31e4a8d"))
            .withExposedPorts(5432)
            .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                    new PortBinding(Ports.Binding.bindIp("127.0.0.1"), ExposedPort.tcp(5432))))
            .withEnv("POSTGRES_DB", "blindcurve")
            .withEnv("POSTGRES_USER", "blindcurve_bootstrap")
            .withEnv("POSTGRES_PASSWORD", "synthetic-bootstrap-integration-password")
            .withEnv("BC_DB_APP_PASSWORD", APP_PASSWORD)
            .withEnv("BC_DB_MIGRATION_PASSWORD", MIGRATION_PASSWORD)
            .withCopyFileToContainer(MountableFile.forHostPath("docker/db/20-blindcurve-roles.sh", 0644),
                    "/docker-entrypoint-initdb.d/20-blindcurve-roles.sh")
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2)
                    .withStartupTimeout(Duration.ofMinutes(2)));

    private ServletWebServerApplicationContext context;
    private JdbcTemplate migrator;
    private JdbcTemplate runtime;
    private int loopbackOctet = 1;
    private InetAddress requestSource;

    @BeforeEach
    void isolateRequestRateBuckets() throws Exception {
        // Keep requests within one test on the same source address, including concurrent calls.
        requestSource = InetAddress.getByAddress(new byte[] {127, 0, 0, (byte) ++loopbackOctet});
    }
    @TempDir
    static Path leaseDirectory;

    @BeforeAll
    void startBackend() {
        database.start();
        String jdbcUrl = "jdbc:postgresql://%s:%d/blindcurve"
                .formatted(database.getHost(), database.getMappedPort(5432));
        context = (ServletWebServerApplicationContext) new SpringApplicationBuilder(BlindCurveBackendApplication.class)
                .profiles("test")
                .run("--BC_DB_URL=" + jdbcUrl, "--BC_DB_APP_PASSWORD=" + APP_PASSWORD,
                        "--BC_DB_MIGRATION_PASSWORD=" + MIGRATION_PASSWORD,
                        "--BC_MQTT_LEASE_DIR=" + leaseDirectory.toAbsolutePath(),
                        "--server.address=127.0.0.1", "--server.port=0", "--BC_ROUTES_API_KEY=");

        DataSource migrationDataSource = new DriverManagerDataSource(
                jdbcUrl, "blindcurve_migrator", MIGRATION_PASSWORD);
        migrator = new JdbcTemplate(migrationDataSource);
        runtime = context.getBean(JdbcTemplate.class);
        new ResourceDatabasePopulator(new ClassPathResource("db/synthetic-fixtures.sql")).execute(migrationDataSource);
    }

    @AfterAll
    void stopBackend() {
        try {
            if (context != null) {
                context.close();
            }
        } finally {
            database.stop();
        }
    }

    @Test
    void startsSpringAndServesStatusOnlyHealthEndpoints() throws Exception {
        for (String path : List.of("/api/v1/health", "/actuator/health")) {
            var response = get(path);
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo("{\"status\":\"UP\"}");
        }
        assertThat(get("/actuator").statusCode()).isEqualTo(401);
        assertThat(get("/actuator/env").statusCode()).isEqualTo(401);
        assertThat(get("/api/v1/hazards").statusCode()).isEqualTo(401);
    }

    @Test
    void reportsDatabaseHealthWithoutDisclosingDetails() throws Exception {
        assertThat(runtime.queryForObject("SELECT current_user", String.class)).isEqualTo("blindcurve_app");
        assertThat(runtime.queryForObject("SHOW TimeZone", String.class)).isEqualTo("UTC");
        assertThat(migrator.queryForObject("SHOW TimeZone", String.class)).isEqualTo("UTC");
        assertThat(runtime.queryForObject("""
                SELECT rolsuper FROM pg_roles WHERE rolname = current_user
                """, Boolean.class)).isFalse();
        assertThat(runtime.queryForObject("SELECT public.postgis_lib_version()", String.class))
                .startsWith("3.7.");
        assertThat(migrator.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM pg_extension WHERE extname = 'postgis')
                """, Boolean.class)).isTrue();
        assertThat(migrator.queryForList("""
                SELECT version FROM blindcurve.flyway_schema_history WHERE success ORDER BY installed_rank
                """, String.class)).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10");

        // Hold every pooled connection to simulate an inaccessible database from the app's perspective.
        var dataSource = context.getBean(DataSource.class);
        try (var connection1 = dataSource.getConnection(); var connection2 = dataSource.getConnection();
             var connection3 = dataSource.getConnection(); var connection4 = dataSource.getConnection();
             var connection5 = dataSource.getConnection()) {
            for (String path : List.of("/api/v1/health", "/actuator/health")) {
                var response = get(path);
                assertThat(response.statusCode()).isEqualTo(503);
                assertThat(response.body()).isEqualTo("{\"status\":\"DOWN\"}");
            }
        }
        for (String path : List.of("/api/v1/health", "/actuator/health")) {
            var response = get(path);
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).isEqualTo("{\"status\":\"UP\"}");
        }
    }

    @Test
    void sharesIndependentCurveMarksAcrossRolesAndDeduplicatesConcurrentSaves() throws Exception {
        String path = "/blind-curve-marks";
        var coordinates = Map.of("latitude", 12.123456, "longitude", 180.0,
                "sourceReference", "Synthetic survey test fixture", "independentSource", true);
        assertThat(post(path, null, coordinates).statusCode()).isEqualTo(401);
        assertThat(get("/api/v1" + path).statusCode()).isEqualTo(401);
        String user = newUser("USER");
        String moderator = newUser("MODERATOR");
        String admin = newUser("ADMIN");
        assertThat(post(path, user, Map.of("latitude", 12.123456, "longitude", 180.0,
                "sourceReference", "Google Maps", "independentSource", false)).statusCode()).isEqualTo(400);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var attempts = List.<Callable<Integer>>of(
                    () -> post(path, user, coordinates).statusCode(),
                    () -> post(path, moderator, coordinates).statusCode());
            var results = pool.invokeAll(attempts);
            assertThat(List.of(results.get(0).get(), results.get(1).get())).containsExactlyInAnyOrder(200, 201);
        }
        assertThat(post(path, admin, Map.of("latitude", 12.123456, "longitude", -180.0,
                "sourceReference", "Second survey fixture", "independentSource", true)).statusCode()).isEqualTo(200);
        var feed = send("GET", "/api/v1" + path, admin, null);
        assertThat(feed.statusCode()).isEqualTo(200);
        var pin = JSON.readTree(feed.body()).get(0);
        assertThat(pin.size()).isEqualTo(3);
        assertThat(pin.get("latitude").asDouble()).isEqualTo(12.123456);
        assertThat(pin.get("longitude").asDouble()).isEqualTo(-180.0);
        assertThat(runtime.queryForObject("""
                SELECT count(*) FROM blindcurve.manual_blind_curve_marks
                WHERE latitude = 12.123456 AND longitude = -180
                  AND public.ST_SRID(reported_point) = 4326 AND public.ST_X(reported_point) = -180
                  AND source_reference = 'Synthetic survey test fixture'
                """, Integer.class)).isEqualTo(1);
        assertThat(send("GET", "/api/v1/moderation/reports", user, null).statusCode()).isEqualTo(403);
    }

    @Test
    void rerunsFlywayWithoutPendingChanges() {
        assertThat(context.getBean(Flyway.class).migrate().migrationsExecuted).isZero();
    }

    @Test
    void insertsSyntheticPointAndQueriesMeterDistanceAndNearbyCandidates() {
        Double distance = migrator.queryForObject("""
                SELECT public.ST_Distance(reported_point::public.geography,
                    public.ST_GeomFromText('POINT(0 0)', 4326)::public.geography)
                FROM blindcurve.community_hazard_reports
                WHERE id = ? AND location_source = 'SYNTHETIC_TEST' AND public.ST_SRID(reported_point) = 4326
                """, Double.class, SYNTHETIC_REPORT);
        assertThat(distance).isCloseTo(1113.19, within(0.5));
        RoadGeometryCandidates candidates = context.getBean(RoadGeometryCandidates.class);
        assertThat(candidates.nearby(0, 0, 1500)).containsExactly(NEAR_LINE);
        assertThat(candidates.nearby(0, 0, 1000)).isEmpty();
        assertThatThrownBy(() -> candidates.nearby(181, 0, 1000)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void createsGistIndexes() {
        var indexes = migrator.query("""
                SELECT idx.relname, tbl.relname, pg_get_indexdef(i.indexrelid, 1, true) AS expression,
                       pg_get_expr(i.indpred, i.indrelid) AS predicate,
                       i.indisvalid AND i.indisready AND i.indnatts = 1 AS usable
                FROM pg_index i
                JOIN pg_class idx ON idx.oid = i.indexrelid
                JOIN pg_class tbl ON tbl.oid = i.indrelid
                JOIN pg_namespace ns ON ns.oid = tbl.relnamespace
                JOIN pg_am am ON am.oid = idx.relam
                WHERE ns.nspname = 'blindcurve' AND am.amname = 'gist'
                """, (rs, row) -> new SpatialIndex(rs.getString(1), rs.getString(2),
                normalizeIndexSql(rs.getString("expression")),
                normalizeIndexSql(rs.getString("predicate")), rs.getBoolean("usable")));
        assertThat(indexes).containsExactlyInAnyOrder(
                new SpatialIndex("community_hazard_reports_point_gix", "community_hazard_reports",
                        "reported_point::geography", null, true),
                new SpatialIndex("road_geometry_versions_centerline_gix", "road_geometry_versions",
                        "centerline::geography", null, true),
                new SpatialIndex("verified_hazard_zones_zone_gix", "verified_hazard_zones",
                        "zone::geography", null, true),
                new SpatialIndex("hazard_publication_footprint", "hazard_publications",
                        "approach_footprint::geography", "retired_versionisnull", true));
    }

    private static String normalizeIndexSql(String sql) {
        // PostgreSQL can schema-qualify the type and add parentheses when deparsing the expression.
        return sql == null ? null : sql.replace("public.geography", "geography")
                .replaceAll("[\\s()]", "").toLowerCase(java.util.Locale.ROOT);
    }

    private record SpatialIndex(String name, String table, String expression, String predicate, boolean usable) {}

    @Test
    void rejectsInvalidCoordinatesCrsAndStatus() {
        for (String invalid : List.of(
                "public.ST_GeomFromText('POINT(1 2)', 3857), 'PENDING'",
                "public.ST_GeomFromText('POINT(181 0)', 4326), 'PENDING'",
                "public.ST_GeomFromText('POINT EMPTY', 4326), 'PENDING'",
                "public.ST_GeomFromText('POINT(0.01 0)', 4326), 'APPROVED'")) {
            assertThatThrownBy(() -> migrator.update("""
                    INSERT INTO blindcurve.community_hazard_reports
                        (hazard_type, location_source, reported_point, verification_status)
                    VALUES ('BLIND_TURN', 'SYNTHETIC_TEST',
                    """ + invalid + ")")).isInstanceOf(DataAccessException.class);
        }
    }

    @Test
    void keepsReportReviewSeparateAndRejectsVerifiedSyntheticGeometry() {
        migrator.update("""
                UPDATE blindcurve.community_hazard_reports SET verification_status = 'VERIFIED'
                WHERE location_source = 'SYNTHETIC_TEST'
                """);
        assertThat(migrator.queryForObject("SELECT count(*) FROM blindcurve.verified_hazard_zones", Long.class))
                .isZero();

        assertThatThrownBy(() -> migrator.update("""
                INSERT INTO blindcurve.verified_hazard_zones (
                    road_geometry_version_id, geometry_source_kind, zone, verification_status,
                    verification_reference, verified_at, zone_start_m, zone_end_m,
                    increasing_approach_start_m, decreasing_approach_start_m
                ) VALUES (?, 'SYNTHETIC_TEST',
                    public.ST_GeomFromText('POLYGON((0.009 -0.001,0.011 -0.001,0.011 0.001,0.009 -0.001))', 4326),
                    'VERIFIED', 'synthetic-test-evidence', CURRENT_TIMESTAMP, 20, 30, 10, 40)
                """, NEAR_LINE)).isInstanceOf(DataAccessException.class);
    }

    @Test
    void runtimeCannotWriteGeometryOrReadReports() {
        assertThatThrownBy(() -> runtime.update("""
                UPDATE blindcurve.road_geometry_versions SET version_number = 2 WHERE id = ?
                """, NEAR_LINE)).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> runtime.queryForObject("""
                SELECT count(*) FROM blindcurve.community_hazard_reports
                """, Long.class)).isInstanceOf(DataAccessException.class);
    }

    private HttpResponse<String> get(String path) throws Exception {
        return send("GET", path, null, null);
    }

    @Test
    void authenticationAndRuntimePrivilegeBoundaries() throws Exception {
        String email = freshEmail();
        var registered = json(register(email), 201);
        assertThat(registered.path("role").asString()).isEqualTo("USER");
        assertThat(registered.path("email").asString()).isEqualTo(email);
        assertThat(get("/api/v1/users/me").statusCode()).isEqualTo(401);
        assertThat(register(email.toUpperCase(java.util.Locale.ROOT)).statusCode()).isEqualTo(409);
        assertThat(migrator.queryForObject("SELECT password_hash FROM blindcurve.accounts WHERE email = ?",
                String.class, email)).startsWith("$2a$12$").doesNotContain(TEST_PASSWORD);
        assertThatThrownBy(() -> runtime.update("UPDATE blindcurve.accounts SET role='ADMIN' WHERE email=?", email))
                .isInstanceOf(DataAccessException.class);
        assertThat(post("/auth/login", null, Map.of("email", email, "password", "wrong")).statusCode()).isEqualTo(401);
        String access = access(email);
        var profile = json(send("GET", "/api/v1/users/me", access, null), 200);
        assertThat(profile).isEqualTo(registered);
        assertThat(profile.size()).isEqualTo(4);
        assertThat(profile.path("id").asString()).isNotBlank();
        assertThat(profile.path("displayName").asString()).isEqualTo("Synthetic account");
        assertThat(send("GET", "/api/v1/users/me", "invalid.jwt.value", null).statusCode()).isEqualTo(401);
        assertThat(send("GET", "/actuator/env", access, null).statusCode()).isEqualTo(403);
        assertThat(send("GET", "/api/v1/moderation/reports", access, null).statusCode()).isEqualTo(403);
        migrator.update("UPDATE blindcurve.accounts SET status='DISABLED' WHERE email=?", email);
        assertThat(login(email).statusCode()).isEqualTo(401);
        assertThat(send("GET", "/api/v1/users/me", access, null).statusCode()).isEqualTo(401);
    }

    @Test
    void concurrentRegistrationAndRefreshReplayAreSerialized() throws Exception {
        String email = freshEmail();
        assertThat(concurrent(() -> register(email))).containsExactlyInAnyOrder(201, 409);
        String old = field(login(email), "refreshToken");
        try (var executor = Executors.newFixedThreadPool(2)) {
            var body = Map.of("refreshToken", old);
            var replies = executor.invokeAll(List.<Callable<HttpResponse<String>>>of(
                    () -> post("/auth/refresh", null, body), () -> post("/auth/refresh", null, body)));
            var first = replies.getFirst().get();
            var second = replies.getLast().get();
            assertThat(List.of(first.statusCode(), second.statusCode())).containsExactlyInAnyOrder(200, 401);
            String fresh = field(first.statusCode() == 200 ? first : second, "refreshToken");
            assertThat(fresh).isNotEqualTo(old);
            assertThat(post("/auth/refresh", null, Map.of("refreshToken", fresh)).statusCode()).isEqualTo(401);
        }
    }

    @Test
    void rotatedSessionAccessWorksUntilLogout() throws Exception {
        String email = freshEmail();
        var registered = json(register(email), 201);
        var login = json(login(email), 200);
        String firstRefresh = login.path("refreshToken").asString();
        var rotated = json(post("/auth/refresh", null, Map.of("refreshToken", firstRefresh)), 200);
        String access = rotated.path("accessToken").asString();
        String refresh = rotated.path("refreshToken").asString();
        assertThat(refresh).isNotBlank().isNotEqualTo(firstRefresh);
        assertThat(access).isNotBlank().isNotEqualTo(login.path("accessToken").asString());
        assertThat(json(send("GET", "/api/v1/users/me", access, null), 200)).isEqualTo(registered);

        var credentials = Map.of("refreshToken", refresh);
        assertThat(post("/auth/logout", null, credentials).statusCode()).isEqualTo(204);
        assertThat(post("/auth/logout", null, credentials).statusCode()).isEqualTo(204);
        assertThat(post("/auth/refresh", null, credentials).statusCode()).isEqualTo(401);
        assertThat(send("GET", "/api/v1/users/me", access, null).statusCode()).isEqualTo(401);
    }

    @Test
    void validatesReportInputAndProtectsIdempotencyAndOwnership() throws Exception {
        String owner = newUser("USER");
        String other = newUser("USER");
        var report = reportInput(0.01);
        assertThat(post("/hazard-reports", null, report).statusCode()).isEqualTo(401);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var replies = executor.invokeAll(List.<Callable<HttpResponse<String>>>of(
                    () -> post("/hazard-reports", owner, report), () -> post("/hazard-reports", owner, report)));
            var first = replies.getFirst().get();
            var second = replies.getLast().get();
            assertThat(List.of(first.statusCode(), second.statusCode())).containsExactlyInAnyOrder(200, 201);
            assertThat(JSON.readTree(first.body())).isEqualTo(JSON.readTree(second.body()));
        }
        var original = json(post("/hazard-reports", owner, report), 200);
        String id = original.path("id").asString();
        assertThat(id).isNotBlank();
        assertThat(original.path("status").asString()).isEqualTo("PENDING");
        assertThat(original.path("clientReportId").asString()).isEqualTo(report.get("clientReportId").toString());
        String detailPath = "/api/v1/hazard-reports/" + id;
        assertThat(json(send("GET", detailPath, owner, null), 200)).isEqualTo(original);
        assertThat(send("GET", detailPath, other, null).statusCode()).isEqualTo(404);
        String listPath = "/api/v1/hazard-reports/me?limit=20&offset=0";
        var owned = json(send("GET", listPath, owner, null), 200);
        assertThat(owned.isArray()).isTrue();
        assertThat(owned.size()).isEqualTo(1);
        assertThat(owned.path(0)).isEqualTo(original);
        assertThat(json(send("GET", listPath, other, null), 200)).isEqualTo(JSON.createArrayNode());
        report.put("description", "Changed retry");
        assertThat(post("/hazard-reports", owner, report).statusCode()).isEqualTo(409);
        assertThat(json(send("GET", detailPath, owner, null), 200)).isEqualTo(original);
        for (var invalid : Map.<String, Object>of("latitude", 91, "horizontalAccuracyMeters", -1,
                "observedAt", "2000-01-01T00:00:00Z", "hazardType", "UNSUPPORTED").entrySet()) {
            var bad = reportInput(0.01);
            bad.put(invalid.getKey(), invalid.getValue());
            assertThat(post("/hazard-reports", owner, bad).statusCode()).isEqualTo(400);
        }
    }

    @Test
    void informationalPinsEnforceRolesPrivacyRevisionAndWithdrawal() throws Exception {
        String user = newUser("USER");
        String moderator = newUser("MODERATOR");
        String admin = newUser("ADMIN");
        String id = UUID.randomUUID().toString();
        String path = "/admin/informational-pins/" + id;
        String listPath = "/api/v1/admin/informational-pins";
        String feed = "/api/v1/informational-pins";
        var input = Map.<String, Object>of("latitude", 30.4, "longitude", 78.1, "category", "LANDSLIDE",
                "description", "Disposable test", "source", "Private source", "evidence", "Private evidence",
                "validUntil", Instant.now().plusSeconds(1800).toString(), "independentSource", true);
        var create = Map.of("expectedRevision", 0, "pin", input);
        assertThat(send("GET", listPath, user, null).statusCode()).isEqualTo(403);
        assertThat(post(path, user, create).statusCode()).isEqualTo(403);
        assertThat(post(path, moderator, create).statusCode()).isEqualTo(403);
        assertThat(post(path + "/publish", user, Map.of("expectedRevision", 1)).statusCode()).isEqualTo(403);
        var invalid = new java.util.HashMap<>(input);
        invalid.put("latitude", 91);
        assertThat(post(path, admin, Map.of("expectedRevision", 0, "pin", invalid)).statusCode()).isEqualTo(400);
        invalid.put("latitude", 30.4);
        invalid.put("independentSource", false);
        assertThat(post(path, admin, Map.of("expectedRevision", 0, "pin", invalid)).statusCode()).isEqualTo(400);
        var draft = json(post(path, admin, create), 200);
        assertThat(draft.path("state").asString()).isEqualTo("DRAFT");
        assertThat(send("GET", feed, user, null).body()).doesNotContain(id);
        assertThat(send("GET", listPath, admin, null).body()).contains("Private evidence");
        assertThat(post(path, admin, create).statusCode()).isEqualTo(409);
        long verifiedVersion = currentDatasetVersion(user);
        assertThat(post(path + "/publish", admin, Map.of("expectedRevision", 1)).statusCode()).isEqualTo(200);
        var visible = send("GET", feed, user, null);
        assertThat(visible.statusCode()).isEqualTo(200);
        assertThat(visible.body()).contains(id, "Disposable test", "remainingSeconds")
                .doesNotContain("Private evidence", "Private source", "actor_id");
        assertThat(send("GET", "/api/v1/hazards/" + id, user, null).statusCode()).isEqualTo(404);
        assertThat(post(path, admin, Map.of("expectedRevision", 2, "pin", input)).statusCode()).isEqualTo(200);
        assertThat(send("GET", feed, user, null).body()).doesNotContain(id);
        assertThat(post(path + "/publish", admin, Map.of("expectedRevision", 3)).statusCode()).isEqualTo(200);
        assertThat(post(path + "/withdraw", admin, Map.of("expectedRevision", 4)).statusCode()).isEqualTo(200);
        assertThat(send("GET", feed, user, null).body()).doesNotContain(id);
        assertThat(post(path + "/publish", admin, Map.of("expectedRevision", 5)).statusCode()).isEqualTo(409);
        assertThat(currentDatasetVersion(user)).isEqualTo(verifiedVersion);
        assertThat(migrator.queryForList("""
                SELECT action FROM blindcurve.informational_pin_revisions WHERE id = ? ORDER BY revision
                """, String.class, UUID.fromString(id))).containsExactly("CREATE", "PUBLISH", "EDIT", "PUBLISH", "WITHDRAW");
    }

    @Test
    void moderationAndPublicationKeepSyntheticAndPrivateDataOut() throws Exception {
        String user = newUser("USER");
        String moderator = newUser("MODERATOR");
        String admin = newUser("ADMIN");
        String id = field(post("/hazard-reports", user, reportInput(0.01)), "id");
        String near = field(post("/hazard-reports", user, reportInput(0.0101)), "id");
        String far = field(post("/hazard-reports", user, reportInput(0.02)), "id");
        String moderationPath = "/api/v1/moderation/reports";
        String inspectPath = moderationPath + "/" + id;
        String pendingPath = moderationPath + "?status=PENDING&limit=20";
        assertThat(send("GET", inspectPath, user, null).statusCode()).isEqualTo(403);
        assertThat(send("GET", inspectPath, moderator, null).statusCode()).isEqualTo(403);
        assertThat(send("GET", pendingPath, moderator, null).statusCode()).isEqualTo(403);
        assertThat(send("GET", inspectPath + "/candidates", moderator, null).statusCode()).isEqualTo(403);
        assertThat(send("GET", pendingPath + "&category=BLIND_TURN", user, null).statusCode()).isEqualTo(403);
        var pending = send("GET", pendingPath + "&category=BLIND_TURN", admin, null);
        assertThat(pending.statusCode()).isEqualTo(200);
        assertThat(pending.body()).contains(id).doesNotContain("reporterId", "password", "accessToken");
        assertThat(send("GET", pendingPath + "&category=POTHOLE", admin, null).statusCode()).isEqualTo(400);
        var inspected = json(send("GET", inspectPath, admin, null), 200);
        assertThat(inspected.path("status").asString()).isEqualTo("PENDING");
        var candidates = send("GET", inspectPath + "/candidates?radiusMeters=50", admin, null);
        assertThat(candidates.statusCode()).isEqualTo(200);
        assertThat(candidates.body()).contains(near).doesNotContain(far, "email", "description");
        assertThat(send("GET", inspectPath + "/candidates?radiusMeters=501", admin, null).statusCode())
                .isEqualTo(400);
        String decisions = "/moderation/reports/" + id + "/decisions";
        var approve = Map.of("status", "REVIEWED", "revision", 0, "reason", "Private review complete");
        assertThat(post(decisions, user, approve).statusCode()).isEqualTo(403);
        assertThat(post(decisions, moderator, approve).statusCode()).isEqualTo(403);
        assertThat(concurrent(() -> post(decisions, admin, approve))).containsExactlyInAnyOrder(200, 409);
        var reviewed = json(send("GET", inspectPath, admin, null), 200);
        assertThat(reviewed.path("status").asString()).isEqualTo("REVIEWED");
        assertThat(reviewed.path("revision").asInt()).isEqualTo(1);
        assertThat(send("GET", pendingPath, admin, null).body()).doesNotContain(id);
        assertThat(post("/moderation/reports/" + near + "/decisions", admin,
                Map.of("status", "REJECTED", "revision", 0, "reason", "Duplicate observation")).statusCode()).isEqualTo(200);
        assertThatThrownBy(() -> runtime.update("""
                UPDATE blindcurve.submitted_reports SET review_feedback = 'Bypass' WHERE id = ?
                """, UUID.fromString(id))).isInstanceOf(DataAccessException.class);
        // Keep this imported draft outside the origin-based candidate test's search radii.
        double draftLongitude = 1.0;
        var geometry = geometryInput("SYNTHETIC_TEST", draftLongitude);
        assertThat(post("/admin/road-geometries", moderator, geometry).statusCode()).isEqualTo(403);
        var imported = json(post("/admin/road-geometries", admin, geometry), 201);
        String geometryId = imported.path("id").asString();
        assertThat(imported.path("status").asString()).isEqualTo("DRAFT");
        assertThatThrownBy(() -> migrator.update("""
                UPDATE blindcurve.road_evidence SET approved_at=now(), valid_until=now()+interval '1 day' WHERE geometry_id=?
                """, UUID.fromString(geometryId))).isInstanceOf(DataAccessException.class);
        assertThat(get("/api/v1/hazard-datasets/current").statusCode()).isEqualTo(401);
        long version = currentDatasetVersion(user);
        UUID hazardId = UUID.randomUUID();
        var publication = publicationInput(geometryId, UUID.randomUUID(), hazardId);
        publication.put("reportId", id);
        assertThat(post("/admin/hazards", moderator, publication).statusCode()).isEqualTo(403);
        assertThat(post("/admin/hazards", admin, publication).statusCode()).isEqualTo(409);
        assertThat(currentDatasetVersion(user)).isEqualTo(version);
        assertThat(send("GET", "/api/v1/road-geometries/" + geometryId, user, null).statusCode()).isEqualTo(404);
        assertThat(send("GET", "/api/v1/hazards/" + hazardId, user, null).statusCode()).isEqualTo(404);
        String draftRegion = "/api/v1/hazards?latitude=0&longitude=" + draftLongitude + "&radiusMeters=500";
        var snapshot = json(send("GET", draftRegion, user, null), 200);
        assertThat(snapshot.path("dataset").path("coverage").asString()).isEqualTo("UNKNOWN");
        assertThat(snapshot.path("dataset").path("version").asLong()).isEqualTo(version);
        assertThat(snapshot.path("hazards")).isEqualTo(JSON.createArrayNode());
        assertThat(snapshot.path("roads")).isEqualTo(JSON.createArrayNode());
        assertThat(send("GET", draftRegion + "&version=" + (version + 1), user, null).statusCode()).isEqualTo(409);
        var changes = datasetChanges(user, version);
        assertThat(changes.path("version").asLong()).isEqualTo(version);
        assertThat(changes.path("refreshRequired").asBoolean()).isFalse();
        assertThat(changes.path("invalidations")).isEqualTo(JSON.createArrayNode());
        assertThat(send("GET", "/api/v1/hazard-datasets/changes?afterVersion=" + (version + 1), user, null)
                .statusCode()).isEqualTo(409);
    }

    @Test
    void publishesOneInformationalPinFromAnApprovedPrivateReport() throws Exception {
        String owner = newUser("USER");
        String other = newUser("USER");
        String moderator = newUser("MODERATOR");
        String admin = newUser("ADMIN");
        String id = field(post("/hazard-reports", owner, reportInput(2.5)), "id");
        String decisions = "/moderation/reports/" + id + "/decisions";
        String publication = "/admin/informational-pins/from-report/" + id;
        String feed = "/api/v1/informational-pins";
        var input = Map.of("expectedRevision", 1, "description", "Independent public wording",
                "validUntil", Instant.now().plusSeconds(3600).toString());
        assertThat(post(publication, owner, input).statusCode()).isEqualTo(403);
        assertThat(post(publication, moderator, input).statusCode()).isEqualTo(403);
        assertThat(post(publication, admin, input).statusCode()).isEqualTo(409);
        assertThat(post(decisions, admin, Map.of("revision", 0, "status", "REVIEWED", "reason", "Private rationale"))
                .statusCode()).isEqualTo(200);
        assertThat(post(publication, admin, Map.of("expectedRevision", 0, "description", "Stale",
                "validUntil", input.get("validUntil"))).statusCode()).isEqualTo(409);
        assertThat(post(publication, admin, Map.of("expectedRevision", 1, "description", "Expired",
                "validUntil", Instant.now().minusSeconds(30).toString())).statusCode()).isEqualTo(400);
        long verifiedVersion = currentDatasetVersion(owner);
        assertThat(concurrent(() -> post(publication, admin, input))).containsExactlyInAnyOrder(200, 409);
        var stored = migrator.queryForMap("""
                SELECT id, report_revision, longitude, action FROM blindcurve.informational_pin_revisions
                WHERE report_id = ? AND revision = 2
                """, UUID.fromString(id));
        String pin = stored.get("id").toString();
        assertThat(stored).containsEntry("report_revision", 1).containsEntry("longitude", 2.5)
                .containsEntry("action", "PUBLISH");
        assertThat(send("GET", feed, other, null).body()).contains(pin, "Independent public wording", "communityReported")
                .doesNotContain(id, "Private rationale", "reportId", "reportRevision");
        assertThat(send("GET", "/api/v1/hazard-reports/" + id, other, null).statusCode()).isEqualTo(404);
        assertThat(send("GET", "/api/v1/hazard-reports/" + id, owner, null).statusCode()).isEqualTo(200);
        assertThat(send("GET", "/api/v1/hazards/" + pin, owner, null).statusCode()).isEqualTo(404);
        var withdrawReview = Map.of("revision", 1, "status", "WITHDRAWN", "reason", "Superseded");
        assertThat(post(decisions, admin, withdrawReview).statusCode()).isEqualTo(409);
        assertThat(post("/admin/informational-pins/" + pin + "/withdraw", admin, Map.of("expectedRevision", 2))
                .statusCode()).isEqualTo(200);
        assertThat(send("GET", feed, owner, null).body()).doesNotContain(pin);
        assertThat(post(publication, admin, input).statusCode()).isEqualTo(409);
        assertThat(post(decisions, admin, withdrawReview).statusCode()).isEqualTo(200);
        assertThat(currentDatasetVersion(owner)).isEqualTo(verifiedVersion);
    }

    @Test
    void universityDemoPublishesOnceWithoutApprovingPrivateReport() throws Exception {
        String owner = newUser("USER");
        String other = newUser("USER");
        String moderator = newUser("MODERATOR");
        String admin = newUser("ADMIN");
        var input = reportInput(2.55);
        input.put("allowDemoPublication", true);
        input.put("description", "Private demo description");
        var privateOnly = reportInput(2.56);
        privateOnly.put("allowDemoPublication", true);
        assertThat(json(post("/hazard-reports", owner, privateOnly), 201).path("demoReport").asBoolean()).isFalse();
        String queue = "/api/v1/moderation/reports?status=ALL&limit=20&offset=0";
        assertThat(send("GET", queue, owner, null).statusCode()).isEqualTo(403);
        assertThat(send("GET", queue, moderator, null).statusCode()).isEqualTo(403);
        assertThat(send("GET", queue, admin, null).statusCode()).isEqualTo(200);
        long verified = currentDatasetVersion(owner);
        var normal = context;
        String url = "jdbc:postgresql://%s:%d/blindcurve".formatted(database.getHost(), database.getMappedPort(5432));
        String pin;
        try (var enabled = (ServletWebServerApplicationContext) new SpringApplicationBuilder(BlindCurveBackendApplication.class)
                .profiles("test", "local")
                .run("--BC_DB_URL=" + url, "--BC_DB_APP_PASSWORD=" + APP_PASSWORD,
                        "--BC_DB_MIGRATION_PASSWORD=" + MIGRATION_PASSWORD,
                        "--BC_MQTT_LEASE_DIR=",
                        "--server.port=0", "--BC_ROUTES_API_KEY=", "--BC_UNIVERSITY_DEMO_ENABLED=true")) {
            context = enabled;
            assertThat(json(post("/hazard-reports", owner, reportInput(2.57)), 201).path("demoReport").asBoolean()).isFalse();
            assertThat(concurrent(() -> post("/hazard-reports", owner, input))).containsExactlyInAnyOrder(200, 201);
            var report = json(post("/hazard-reports", owner, input), 200);
            var changedConsent = new java.util.HashMap<>(input);
            changedConsent.put("allowDemoPublication", false);
            assertThat(post("/hazard-reports", owner, changedConsent).statusCode()).isEqualTo(409);
            assertThat(report.path("demoReport").asBoolean()).isTrue();
            assertThat(report.path("status").asString()).isEqualTo("PENDING");
            assertThat(report.path("revision").asInt()).isZero();
            String reportId = report.path("id").asString();
            var row = migrator.queryForMap("""
                    SELECT id, actor_id, audit_action,
                           extract(epoch FROM (valid_until - changed_at))::double precision AS ttl
                    FROM blindcurve.informational_pin_revisions WHERE demo_report_id = ?
                    """, UUID.fromString(reportId));
            pin = row.get("id").toString();
            assertThat(row).containsEntry("audit_action", "SYSTEM_DEMO_PUBLISH").containsEntry("actor_id", null);
            assertThat((Double) row.get("ttl")).isCloseTo(604800.0, within(10.0));
            assertThat(send("GET", "/api/v1/informational-pins", other, null).body())
                    .contains(pin, "unverifiedDemo", "Unverified community report")
                    .doesNotContain(reportId, "Private demo description");
            assertThat(send("GET", "/api/v1/hazard-reports/" + reportId, other, null).statusCode()).isEqualTo(404);
            assertThat(send("GET", "/api/v1/hazards/" + pin, other, null).statusCode()).isEqualTo(404);
            assertThat(post("/moderation/reports/" + reportId + "/decisions", admin,
                    Map.of("revision", 0, "status", "REVIEWED", "reason", "Demo report is out of scope"))
                    .statusCode()).isEqualTo(409);
            assertThat(post("/admin/informational-pins/" + pin + "/withdraw", owner, Map.of("expectedRevision", 1))
                    .statusCode()).isEqualTo(403);
            assertThat(post("/admin/informational-pins/" + pin + "/withdraw", admin, Map.of("expectedRevision", 1))
                    .statusCode()).isEqualTo(200);
            assertThat(post("/hazard-reports", owner, input).statusCode()).isEqualTo(200);
            assertThat(send("GET", "/api/v1/informational-pins", owner, null).body()).doesNotContain(pin);
            assertThat(currentDatasetVersion(owner)).isEqualTo(verified);
        } finally {
            context = normal;
        }
        assertThat(send("GET", "/api/v1/admin/informational-pins", admin, null).body()).doesNotContain(pin);
    }

    @Test
    void publishesAndWithdrawsWithDisposableApprovalFixture() throws Exception {
        String user = newUser("USER");
        String admin = newUser("ADMIN");
        double longitude = 45.0;
        var draft = json(post("/admin/road-geometries", admin, geometryInput("INDEPENDENT", longitude)), 201);
        String geometryId = draft.path("id").asString();
        UUID evidenceId = UUID.randomUUID();
        UUID hazardId = UUID.randomUUID();
        var input = publicationInput(geometryId, evidenceId, hazardId);
        long baseline = currentDatasetVersion(user);

        assertThat(post("/admin/hazards", admin, input).statusCode()).isEqualTo(409);
        assertThat(currentDatasetVersion(user)).isEqualTo(baseline);
        provisionApprovalFixture(UUID.fromString(geometryId), evidenceId);

        var published = json(post("/admin/hazards", admin, input), 201);
        long revision = published.path("datasetVersion").asLong();
        assertThat(revision).isEqualTo(baseline + 1);
        assertThat(published.path("hazardId").asString()).isEqualTo(hazardId.toString());
        assertThat(currentDatasetVersion(user)).isEqualTo(revision);
        assertThat(datasetChanges(user, baseline).path("refreshRequired").asBoolean()).isTrue();
        String hazardPath = "/api/v1/hazards/" + hazardId;
        String roadPath = "/api/v1/road-geometries/" + geometryId;
        String regionPath = "/api/v1/hazards?latitude=0&longitude=" + longitude + "&radiusMeters=500";
        var hazard = json(send("GET", hazardPath, user, null), 200);
        assertThat(hazard.path("id").asString()).isEqualTo(hazardId.toString());
        assertThat(hazard.path("geometryId").asString()).isEqualTo(geometryId);
        assertThat(hazard.path("revision").asLong()).isEqualTo(revision);
        var road = json(send("GET", roadPath, user, null), 200);
        assertThat(road.path("id").asString()).isEqualTo(geometryId);
        assertThat(road.path("geometrySha256").asString()).matches("[0-9a-f]{64}");
        var snapshot = json(send("GET", regionPath + "&version=" + revision, user, null), 200);
        assertThat(snapshot.path("hazards")).isEqualTo(JSON.createArrayNode().add(hazard));
        assertThat(snapshot.path("roads")).isEqualTo(JSON.createArrayNode().add(road));
        assertThat(snapshot.toString()).doesNotContain("Disposable test fixture");

        String withdrawalPath = "/admin/hazards/" + hazardId + "/withdraw";
        var withdrawal = Map.of("expectedRevision", revision, "reason", "End disposable fixture publication");
        assertThat(post(withdrawalPath, user, withdrawal).statusCode()).isEqualTo(403);
        assertThat(post(withdrawalPath, admin,
                Map.of("expectedRevision", revision + 1, "reason", "Stale fixture request")).statusCode()).isEqualTo(409);
        assertThat(currentDatasetVersion(user)).isEqualTo(revision);
        long withdrawnVersion = json(post(withdrawalPath, admin, withdrawal), 200).path("datasetVersion").asLong();
        assertThat(withdrawnVersion).isEqualTo(revision + 1);
        assertThat(send("GET", hazardPath, user, null).statusCode()).isEqualTo(404);
        assertThat(send("GET", roadPath, user, null).statusCode()).isEqualTo(404);
        assertThat(send("GET", regionPath + "&version=" + revision, user, null).statusCode()).isEqualTo(409);
        var refreshed = json(send("GET", regionPath + "&version=" + withdrawnVersion, user, null), 200);
        assertThat(refreshed.path("hazards")).isEqualTo(JSON.createArrayNode());
        assertThat(refreshed.path("roads")).isEqualTo(JSON.createArrayNode());

        var invalidations = datasetChanges(user, revision);
        assertThat(invalidations.path("version").asLong()).isEqualTo(withdrawnVersion);
        assertThat(invalidations.path("refreshRequired").asBoolean()).isTrue();
        assertThat(invalidations.path("invalidationsTruncated").asBoolean()).isFalse();
        var entries = invalidations.path("invalidations");
        assertThat(entries.isArray()).isTrue();
        assertThat(entries.size()).isEqualTo(1);
        assertThat(entries.path(0).path("hazardId").asString()).isEqualTo(hazardId.toString());
        assertThat(entries.path(0).path("revision").asLong()).isEqualTo(withdrawnVersion);
        assertThat(datasetChanges(user, withdrawnVersion).path("invalidations")).isEqualTo(JSON.createArrayNode());
    }

    private void provisionApprovalFixture(UUID geometryId, UUID evidenceId) {
        // Model the approval seam using invented inputs in this class's disposable database only.
        assertThat(migrator.update("""
                UPDATE blindcurve.road_evidence SET approved_at=now(), valid_until=now()+interval '1 day'
                WHERE geometry_id = ?
                """, geometryId)).isEqualTo(1);
        assertThat(migrator.update("""
                INSERT INTO blindcurve.approved_hazard_evidence
                    (id, geometry_id, geometry_sha256, entry_m, exit_m, directions, private_reference, valid_until)
                SELECT ?, id, geometry_sha256, 90, 190, ARRAY[-1,1], 'Disposable test fixture', now()+interval '1 day'
                FROM blindcurve.road_geometry_versions WHERE id = ?
                """, evidenceId, geometryId)).isEqualTo(1);
    }

    private long currentDatasetVersion(String access) throws Exception {
        var dataset = json(send("GET", "/api/v1/hazard-datasets/current", access, null), 200);
        assertThat(dataset.path("coverage").asString()).isEqualTo("UNKNOWN");
        assertThat(dataset.path("version").isIntegralNumber()).isTrue();
        return dataset.path("version").asLong();
    }

    private JsonNode datasetChanges(String access, long afterVersion) throws Exception {
        return json(send("GET", "/api/v1/hazard-datasets/changes?afterVersion=" + afterVersion, access, null), 200);
    }

    private static Map<String, Object> geometryInput(String sourceKind, double longitude) {
        return Map.of("routeKey", "fixture-" + UUID.randomUUID(), "segmentKey", "fixture", "version", 1,
                "sourceKind", sourceKind, "sourceReference", "Disposable test fixture",
                "licenseReference", "Disposable test fixture", "evidenceReference", "Disposable test fixture",
                "mapErrorMeters", 2, "vertices", List.of(Map.of("latitude", 0, "longitude", longitude),
                        Map.of("latitude", 0, "longitude", longitude + 0.003)));
    }

    private static Map<String, Object> publicationInput(String geometryId, UUID evidenceId, UUID hazardId) {
        return new java.util.HashMap<>(Map.of("geometryId", geometryId, "evidenceId", evidenceId,
                "hazardId", hazardId, "expectedRevision", 0, "entryMeters", 90, "exitMeters", 190,
                "directions", List.of(-1, 1), "validUntil", Instant.now().plusSeconds(600).toString()));
    }

    private static Map<String, Object> reportInput(double longitude) {
        return new java.util.HashMap<>(Map.of("hazardType", "BLIND_TURN", "latitude", 0, "longitude", longitude,
                "horizontalAccuracyMeters", 5, "description", "SYNTHETIC HTTP fixture",
                "observedAt", Instant.now().toString(), "clientReportId", UUID.randomUUID()));
    }

    private List<Integer> concurrent(Callable<HttpResponse<String>> action) throws Exception {
        try (var executor = Executors.newFixedThreadPool(2)) {
            var results = executor.invokeAll(List.of(action, action));
            return List.of(results.getFirst().get().statusCode(), results.getLast().get().statusCode());
        }
    }

    private String newUser(String role) throws Exception {
        String email = freshEmail();
        assertThat(register(email).statusCode()).isEqualTo(201);
        migrator.update("UPDATE blindcurve.accounts SET role=? WHERE email=?", role, email);
        return access(email);
    }

    @Test
    void routePreviewRequiresAuthenticationAndSanitizesUnavailableAndInvalidRequests() throws Exception {
        var request = Map.of("origin", Map.of("latitude", 10, "longitude", 20),
                "destination", Map.of("latitude", 11, "longitude", 21));
        assertThat(json(post("/routes/preview", null, request), 401).path("code").asString())
                .isEqualTo("AUTHENTICATION_REQUIRED");
        String email = freshEmail();
        assertThat(register(email).statusCode()).isEqualTo(201);
        String bearer = access(email);
        var response = post("/routes/preview", bearer, request);
        assertThat(response.statusCode()).isEqualTo(503);
        assertThat(json(response, 503).path("code").asString()).isEqualTo("ROUTES_NOT_CONFIGURED");
        assertThat(response.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(json(post("/admin/hazards", bearer, request), 403).path("code").asString())
                .isEqualTo("ACCOUNT_AUTHORIZATION_DENIED");
        assertThat(post("/routes/preview", bearer, Map.of("origin", Map.of("latitude", 200))).statusCode())
                .isEqualTo(400);
    }

    private String access(String email) throws Exception {
        var response = login(email);
        assertThat(response.statusCode()).isEqualTo(200);
        return field(response, "accessToken");
    }

    private HttpResponse<String> register(String email) throws Exception {
        return post("/auth/register", null, Map.of("email", email, "displayName", "Synthetic account", "password", TEST_PASSWORD));
    }

    private HttpResponse<String> login(String email) throws Exception {
        return post("/auth/login", null, Map.of("email", email, "password", TEST_PASSWORD));
    }

    private static String freshEmail() {
        return UUID.randomUUID() + "@example.test";
    }

    @Test
    void mqttBenchRequiresDistinctAccountsAndBindsCredentialsToTheirExactSessions() throws Exception {
        String ownerEmail = freshEmail();
        assertThat(register(ownerEmail).statusCode()).isEqualTo(201);
        String owner = access(ownerEmail);
        String anotherOwnerSession = access(ownerEmail);
        var peer = freshMqttAccount();
        String peerAccess = peer.path("accessToken").asString();
        assertThat(post(MQTT_SCOPES, null, Map.of("publicKey", MQTT_ORIGIN_KEY)).statusCode()).isEqualTo(401);
        assertThat(post(MQTT_SCOPES, owner, Map.of("publicKey", "bad")).statusCode()).isEqualTo(400);

        var invitation = json(post(MQTT_SCOPES, owner, Map.of("publicKey", MQTT_ORIGIN_KEY)), 201);
        String scope = invitation.path("scope").asString();
        String joinPath = MQTT_SCOPES + "/" + scope + "/join";
        String revokePath = "/api/v1" + MQTT_SCOPES + "/" + scope;
        String credentialsPath = revokePath + "/credentials";
        var permission = Map.of("invitation", invitation.path("invitation").asString(), "publicKey", MQTT_PEER_KEY);
        assertThat(send("GET", credentialsPath, owner, null).statusCode()).isEqualTo(409);
        assertThat(send("GET", credentialsPath, anotherOwnerSession, null).statusCode()).isEqualTo(404);
        assertThat(send("DELETE", revokePath, anotherOwnerSession, null).statusCode()).isEqualTo(404);
        assertThat(post(joinPath, anotherOwnerSession, permission).statusCode()).isEqualTo(409);
        assertThat(post(joinPath, peerAccess, Map.of("invitation", "0".repeat(64), "publicKey", MQTT_PEER_KEY))
                .statusCode()).isEqualTo(404);

        var joined = json(post(joinPath, peerAccess, permission), 200);
        var ownerResponse = send("GET", credentialsPath, owner, null);
        var ownerCredential = json(ownerResponse, 200);
        assertThat(ownerResponse.headers().firstValue("Cache-Control")).contains("no-store");
        assertThat(ownerCredential.path("peerPublicKey").asString()).isEqualTo(MQTT_PEER_KEY);
        assertThat(joined.path("peerPublicKey").asString()).isEqualTo(MQTT_ORIGIN_KEY);
        assertThat(ownerCredential.path("origin").asString()).isEqualTo(joined.path("peerOrigin").asString());
        assertThat(ownerCredential.path("password").asString()).isNotEqualTo(joined.path("password").asString());
        Path lease = leaseDirectory.resolve(scope + ".lease");
        assertThat(lease).exists();
        assertThat(post(joinPath, peerAccess, permission).statusCode()).isEqualTo(404);
        assertThat(send("DELETE", revokePath, peerAccess, null).statusCode()).isEqualTo(204);
        assertThat(lease).doesNotExist();
        assertThat(send("GET", credentialsPath, owner, null).statusCode()).isEqualTo(404);
    }

    @Test
    void mqttBenchRefreshRetainsTheLeaseAndRefreshReuseRevokesIt() throws Exception {
        var owner = freshMqttAccount();
        var peer = freshMqttAccount();
        String oldAccess = owner.path("accessToken").asString();
        var refresh = Map.of("refreshToken", owner.path("refreshToken").asString());
        var invitation = json(post(MQTT_SCOPES, oldAccess, Map.of("publicKey", MQTT_ORIGIN_KEY)), 201);
        String scope = invitation.path("scope").asString();
        var active = json(post(MQTT_SCOPES + "/" + scope + "/join", peer.path("accessToken").asString(),
                Map.of("invitation", invitation.path("invitation").asString(), "publicKey", MQTT_PEER_KEY)), 200);
        var rotated = json(post("/auth/refresh", null, refresh), 200);
        String rotatedAccess = rotated.path("accessToken").asString();
        String credentialsPath = "/api/v1" + MQTT_SCOPES + "/" + scope + "/credentials";
        var recovered = json(send("GET", credentialsPath, rotatedAccess, null), 200);
        assertThat(recovered.path("expiresAt").asLong()).isEqualTo(active.path("expiresAt").asLong());
        assertThat(leaseDirectory.resolve(scope + ".lease")).exists();

        assertThat(post("/auth/refresh", null, refresh).statusCode()).isEqualTo(401);
        assertThat(leaseDirectory.resolve(scope + ".lease")).doesNotExist();
        assertThat(send("GET", credentialsPath, rotatedAccess, null).statusCode()).isEqualTo(401);
        assertThat(send("GET", credentialsPath, peer.path("accessToken").asString(), null).statusCode()).isEqualTo(404);
    }

    @Test
    void mqttBenchJoinRacingLogoutCannotLeaveAnActiveLease() throws Exception {
        var owner = freshMqttAccount();
        var peer = freshMqttAccount();
        String ownerAccess = owner.path("accessToken").asString();
        var invitation = json(post(MQTT_SCOPES, ownerAccess, Map.of("publicKey", MQTT_ORIGIN_KEY)), 201);
        String scope = invitation.path("scope").asString();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var responses = executor.invokeAll(List.<Callable<HttpResponse<String>>>of(
                    () -> post("/auth/logout", null, Map.of("refreshToken", owner.path("refreshToken").asString())),
                    () -> post(MQTT_SCOPES + "/" + scope + "/join", peer.path("accessToken").asString(),
                            Map.of("invitation", invitation.path("invitation").asString(), "publicKey", MQTT_PEER_KEY))));
            assertThat(responses.getFirst().get().statusCode()).isEqualTo(204);
            assertThat(responses.getLast().get().statusCode()).isIn(200, 404);
        }
        assertThat(leaseDirectory.resolve(scope + ".lease")).doesNotExist();
        assertThat(post(MQTT_SCOPES, ownerAccess, Map.of("publicKey", MQTT_ORIGIN_KEY)).statusCode()).isEqualTo(401);
    }

    @Test
    void httpSessionRevocationSurvivesAnUnavailableBrokerGrant() throws Exception {
        var owner = freshMqttAccount();
        var peer = freshMqttAccount();
        String ownerAccess = owner.path("accessToken").asString();
        String peerAccess = peer.path("accessToken").asString();
        var refresh = Map.of("refreshToken", owner.path("refreshToken").asString());
        var invitation = json(post(MQTT_SCOPES, ownerAccess, Map.of("publicKey", MQTT_ORIGIN_KEY)), 201);
        String scope = invitation.path("scope").asString();
        json(post(MQTT_SCOPES + "/" + scope + "/join", peerAccess,
                Map.of("invitation", invitation.path("invitation").asString(), "publicKey", MQTT_PEER_KEY)), 200);
        Path lease = leaseDirectory.resolve(scope + ".lease");
        // A nonempty fixture directory makes removal fail on both Windows and Unix.
        Files.delete(lease);
        Files.createDirectory(lease);
        Path fixture = Files.writeString(lease.resolve("fixture"), "test");
        try {
            assertThat(post("/auth/logout", null, refresh).statusCode()).isEqualTo(503);
            assertThat(post("/auth/refresh", null, refresh).statusCode()).isEqualTo(401);
            assertThat(send("GET", "/api/v1/users/me", ownerAccess, null).statusCode()).isEqualTo(401);
            assertThat(send("GET", "/api/v1" + MQTT_SCOPES + "/" + scope + "/credentials", peerAccess, null)
                    .statusCode()).isEqualTo(404);
        } finally {
            Files.deleteIfExists(fixture);
        }
        assertThat(post("/auth/logout", null, refresh).statusCode()).isEqualTo(204);
        assertThat(lease).doesNotExist();
    }

    private JsonNode freshMqttAccount() throws Exception {
        String email = freshEmail();
        json(register(email), 201);
        return json(login(email), 200);
    }

    private static String field(HttpResponse<String> response, String name) {
        return JSON.readTree(response.body()).path(name).asString();
    }

    private static JsonNode json(HttpResponse<String> response, int expectedStatus) {
        assertThat(response.statusCode()).as("%s %s", response.request().method(), response.uri().getPath())
                .isEqualTo(expectedStatus);
        return JSON.readTree(response.body());
    }

    private HttpResponse<String> post(String path, String access, Map<String, ?> body) throws Exception {
        return send("POST", "/api/v1" + path, access, body);
    }

    private HttpResponse<String> send(String method, String path, String access, Map<String, ?> body) throws Exception {
        int port = context.getWebServer().getPort();
        try (var client = HttpClient.newBuilder().localAddress(requestSource).build()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .timeout(Duration.ofSeconds(15));
            if (access != null) {
                request.header("Authorization", "Bearer " + access);
            }
            if (body == null) {
                request.method(method, HttpRequest.BodyPublishers.noBody());
            } else {
                request.header("Content-Type", "application/json")
                        .method(method, HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)));
            }
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}
