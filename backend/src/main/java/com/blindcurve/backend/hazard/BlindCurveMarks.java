package com.blindcurve.backend.hazard;

import com.blindcurve.backend.common.error.ApiFailure;
import java.security.Principal;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("(local | test) & !prod")
@RequestMapping("/api/v1/blind-curve-marks")
class BlindCurveMarks {
    private final JdbcTemplate jdbc;

    BlindCurveMarks(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping
    ResponseEntity<List<Mark>> list() {
        var marks = jdbc.query("""
                SELECT id, latitude, longitude
                FROM blindcurve.manual_blind_curve_marks
                ORDER BY created_at DESC, id DESC LIMIT 100
                """, (rs, row) -> new Mark(rs.getObject("id", UUID.class),
                        rs.getDouble("latitude"), rs.getDouble("longitude")));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(marks);
    }

    @PostMapping
    ResponseEntity<Void> save(Principal principal, @RequestBody Input input) {
        if (input == null || !Boolean.TRUE.equals(input.independentSource())
                || !ReportService.coordinate(input.latitude(), 90)
                || !ReportService.coordinate(input.longitude(), 180)
                || input.sourceReference() == null || input.sourceReference().isBlank()
                || input.sourceReference().length() > 250 || input.sourceReference().indexOf(0) >= 0) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "Use coordinates and a reference from an independent source.");
        }
        double latitude = input.latitude();
        double longitude = input.longitude();
        if (Math.abs(latitude) == 90) longitude = 0;
        if (longitude == 180) longitude = -180;
        // The uniqueness constraint also covers concurrent submissions and response-loss retries.
        int written = jdbc.update("""
                INSERT INTO blindcurve.manual_blind_curve_marks
                    (id, marker_id, latitude, longitude, source_reference)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (latitude, longitude) DO NOTHING
                """, UUID.randomUUID(), UUID.fromString(principal.getName()), latitude, longitude,
                input.sourceReference().strip());
        return ResponseEntity.status(written == 1 ? HttpStatus.CREATED : HttpStatus.OK)
                .cacheControl(CacheControl.noStore()).build();
    }

    record Input(Double latitude, Double longitude, String sourceReference, Boolean independentSource) {}
    record Mark(UUID id, double latitude, double longitude) {}
}
