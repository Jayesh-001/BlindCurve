package com.blindcurve.backend.hazard;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/moderation/reports")
class ModerationController {
    private final ReportService reports;
    private final ModerationService moderation;

    ModerationController(ReportService reports, ModerationService moderation) {
        this.reports = reports;
        this.moderation = moderation;
    }

    @GetMapping
    List<ReportService.Report> queue(@RequestParam(defaultValue = "PENDING") String status,
            @RequestParam(required = false) String category,
            @RequestParam(defaultValue = "20") int limit, @RequestParam(defaultValue = "0") int offset) {
        return reports.queue(status, category, limit, offset);
    }

    @GetMapping("/{id}")
    ReportService.Report inspect(@PathVariable UUID id) {
        return reports.review(id);
    }

    @GetMapping("/{id}/candidates")
    List<ReportService.Candidate> candidates(@PathVariable UUID id,
            @RequestParam(defaultValue = "50") double radiusMeters,
            @RequestParam(defaultValue = "20") int limit, @RequestParam(defaultValue = "0") int offset) {
        return reports.candidates(id, radiusMeters, limit, offset);
    }

    @PostMapping("/{id}/decisions")
    ReportService.Report decide(Principal principal, @PathVariable UUID id, @RequestBody ModerationService.Decision body) {
        return moderation.decide(UUID.fromString(principal.getName()), id, body);
    }
}
