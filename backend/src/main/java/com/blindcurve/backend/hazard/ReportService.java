package com.blindcurve.backend.hazard;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.blindcurve.backend.common.error.ApiFailure;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReportService {
    private static final String FIELDS = """
            id, client_report_id, hazard_type, public.ST_Y(reported_point) AS latitude,
            public.ST_X(reported_point) AS longitude, accuracy_m, description, observed_at,
            created_at, verification_status, review_feedback, review_revision, allow_demo_publication
            """;
    private static final String READ = "SELECT " + FIELDS + """
            , EXISTS (SELECT FROM blindcurve.informational_pin_revisions pin
                      WHERE pin.demo_report_id = submitted_reports.id) AS demo_report
            FROM blindcurve.submitted_reports
            """;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final UniversityDemo demo;

    ReportService(JdbcTemplate jdbc, Clock clock, UniversityDemo demo) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.demo = demo;
    }

    @Transactional
    public Submission submit(UUID owner, Input input) {
        validate(input);
        var existing = findClientReport(owner, input.clientReportId());
        if (existing != null) {
            return replay(existing, input);
        }
        Instant observed = input.observedAt().truncatedTo(ChronoUnit.MICROS);
        Instant now = clock.instant();
        if (observed.isBefore(now.minus(Duration.ofDays(30))) || observed.isAfter(now.plusSeconds(300))) {
            throw invalid();
        }
        var inserted = jdbc.query("""
                INSERT INTO blindcurve.submitted_reports(reporter_id, client_report_id, hazard_type,
                        reported_point, location_source, accuracy_m, description, observed_at, allow_demo_publication)
                VALUES (?, ?, ?, public.ST_SetSRID(public.ST_MakePoint(?, ?), 4326), 'CLIENT_REPORTED', ?, ?, ?, ?)
                ON CONFLICT (reporter_id, client_report_id) DO NOTHING
                RETURNING
                """ + FIELDS + ", false AS demo_report", ReportService::map, owner, input.clientReportId(), input.hazardType(),
                input.longitude(), input.latitude(), input.horizontalAccuracyMeters(), input.description(),
                observed.atOffset(ZoneOffset.UTC), Boolean.TRUE.equals(input.allowDemoPublication()));
        if (!inserted.isEmpty()) {
            var report = inserted.getFirst();
            boolean published = Boolean.TRUE.equals(input.allowDemoPublication()) && demo.publish(owner, report, now);
            return new Submission(published ? owned(owner, report.id()) : report, true);
        }
        return replay(findClientReport(owner, input.clientReportId()), input);
    }

    public List<Report> forOwner(UUID owner, int limit, int offset) {
        page(limit, offset);
        return jdbc.query(READ + " WHERE reporter_id = ? ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                ReportService::map, owner, limit, offset);
    }

    public Report owned(UUID owner, UUID id) {
        return require(jdbc.query(READ + " WHERE reporter_id = ? AND id = ?", ReportService::map, owner, id));
    }

    public List<Report> queue(String status, String category, int limit, int offset) {
        page(limit, offset);
        if (!"ALL".equals(status) && !"OPEN".equals(status)) {
            try {
                Status.valueOf(status);
            } catch (IllegalArgumentException ex) {
                throw invalid();
            }
        }
        if (category != null && !"BLIND_TURN".equals(category)) throw invalid();
        return jdbc.query(READ + " WHERE (? = 'ALL' OR verification_status = ? "
                        + "OR (? = 'OPEN' AND verification_status IN ('PENDING','UNDER_REVIEW','NEEDS_EVIDENCE','REVIEWED','VERIFIED'))) "
                        + "AND (CAST(? AS text) IS NULL OR hazard_type = ?) "
                        + "ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                ReportService::map, status, status, status, category, category, limit, offset);
    }

    public Report review(UUID id) {
        return require(jdbc.query(READ + " WHERE id = ?", ReportService::map, id));
    }

    public List<Candidate> candidates(UUID id, double radius, int limit, int offset) {
        page(limit, offset);
        if (!Double.isFinite(radius) || radius <= 0 || radius > 500) {
            throw invalid();
        }
        review(id);
        return jdbc.query("""
                SELECT r.id, r.observed_at,
                       public.ST_Distance(r.reported_point::public.geography, pivot.reported_point::public.geography) distance
                FROM blindcurve.submitted_reports pivot
                JOIN blindcurve.submitted_reports r ON r.hazard_type = pivot.hazard_type AND r.id <> pivot.id
                WHERE pivot.id = ? AND r.verification_status NOT IN ('REJECTED', 'WITHDRAWN')
                  AND r.observed_at BETWEEN pivot.observed_at - interval '7 days' AND pivot.observed_at + interval '7 days'
                  AND public.ST_DWithin(r.reported_point::public.geography, pivot.reported_point::public.geography, ?)
                ORDER BY distance, r.id LIMIT ? OFFSET ?
                """, (rs, row) -> new Candidate(rs.getObject("id", UUID.class),
                        rs.getDouble("distance"), instant(rs, "observed_at")), id, radius, limit, offset);
    }

    private Report findClientReport(UUID owner, UUID clientId) {
        var rows = jdbc.query(READ + " WHERE reporter_id = ? AND client_report_id = ?",
                ReportService::map, owner, clientId);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    private static Submission replay(Report previous, Input input) {
        if (previous == null || !previous.hazardType().equals(input.hazardType())
                || previous.latitude() != input.latitude() || previous.longitude() != input.longitude()
                || !Objects.equals(previous.horizontalAccuracyMeters(), input.horizontalAccuracyMeters())
                || !Objects.equals(previous.description(), input.description())
                || !previous.observedAt().equals(input.observedAt().truncatedTo(ChronoUnit.MICROS))
                || previous.allowDemoPublication() != Boolean.TRUE.equals(input.allowDemoPublication())) {
            throw new ApiFailure(HttpStatus.CONFLICT, "The client report ID is already in use.");
        }
        return new Submission(previous, false);
    }

    static void validate(Input input) {
        if (!"BLIND_TURN".equals(input.hazardType()) || input.clientReportId() == null || input.observedAt() == null
                || !coordinate(input.latitude(), 90) || !coordinate(input.longitude(), 180)
                || input.horizontalAccuracyMeters() != null && (!Double.isFinite(input.horizontalAccuracyMeters())
                    || input.horizontalAccuracyMeters() <= 0 || input.horizontalAccuracyMeters() > 500)
                || input.description() != null && (input.description().length() > 500 || input.description().contains("\u0000"))) {
            throw invalid();
        }
    }

    static boolean coordinate(Double value, int bound) {
        return value != null && Double.isFinite(value) && Math.abs(value) <= bound;
    }

    static void page(int limit, int offset) {
        if (limit < 1 || limit > 100 || offset < 0 || offset > 10_000) {
            throw invalid();
        }
    }

    private static Report require(List<Report> rows) {
        if (rows.isEmpty()) {
            throw new ApiFailure(HttpStatus.NOT_FOUND, "Report not found.");
        }
        return rows.getFirst();
    }

    private static Report map(ResultSet rs, int row) throws SQLException {
        return new Report(rs.getObject("id", UUID.class), rs.getObject("client_report_id", UUID.class),
                rs.getString("hazard_type"), rs.getDouble("latitude"), rs.getDouble("longitude"),
                rs.getObject("accuracy_m", Double.class), rs.getString("description"), instant(rs, "observed_at"),
                instant(rs, "created_at"), rs.getString("verification_status"), rs.getString("review_feedback"),
                rs.getInt("review_revision"), rs.getBoolean("demo_report"), rs.getBoolean("allow_demo_publication"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    static ApiFailure invalid() {
        return new ApiFailure(HttpStatus.BAD_REQUEST, "Invalid hazard request.");
    }

    enum Status { PENDING, UNDER_REVIEW, NEEDS_EVIDENCE, REVIEWED, REJECTED, VERIFIED, WITHDRAWN }
    record Input(String hazardType, Double latitude, Double longitude, Double horizontalAccuracyMeters,
                 String description, Instant observedAt, UUID clientReportId, Boolean allowDemoPublication) {}
    record Report(UUID id, UUID clientReportId, String hazardType, double latitude, double longitude,
                  Double horizontalAccuracyMeters, String description, Instant observedAt, Instant submittedAt,
                  String status, String reviewFeedback, int revision, boolean demoReport, boolean allowDemoPublication) {}
    record Submission(Report report, boolean created) {}
    record Candidate(UUID id, double distanceMeters, Instant observedAt) {}
}
