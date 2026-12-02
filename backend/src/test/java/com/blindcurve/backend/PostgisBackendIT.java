package com.blindcurve.backend;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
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

    @BeforeAll
    void startBackend() {
        database.start();
        String jdbcUrl = "jdbc:postgresql://%s:%d/blindcurve"
                .formatted(database.getHost(), database.getMappedPort(5432));
        context = (ServletWebServerApplicationContext) new SpringApplicationBuilder(BlindCurveBackendApplication.class)
                .profiles("test")
                .run("--BC_DB_URL=" + jdbcUrl, "--BC_DB_APP_PASSWORD=" + APP_PASSWORD,
                        "--BC_DB_MIGRATION_PASSWORD=" + MIGRATION_PASSWORD,
                        "--server.address=127.0.0.1", "--server.port=0");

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
                """, String.class)).containsExactly("1", "2", "3", "4", "5");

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
        assertThat(register(email).statusCode()).isEqualTo(201);
        assertThat(register(email.toUpperCase(java.util.Locale.ROOT)).statusCode()).isEqualTo(409);
        assertThat(migrator.queryForObject("SELECT password_hash FROM blindcurve.accounts WHERE email = ?",
                String.class, email)).startsWith("$2a$12$").doesNotContain(TEST_PASSWORD);
        assertThatThrownBy(() -> runtime.update("UPDATE blindcurve.accounts SET role='ADMIN' WHERE email=?", email))
                .isInstanceOf(DataAccessException.class);
        assertThat(post("/auth/login", null, Map.of("email", email, "password", "wrong")).statusCode()).isEqualTo(401);
        String access = access(email);
        var profile = send("GET", "/api/v1/users/me", access, null);
        assertThat(profile.statusCode()).isEqualTo(200);
        assertThat(profile.body()).contains(email, "USER").doesNotContain("hash", TEST_PASSWORD);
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
        var session = login(email);
        String token = field(session, "refreshToken");
        assertThat(post("/auth/logout", null, Map.of("refreshToken", token)).statusCode()).isEqualTo(204);
        assertThat(post("/auth/refresh", null, Map.of("refreshToken", token)).statusCode()).isEqualTo(401);
        assertThat(send("GET", "/api/v1/users/me", field(session, "accessToken"), null).statusCode()).isEqualTo(401);
    }

    @Test
    void validatesReportInputAndProtectsIdempotencyAndOwnership() throws Exception {
        String owner = newUser("USER");
        String other = newUser("USER");
        var report = reportInput(0.01);
        assertThat(concurrent(() -> post("/hazard-reports", owner, report))).containsExactlyInAnyOrder(200, 201);
        String id = field(post("/hazard-reports", owner, report), "id");
        assertThat(send("GET", "/api/v1/hazard-reports/" + id, other, null).statusCode()).isEqualTo(404);
        assertThat(send("GET", "/api/v1/hazard-reports/me", owner, null).body()).contains(id);
        assertThat(send("GET", "/api/v1/hazard-reports/me", other, null).body()).isEqualTo("[]");
        report.put("description", "Changed retry");
        assertThat(post("/hazard-reports", owner, report).statusCode()).isEqualTo(409);
        for (var invalid : Map.<String, Object>of("latitude", 91, "horizontalAccuracyMeters", -1,
                "observedAt", "2000-01-01T00:00:00Z", "hazardType", "UNSUPPORTED").entrySet()) {
            var bad = reportInput(0.01);
            bad.put(invalid.getKey(), invalid.getValue());
            assertThat(post("/hazard-reports", owner, bad).statusCode()).isEqualTo(400);
        }
    }

    @Test
    void moderationAndPublicationKeepSyntheticAndPrivateDataOut() throws Exception {
        String user = newUser("USER");
        String moderator = newUser("MODERATOR");
        String admin = newUser("ADMIN");
        String id = field(post("/hazard-reports", user, reportInput(0.01)), "id");
        String near = field(post("/hazard-reports", user, reportInput(0.0101)), "id");
        String far = field(post("/hazard-reports", user, reportInput(0.02)), "id");
        var candidates = send("GET", "/api/v1/moderation/reports/" + id + "/candidates", moderator, null);
        assertThat(candidates.statusCode()).isEqualTo(200);
        assertThat(candidates.body()).contains(near).doesNotContain(far, "email", "description");
        assertThat(send("GET", "/api/v1/moderation/reports/" + id + "/candidates?radiusMeters=501",
                moderator, null).statusCode()).isEqualTo(400);
        String decisions = "/moderation/reports/" + id + "/decisions";
        var enter = Map.of("status", "UNDER_REVIEW", "revision", 0, "reason", "Synthetic test review");
        assertThat(post(decisions, user, enter).statusCode()).isEqualTo(403);
        assertThat(post(decisions, moderator, Map.of("status", "REVIEWED", "revision", 0, "reason", "Test"))
                .statusCode()).isEqualTo(409);
        assertThat(concurrent(() -> post(decisions, moderator, enter))).containsExactlyInAnyOrder(200, 409);
        assertThat(post(decisions, moderator, Map.of("status", "REVIEWED", "revision", 1, "reason", "Test"))
                .statusCode()).isEqualTo(200);
        assertThatThrownBy(() -> runtime.update("""
                UPDATE blindcurve.submitted_reports SET review_feedback = 'Bypass' WHERE id = ?
                """, UUID.fromString(id))).isInstanceOf(DataAccessException.class);
        // Keep this imported draft outside the origin-based candidate test's search radii.
        double draftLongitude = 1.0;
        var geometry = Map.of("routeKey", "phase3b-test", "segmentKey", "synthetic", "version", 1,
                "sourceKind", "SYNTHETIC_TEST", "sourceReference", "Test only", "licenseReference", "Test only",
                "evidenceReference", "Test only", "mapErrorMeters", 2,
                "vertices", List.of(Map.of("latitude", 0, "longitude", draftLongitude),
                        Map.of("latitude", 0, "longitude", draftLongitude + 0.001)));
        assertThat(post("/admin/road-geometries", moderator, geometry).statusCode()).isEqualTo(403);
        var imported = post("/admin/road-geometries", admin, geometry);
        assertThat(imported.statusCode()).isEqualTo(201);
        String geometryId = field(imported, "id");
        assertThatThrownBy(() -> migrator.update("""
                UPDATE blindcurve.road_evidence SET approved_at=now(), valid_until=now()+interval '1 day' WHERE geometry_id=?
                """, UUID.fromString(geometryId))).isInstanceOf(DataAccessException.class);
        assertThat(post("/admin/hazards", admin, Map.of("reportId", id, "geometryId", geometryId,
                "hazardId", UUID.randomUUID(), "expectedRevision", 0, "evidenceId", UUID.randomUUID(),
                "entryMeters", 1, "exitMeters", 10, "directions", List.of(-1, 1),
                "validUntil", Instant.now().plusSeconds(600).toString())).statusCode()).isEqualTo(409);
        String draftRegion = "/api/v1/hazards?latitude=0&longitude=" + draftLongitude + "&radiusMeters=500";
        var snapshot = send("GET", draftRegion + "&version=0", user, null);
        assertThat(snapshot.statusCode()).isEqualTo(200);
        assertThat(snapshot.body()).contains("UNKNOWN", "\"hazards\":[]").doesNotContain("reviewFeedback");
        assertThat(send("GET", draftRegion + "&version=1", user, null).statusCode()).isEqualTo(409);
        assertThat(send("GET", "/api/v1/hazard-datasets/changes?afterVersion=0", user, null).body())
                .contains("\"refreshRequired\":false", "\"invalidations\":[]");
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

    private static String field(HttpResponse<String> response, String name) {
        return JSON.readTree(response.body()).path(name).asString();
    }

    private HttpResponse<String> post(String path, String access, Map<String, ?> body) throws Exception {
        return send("POST", "/api/v1" + path, access, body);
    }

    private HttpResponse<String> send(String method, String path, String access, Map<String, ?> body) throws Exception {
        int port = context.getWebServer().getPort();
        try (var client = HttpClient.newHttpClient()) {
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
