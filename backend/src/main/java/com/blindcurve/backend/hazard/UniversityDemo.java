package com.blindcurve.backend.hazard;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class UniversityDemo {
    private final JdbcTemplate jdbc;
    private final boolean enabled;

    UniversityDemo(JdbcTemplate jdbc, Environment environment,
                   @Value("${BC_UNIVERSITY_DEMO_ENABLED:false}") boolean requested) {
        this.jdbc = jdbc;
        this.enabled = requested && environment.acceptsProfiles(Profiles.of("local & !prod"));
    }

    boolean enabled() { return enabled; }

    // Report insertion and publication commit together. An idempotent replay never republishes.
    boolean publish(UUID owner, ReportService.Report report, Instant now) {
        var accuracy = report.horizontalAccuracyMeters();
        if (!enabled || accuracy == null || accuracy <= 0 || accuracy > 50) return false;
        return jdbc.update("""
                INSERT INTO blindcurve.informational_pin_revisions
                (id, revision, action, state, category, latitude, longitude, description,
                 source, evidence, valid_until, demo_report_id)
                SELECT ?, 1, 'PUBLISH', 'PUBLISHED', ?, ?, ?, 'Unverified community report',
                       'University Demo Mode', 'Original private GPS report', ?, ?
                FROM blindcurve.accounts WHERE id = ? AND status = 'ACTIVE' AND role IN ('USER', 'ADMIN')
                """, UUID.randomUUID(), report.hazardType(), report.latitude(), report.longitude(),
                now.plus(7, ChronoUnit.DAYS).atOffset(ZoneOffset.UTC), report.id(), owner) == 1;
    }
}
