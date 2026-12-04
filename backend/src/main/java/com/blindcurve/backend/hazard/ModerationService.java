package com.blindcurve.backend.hazard;

import java.util.UUID;

import com.blindcurve.backend.common.error.ApiFailure;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class ModerationService {
    private final ReportService reports;
    private final JdbcTemplate jdbc;

    ModerationService(ReportService reports, JdbcTemplate jdbc) {
        this.reports = reports;
        this.jdbc = jdbc;
    }

    @Transactional
    public ReportService.Report decide(UUID reviewer, UUID id, Decision input) {
        if (input.revision() == null || input.revision() < 0 || input.status() == null
                || input.reason() == null || input.reason().isBlank() || input.reason().length() > 500
                || input.reason().indexOf(0) >= 0) {
            throw ReportService.invalid();
        }
        if (reports.review(id).demoReport()) {
            throw new ApiFailure(HttpStatus.CONFLICT, "Manage the demo publication separately from its private report.");
        }
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT blindcurve.decide_report(?, ?, ?, ?, ?)",
                Boolean.class, id, input.revision(), reviewer, input.status(), input.reason()))) {
            throw new ApiFailure(HttpStatus.CONFLICT, "Report state, revision, or reviewer is ineligible.");
        }
        return reports.review(id);
    }

    record Decision(Integer revision, String status, String reason) {}
}
