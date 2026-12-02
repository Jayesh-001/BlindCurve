package com.blindcurve.backend.hazard;

import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import com.blindcurve.backend.common.error.ApiFailure;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class PublicationService {
    private static final Duration SNAPSHOT_LIFETIME = Duration.ofMinutes(15);
    private static final String ACTIVE = """
            FROM blindcurve.hazard_publications h JOIN blindcurve.approved_road_versions g ON g.id = h.geometry_id
            WHERE h.retired_version IS NULL AND h.valid_until > ? AND g.valid_until > ?
            """;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    PublicationService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public GeometryDraft importRoad(UUID actor, GeometryInput input) {
        if (!key(input.routeKey()) || !key(input.segmentKey()) || input.version() == null || input.version() < 1
                || !List.of("INDEPENDENT", "SYNTHETIC_TEST").contains(input.sourceKind() == null ? "" : input.sourceKind())
                || !evidence(input.sourceReference()) || !evidence(input.licenseReference())
                || !evidence(input.evidenceReference()) || input.mapErrorMeters() == null
                || !Double.isFinite(input.mapErrorMeters()) || input.mapErrorMeters() < 0 || input.mapErrorMeters() > 25) {
            throw ReportService.invalid();
        }
        RoadShape shape = new RoadShape(input.vertices());
        try {
            UUID id = jdbc.queryForObject("""
                    WITH candidate AS (SELECT public.ST_GeomFromText(?, 4326) AS line)
                    INSERT INTO blindcurve.road_imports(route_key, segment_key, version_number, source_kind,
                            source_reference, license_reference, geometry_sha256, centerline)
                    SELECT ?, ?, ?, ?, ?, ?, encode(sha256(public.ST_AsEWKB(line, 'XDR')), 'hex'), line
                    FROM candidate WHERE public.ST_IsSimple(line) AND public.ST_IsValid(line)
                    RETURNING id
                    """, (rs, row) -> rs.getObject(1, UUID.class), shape.wkt(), input.routeKey(), input.segmentKey(),
                    input.version(), input.sourceKind(), input.sourceReference(), input.licenseReference());
            jdbc.update("""
                    INSERT INTO blindcurve.road_evidence(geometry_id, source_kind, imported_by, evidence_reference,
                            map_error_m, length_m) VALUES (?, ?, ?, ?, ?, ?)
                    """, id, input.sourceKind(), actor, input.evidenceReference(), input.mapErrorMeters(), shape.length());
            return new GeometryDraft(id, "DRAFT");
        } catch (DuplicateKeyException ex) {
            throw conflict("That road version already exists.");
        } catch (org.springframework.dao.EmptyResultDataAccessException ex) {
            throw ReportService.invalid();
        }
    }

    @Transactional
    public Published publish(UUID actor, HazardInput input) {
        if (input.geometryId() == null || input.evidenceId() == null || input.hazardId() == null
                || input.expectedRevision() == null || input.expectedRevision() < 0
                || !validStations(input.entryMeters(), input.exitMeters())
                || input.directions() == null || input.directions().isEmpty() || input.directions().size() > 2
                || input.directions().stream().anyMatch(d -> d == null || d != -1 && d != 1)
                || input.directions().stream().distinct().count() != input.directions().size()
                || input.validUntil() == null) {
            throw ReportService.invalid();
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Instant validUntil = input.validUntil().truncatedTo(ChronoUnit.MICROS);
        if (!validUntil.isAfter(now) || validUntil.isAfter(now.plus(Duration.ofDays(30)))) {
            throw ReportService.invalid();
        }

        long version = advance(now);
        Integer[] directions = input.directions().stream().sorted().toArray(Integer[]::new);
        double from = input.entryMeters() - (input.directions().contains(1) ? 80 : 0);
        double to = input.exitMeters() + (input.directions().contains(-1) ? 80 : 0);
        var reviewedRoad = jdbc.query("""
                SELECT public.ST_AsText(g.centerline, 17)
                FROM blindcurve.approved_road_versions g
                JOIN blindcurve.approved_hazard_evidence e ON e.geometry_id = g.id
                WHERE g.id = ? AND g.valid_until >= ? AND g.length_m >= ?
                    AND e.id = ? AND e.geometry_sha256 = g.geometry_sha256
                    AND e.entry_m = ? AND e.exit_m = ?
                    AND e.directions = string_to_array(?, ',')::integer[]
                    AND e.approved_at <= ? AND e.valid_until >= ?
                """, (rs, row) -> rs.getString(1), input.geometryId(), utc(validUntil), to, input.evidenceId(),
                input.entryMeters(), input.exitMeters(), String.join(",", Arrays.stream(directions).map(String::valueOf).toList()),
                utc(now), utc(validUntil));
        if (reviewedRoad.isEmpty() || from < 0) {
            throw conflict("Approved independent geometry and matching directional hazard evidence are required.");
        }
        if (input.reportId() != null && !Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT FROM blindcurve.submitted_reports WHERE id = ? AND verification_status = 'REVIEWED')
                """, Boolean.class, input.reportId()))) {
            throw conflict("An associated report must be reviewed.");
        }
        UUID id = input.hazardId();
        if (input.expectedRevision() == 0) {
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    SELECT EXISTS(SELECT FROM blindcurve.hazard_publications WHERE hazard_id = ?)
                    """, Boolean.class, id))) {
                throw conflict("Hazard ID already exists. Fetch its current revision.");
            }
        } else {
            retire(actor, id, input.expectedRevision(), version, "Replaced by a new publication revision.");
        }
        String footprint = RoadShape.fromWkt(reviewedRoad.getFirst()).footprint(from, to);
        jdbc.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO blindcurve.hazard_publications(version, hazard_id, geometry_id, report_id, publisher_id,
                        evidence_id, entry_m, exit_m, directions, published_at, valid_until, approach_footprint)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, public.ST_GeomFromText(?, 4326))
                    """);
            statement.setLong(1, version);
            statement.setObject(2, id);
            statement.setObject(3, input.geometryId());
            statement.setObject(4, input.reportId());
            statement.setObject(5, actor);
            statement.setObject(6, input.evidenceId());
            statement.setDouble(7, input.entryMeters());
            statement.setDouble(8, input.exitMeters());
            statement.setArray(9, connection.createArrayOf("integer", directions));
            statement.setObject(10, utc(now));
            statement.setObject(11, utc(validUntil));
            statement.setString(12, footprint);
            return statement;
        });
        return new Published(id, version);
    }

    @Transactional
    public Published withdraw(UUID actor, UUID id, Long expectedRevision, String reason) {
        if (!evidence(reason) || expectedRevision == null || expectedRevision <= 0) {
            throw ReportService.invalid();
        }
        long version = advance(clock.instant());
        retire(actor, id, expectedRevision, version, reason);
        return new Published(id, version);
    }

    public Dataset current() {
        Instant now = clock.instant();
        return jdbc.queryForObject("SELECT version, changed_at FROM blindcurve.hazard_dataset",
                (rs, row) -> new Dataset(rs.getLong("version"), instant(rs, "changed_at"), now, "UNKNOWN"));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Changes changes(long afterVersion) {
        long current = current().version();
        if (afterVersion < 0 || afterVersion > current) {
            throw conflict("Unsupported dataset version. Retrieve a new full snapshot.");
        }
        var retired = jdbc.query("""
                SELECT hazard_id, retired_version FROM blindcurve.hazard_publications
                WHERE retired_version > ? ORDER BY retired_version, hazard_id LIMIT 101
                """, (rs, row) -> new Invalidation(rs.getObject(1, UUID.class), rs.getLong(2)), afterVersion);
        return new Changes(current, current != afterVersion, retired.size() > 100,
                retired.size() > 100 ? List.of() : retired);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Snapshot regional(Double latitude, Double longitude, double radius, int limit, Long expectedVersion) {
        if (!ReportService.coordinate(latitude, 90) || !ReportService.coordinate(longitude, 180)
                || !Double.isFinite(radius) || radius <= 0 || radius > 20_000 || limit < 1 || limit > 10
                || expectedVersion != null && expectedVersion < 0) {
            throw ReportService.invalid();
        }
        Dataset dataset = current();
        if (expectedVersion != null && expectedVersion != dataset.version()) {
            throw conflict("Dataset version changed. Retrieve a new full snapshot.");
        }
        var now = utc(dataset.snapshotAt());
        List<Hazard> hazards = jdbc.query("""
                SELECT h.version, h.hazard_id, h.geometry_id, h.entry_m, h.exit_m, h.directions, h.published_at,
                       h.valid_until, h.evidence_id
                """ + ACTIVE + """
                AND public.ST_DWithin(h.approach_footprint::public.geography,
                    public.ST_SetSRID(public.ST_MakePoint(?, ?), 4326)::public.geography, ?)
                ORDER BY h.hazard_id LIMIT ?
                """, PublicationService::hazard, now, now, longitude, latitude, radius, limit + 1);
        if (hazards.size() > limit) {
            throw new ApiFailure(HttpStatus.UNPROCESSABLE_CONTENT, "Snapshot exceeds the limit. Narrow the region.");
        }
        Instant validUntil = dataset.snapshotAt().plus(SNAPSHOT_LIFETIME);
        for (Hazard hazard : hazards) {
            if (hazard.validUntil().isBefore(validUntil)) {
                validUntil = hazard.validUntil();
            }
        }
        List<Road> roads = hazards.stream().map(Hazard::geometryId).distinct().map(id -> roadAt(id, now)).toList();
        return new Snapshot(dataset, validUntil, latitude, longitude, radius, hazards, roads);
    }

    public Hazard detail(UUID id) {
        var now = utc(clock.instant());
        var result = jdbc.query("""
                SELECT h.version, h.hazard_id, h.geometry_id, h.entry_m, h.exit_m, h.directions, h.published_at,
                       h.valid_until, h.evidence_id
                """ + ACTIVE + " AND h.hazard_id = ?", PublicationService::hazard, now, now, id);
        return require(result);
    }

    public Road road(UUID id) {
        return roadAt(id, utc(clock.instant()));
    }

    private Road roadAt(UUID id, OffsetDateTime now) {
        var rows = jdbc.query("""
                SELECT g.id, g.route_key, g.segment_key, g.version_number, g.geometry_sha256, g.map_error_m,
                       encode(public.ST_AsEWKB(g.centerline, 'XDR'), 'hex') AS ewkb,
                       public.ST_AsText(g.centerline, 17) AS wkt
                """ + ACTIVE + " AND g.id = ? LIMIT 1", (rs, row) -> {
                    RoadShape shape = RoadShape.fromWkt(rs.getString("wkt"));
                    return new Road(id, rs.getString("route_key"), rs.getString("segment_key"),
                            rs.getInt("version_number"), "INDEPENDENT", rs.getString("geometry_sha256"),
                            rs.getString("ewkb"), rs.getDouble("map_error_m"),
                            shape.origin(), shape.vertices());
                }, now, now, id);
        return require(rows);
    }

    private long advance(Instant now) {
        return jdbc.queryForObject("""
                UPDATE blindcurve.hazard_dataset SET version = version + 1, changed_at = ?
                WHERE singleton RETURNING version
                """, Long.class, utc(now));
    }

    private void retire(UUID actor, UUID id, long expectedRevision, long version, String reason) {
        if (jdbc.update("""
                UPDATE blindcurve.hazard_publications SET retired_version = ?, retired_by = ?, retired_reason = ?
                WHERE hazard_id = ? AND version = ? AND retired_version IS NULL
                """, version, actor, reason, id, expectedRevision) != 1) {
            throw conflict("Hazard revision changed or is no longer published.");
        }
    }

    private static Hazard hazard(ResultSet rs, int row) throws SQLException {
        Array directions = rs.getArray("directions");
        try {
            return new Hazard(rs.getObject("hazard_id", UUID.class), rs.getLong("version"),
                    rs.getObject("geometry_id", UUID.class), "BLIND_TURN", "VERIFIED",
                    rs.getDouble("entry_m"), rs.getDouble("exit_m"), Arrays.asList((Integer[]) directions.getArray()),
                    instant(rs, "published_at"), instant(rs, "valid_until"), rs.getObject("evidence_id", UUID.class));
        } finally {
            directions.free();
        }
    }

    private static <T> T require(List<T> rows) {
        if (rows.isEmpty()) {
            throw new ApiFailure(HttpStatus.NOT_FOUND, "Published resource not found.");
        }
        return rows.getFirst();
    }

    private static boolean key(String value) {
        return value != null && value.matches("[A-Za-z0-9_-]{1,80}");
    }

    private static boolean evidence(String value) {
        return value != null && !value.isBlank() && value.length() <= 500 && !value.codePoints().anyMatch(Character::isISOControl);
    }

    private static boolean validStations(Double entry, Double exit) {
        return entry != null && exit != null && Double.isFinite(entry) && Double.isFinite(exit)
                && entry >= 0 && exit > entry;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static OffsetDateTime utc(Instant value) {
        return value.atOffset(ZoneOffset.UTC);
    }

    private static ApiFailure conflict(String detail) {
        return new ApiFailure(HttpStatus.CONFLICT, detail);
    }

    record GeometryInput(String routeKey, String segmentKey, Integer version, String sourceKind, String sourceReference,
                         String licenseReference, String evidenceReference, Double mapErrorMeters,
                         List<RoadShape.Point> vertices) {}
    record GeometryDraft(UUID id, String status) {}
    record HazardInput(UUID hazardId, Long expectedRevision, UUID geometryId, UUID reportId, UUID evidenceId,
                       Double entryMeters, Double exitMeters, List<Integer> directions, Instant validUntil) {}
    record Published(UUID hazardId, long datasetVersion) {}
    record Dataset(long version, Instant changedAt, Instant snapshotAt, String coverage) {}
    record Changes(long version, boolean refreshRequired, boolean invalidationsTruncated, List<Invalidation> invalidations) {}
    record Invalidation(UUID hazardId, long revision) {}
    record Snapshot(Dataset dataset, Instant validUntil, double latitude, double longitude, double radiusMeters,
                    List<Hazard> hazards, List<Road> roads) {}
    record Hazard(UUID id, long revision, UUID geometryId, String hazardType, String verificationStatus,
                  double entryMeters, double exitMeters, List<Integer> directions, Instant publishedAt,
                  Instant validUntil, UUID evidenceId) {}
    record Road(UUID id, String routeKey, String segmentKey, int version, String sourceKind,
                String geometrySha256, String geometryEwkbHex, double mapErrorMeters,
                RoadShape.Point origin, List<RoadShape.Vertex> vertices) {}
}
