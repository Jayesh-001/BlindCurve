package com.blindcurve.backend.hazard;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/hazard-reports")
class ReportController {
    private final ReportService reports;

    ReportController(ReportService reports) {
        this.reports = reports;
    }

    @PostMapping
    ResponseEntity<ReportService.Report> submit(Principal principal, @RequestBody ReportService.Input body) {
        var result = reports.submit(owner(principal), body);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.report());
    }

    @GetMapping("/me")
    List<ReportService.Report> mine(Principal principal, @RequestParam(defaultValue = "20") int limit,
                                  @RequestParam(defaultValue = "0") int offset) {
        return reports.forOwner(owner(principal), limit, offset);
    }

    @GetMapping("/{id}")
    ReportService.Report detail(Principal principal, @PathVariable UUID id) {
        return reports.owned(owner(principal), id);
    }

    private static UUID owner(Principal principal) {
        return UUID.fromString(principal.getName());
    }
}
