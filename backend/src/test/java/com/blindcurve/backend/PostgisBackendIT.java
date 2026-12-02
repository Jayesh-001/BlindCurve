package com.blindcurve.backend;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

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

import com.blindcurve.backend.hazard.persistence.RoadGeometryCandidates;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PostgisBackendIT {
    private static final String APP_PASSWORD = "synthetic-app-integration-password";
    private static final String MIGRATION_PASSWORD = "synthetic-migration-integration-password";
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
        assertThat(get("/actuator").statusCode()).isEqualTo(404);
        assertThat(get("/actuator/env").statusCode()).isEqualTo(404);
        assertThat(get("/api/v1/hazards").statusCode()).isEqualTo(404);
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
                """, String.class)).containsExactly("1", "2");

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
                WHERE location_source = 'SYNTHETIC_TEST' AND public.ST_SRID(reported_point) = 4326
                """, Double.class);
        assertThat(distance).isCloseTo(1113.19, within(0.5));
        RoadGeometryCandidates candidates = context.getBean(RoadGeometryCandidates.class);
        assertThat(candidates.nearby(0, 0, 1500)).containsExactly(NEAR_LINE);
        assertThat(candidates.nearby(0, 0, 1000)).isEmpty();
        assertThatThrownBy(() -> candidates.nearby(181, 0, 1000)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void createsGistIndexes() {
        assertThat(migrator.queryForList("""
                SELECT indexname FROM pg_indexes
                WHERE schemaname = 'blindcurve' AND indexdef LIKE '%USING gist%'
                """, String.class)).containsExactlyInAnyOrder(
                "community_hazard_reports_point_gix", "road_geometry_versions_centerline_gix",
                "verified_hazard_zones_zone_gix");
    }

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
        int port = context.getWebServer().getPort();
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .timeout(Duration.ofSeconds(10)).GET().build();
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }
}
