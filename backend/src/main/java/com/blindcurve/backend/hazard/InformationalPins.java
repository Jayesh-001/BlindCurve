package com.blindcurve.backend.hazard;

import com.blindcurve.backend.common.error.ApiFailure;
import java.security.Principal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class InformationalPins {
    private static final Set<String> CATEGORIES = Set.of("SHARP_BEND", "HAIRPIN", "BLIND_TURN",
            "LANDSLIDE", "FALLEN_ROCK", "POTHOLE", "ROAD_DAMAGE", "OBSTRUCTION", "POOR_VISIBILITY");
    private static final String LATEST = """
            SELECT DISTINCT ON (id) * FROM blindcurve.informational_pin_revisions
            ORDER BY id, revision DESC
            """;
    private final JdbcClient jdbc;
    private final ReportService reports;
    private final UniversityDemo demo;

    InformationalPins(JdbcClient jdbc, ReportService reports, UniversityDemo demo) {
        this.jdbc = jdbc;
        this.reports = reports;
        this.demo = demo;
    }

    record Input(Double latitude, Double longitude, String category, String description,
                 String source, String evidence, Instant validUntil, Boolean independentSource) {}
    record Revision(Integer expectedRevision) {}
    record Edit(Integer expectedRevision, Input pin) {}
    record ReportPublication(Integer expectedRevision, String description, Instant validUntil) {}
    record Pin(UUID id, int revision, String state, double latitude, double longitude, String category,
               String description, String source, String evidence, Instant validUntil, UUID reportId,
               Integer reportRevision, UUID demoReportId, Instant createdAt) {
        boolean reportLinked() { return reportId != null || demoReportId != null; }
    }
    record PublishedPin(UUID id, String category, double latitude, double longitude, String description,
                        long remainingSeconds, boolean communityReported, boolean unverifiedDemo) {}

    @GetMapping("/informational-pins")
    ResponseEntity<List<PublishedPin>> published() {
        var rows = jdbc.sql("""
                SELECT id, category, latitude, longitude, description,
                       report_id IS NOT NULL OR demo_report_id IS NOT NULL AS community_reported,
                       demo_report_id IS NOT NULL AS unverified_demo,
                       floor(extract(epoch FROM (valid_until - statement_timestamp())))::bigint AS remaining
                FROM (%s) latest WHERE state = 'PUBLISHED' AND valid_until > statement_timestamp()
                AND (:demo OR demo_report_id IS NULL)
                ORDER BY changed_at DESC, id LIMIT 60
                """.formatted(LATEST)).param("demo", demo.enabled()).query((rs, row) -> new PublishedPin(rs.getObject("id", UUID.class),
                rs.getString("category"), rs.getDouble("latitude"), rs.getDouble("longitude"),
                rs.getString("description"), rs.getLong("remaining"), rs.getBoolean("community_reported"),
                rs.getBoolean("unverified_demo"))).list();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(rows);
    }

    @GetMapping("/admin/informational-pins")
    ResponseEntity<List<Pin>> list(@RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "ALL") String status,
            @RequestParam(defaultValue = "ALL") String source,
            @RequestParam(required = false) String category) {
        if (offset < 0 || offset > 100000) throw invalid("Invalid list offset.");
        if (!Set.of("ALL", "DRAFT", "PUBLISHED", "WITHDRAWN", "EXPIRED").contains(status)
                || !Set.of("ALL", "ADMIN", "COMMUNITY").contains(source)
                || category != null && !CATEGORIES.contains(category)) throw invalid("Invalid pin filter.");
        var rows = jdbc.sql("""
                SELECT latest.*, first.changed_at AS created_at FROM (%s) latest
                JOIN blindcurve.informational_pin_revisions first ON first.id = latest.id AND first.revision = 1
                WHERE (:demo OR latest.demo_report_id IS NULL)
                  AND (CAST(:category AS text) IS NULL OR latest.category = :category)
                  AND (:source = 'ALL' OR (:source = 'COMMUNITY') =
                       (latest.report_id IS NOT NULL OR latest.demo_report_id IS NOT NULL))
                  AND (:status = 'ALL' OR :status = CASE
                       WHEN latest.state = 'PUBLISHED' AND latest.valid_until <= statement_timestamp() THEN 'EXPIRED'
                       ELSE latest.state END)
                ORDER BY created_at DESC, latest.id LIMIT 20 OFFSET :offset
                """.formatted(LATEST)).param("demo", demo.enabled()).param("offset", offset)
                .param("source", source).param("status", status).param("category", category)
                .query(InformationalPins::pin).list();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(rows);
    }

    @PostMapping("/admin/informational-pins/{id}")
    @Transactional
    public Pin save(Principal principal, @PathVariable UUID id, @RequestBody Edit request) {
        UUID actor = actor(principal);
        Pin old = currentForWrite(id);
        int revision = revision(request.expectedRevision(), old);
        Input input = request.pin();
        if (input == null || !Boolean.TRUE.equals(input.independentSource()) ||
                !coordinate(input.latitude(), 90) || !coordinate(input.longitude(), 180) ||
                input.category() == null || !CATEGORIES.contains(input.category())) {
            throw invalid("Use valid coordinates, a category and an independent source.");
        }
        if (old != null && old.reportLinked()) {
            if (input.latitude() != old.latitude() || input.longitude() != old.longitude()
                    || !old.category().equals(input.category()) || !old.source().equals(input.source())
                    || !old.evidence().equals(input.evidence())) {
                throw invalid("Report-linked coordinates, category and provenance are fixed.");
            }
        }
        return append(actor, new Pin(id, revision, "DRAFT", input.latitude(), input.longitude(),
                input.category(), required(input.description(), 500), required(input.source(), 250),
                required(input.evidence(), 1000), input.validUntil(), old == null ? null : old.reportId(),
                old == null ? null : old.reportRevision(), old == null ? null : old.demoReportId(),
                old == null ? Instant.now() : old.createdAt()), old == null ? "CREATE" : "EDIT");
    }

    @PostMapping("/admin/informational-pins/from-report/{reportId}")
    @Transactional
    public Pin publishReport(Principal principal, @PathVariable UUID reportId, @RequestBody ReportPublication request) {
        UUID actor = actor(principal);
        lockReportPublication();
        var report = approvedReport(reportId, request.expectedRevision());
        if (jdbc.sql("""
                SELECT EXISTS(SELECT FROM blindcurve.informational_pin_revisions
                    WHERE report_id = :report OR demo_report_id = :report)
                """)
                .param("report", reportId).query(Boolean.class).single()) {
            throw new ApiFailure(HttpStatus.CONFLICT, "This report already has an informational pin history.");
        }
        var description = required(request.description(), 500);
        validateExpiry(request.validUntil());
        var draft = new Pin(UUID.randomUUID(), 1, "DRAFT", report.latitude(), report.longitude(), report.hazardType(),
                description, "Community report", "Approved private review", request.validUntil(), reportId,
                report.revision(), null, Instant.now());
        append(actor, draft, "CREATE");
        return append(actor, next(draft, 2, "PUBLISHED"), "PUBLISH");
    }

    @PostMapping("/admin/informational-pins/{id}/publish")
    @Transactional
    public Pin publish(Principal principal, @PathVariable UUID id, @RequestBody Revision request) {
        UUID actor = actor(principal);
        lockReportPublication();
        return transition(actor, id, request.expectedRevision(), "PUBLISH", "PUBLISHED");
    }

    @PostMapping("/admin/informational-pins/{id}/withdraw")
    @Transactional
    public Pin withdraw(Principal principal, @PathVariable UUID id, @RequestBody Revision request) {
        return transition(actor(principal), id, request.expectedRevision(), "WITHDRAW", "WITHDRAWN");
    }

    private Pin transition(UUID actor, UUID id, Integer expected, String action, String state) {
        Pin old = currentForWrite(id);
        if (old == null) throw new ApiFailure(HttpStatus.NOT_FOUND, "Pin not found.");
        int revision = revision(expected, old);
        if ("PUBLISH".equals(action)) {
            if (!"DRAFT".equals(old.state())) throw conflict();
            if (old.reportId() != null) approvedReport(old.reportId(), old.reportRevision());
            validateExpiry(old.validUntil());
        }
        return append(actor, next(old, revision, state), action);
    }

    private void lockReportPublication() {
        jdbc.sql("SELECT version FROM blindcurve.hazard_dataset FOR UPDATE").query(Long.class).single();
    }

    private ReportService.Report approvedReport(UUID id, Integer expected) {
        var report = reports.review(id);
        if (!"REVIEWED".equals(report.status()) || expected == null || expected != report.revision()) throw conflict();
        return report;
    }

    private static void validateExpiry(Instant expiry) {
        Instant now = Instant.now();
        if (expiry == null || !expiry.isAfter(now.plusSeconds(1)) || expiry.isAfter(now.plus(30, ChronoUnit.DAYS))) {
            throw invalid("Publication needs an expiry within the next 30 days.");
        }
    }

    private static Pin next(Pin previous, int revision, String state) {
        return new Pin(previous.id(), revision, state, previous.latitude(), previous.longitude(), previous.category(),
                previous.description(), previous.source(), previous.evidence(), previous.validUntil(),
                previous.reportId(), previous.reportRevision(), previous.demoReportId(), previous.createdAt());
    }

    private UUID actor(Principal principal) {
        UUID actor = UUID.fromString(principal.getName());
        boolean active = jdbc.sql("""
                SELECT id FROM blindcurve.accounts WHERE id = :id AND role = 'ADMIN' AND status = 'ACTIVE'
                """).param("id", actor).query(UUID.class).optional().isPresent();
        if (!active) throw new ApiFailure(HttpStatus.FORBIDDEN, "Administrator access required.");
        return actor;
    }

    private Pin currentForWrite(UUID id) {
        jdbc.sql("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(CAST(:id AS text), 61204))")
                .param("id", id).query(Integer.class).single();
        var pin = jdbc.sql("""
                SELECT latest.*, first.changed_at AS created_at
                FROM blindcurve.informational_pin_revisions latest
                JOIN blindcurve.informational_pin_revisions first ON first.id = latest.id AND first.revision = 1
                WHERE latest.id = :id ORDER BY latest.revision DESC LIMIT 1
                """).param("id", id).query(InformationalPins::pin).optional().orElse(null);
        if (pin != null && pin.demoReportId() != null && !demo.enabled()) {
            throw new ApiFailure(HttpStatus.NOT_FOUND, "Pin not found.");
        }
        return pin;
    }

    private static int revision(Integer expected, Pin old) {
        if (expected == null || expected != (old == null ? 0 : old.revision()) ||
                (old != null && "WITHDRAWN".equals(old.state()))) throw conflict();
        return expected + 1;
    }

    private Pin append(UUID actor, Pin p, String action) {
        jdbc.sql("""
                INSERT INTO blindcurve.informational_pin_revisions
                (id, revision, action, state, latitude, longitude, category, description, source, evidence, valid_until,
                 actor_id, report_id, report_revision, demo_report_id)
                VALUES (:id, :revision, :action, :state, :lat, :lng, :category, :description, :source, :evidence,
                        CAST(:expiry AS timestamptz), :actor, :report, :report_revision, :demo_report)
                """).param("id", p.id()).param("revision", p.revision()).param("action", action)
                .param("state", p.state()).param("lat", p.latitude()).param("lng", p.longitude())
                .param("category", p.category()).param("description", p.description()).param("source", p.source())
                .param("evidence", p.evidence()).param("expiry", p.validUntil() == null ? null : p.validUntil().toString())
                .param("actor", actor).param("report", p.reportId()).param("report_revision", p.reportRevision())
                .param("demo_report", p.demoReportId()).update();
        return p;
    }

    private static Pin pin(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        var expires = rs.getTimestamp("valid_until");
        return new Pin(rs.getObject("id", UUID.class), rs.getInt("revision"), rs.getString("state"),
                rs.getDouble("latitude"), rs.getDouble("longitude"), rs.getString("category"),
                rs.getString("description"), rs.getString("source"), rs.getString("evidence"),
                expires == null ? null : expires.toInstant(), rs.getObject("report_id", UUID.class),
                rs.getObject("report_revision", Integer.class), rs.getObject("demo_report_id", UUID.class),
                rs.getTimestamp("created_at").toInstant());
    }

    private static boolean coordinate(Double value, double bound) {
        return value != null && Double.isFinite(value) && Math.abs(value) <= bound;
    }

    private static String required(String value, int max) {
        if (value == null || value.isBlank() || value.strip().length() > max || value.indexOf(0) >= 0) {
            throw invalid("Description, source and evidence are required and have length limits.");
        }
        return value.strip();
    }

    private static ApiFailure invalid(String message) { return new ApiFailure(HttpStatus.BAD_REQUEST, message); }
    private static ApiFailure conflict() {
        return new ApiFailure(HttpStatus.CONFLICT, "Pin changed or was withdrawn. Refresh and try again.");
    }
}
