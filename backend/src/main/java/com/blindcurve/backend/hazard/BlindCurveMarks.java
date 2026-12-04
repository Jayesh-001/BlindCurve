package com.blindcurve.backend.hazard;

import com.blindcurve.backend.common.error.ApiFailure;
import java.security.Principal;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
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
    private static final String GOOGLE_PIN = "google-maps-pin";
    private final JdbcTemplate jdbc;
    private final boolean googlePinPersistence;

    BlindCurveMarks(JdbcTemplate jdbc,
                    @Value("${BC_GOOGLE_MAP_PIN_PERSISTENCE:false}") boolean googlePinPersistence) {
        this.jdbc = jdbc;
        this.googlePinPersistence = googlePinPersistence;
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
        if (input == null || !ReportService.coordinate(input.latitude(), 90)
                || !ReportService.coordinate(input.longitude(), 180)) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "Use a valid latitude and longitude.");
        }
        String sourceReference = sourceReference(input);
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
                sourceReference);
        return ResponseEntity.status(written == 1 ? HttpStatus.CREATED : HttpStatus.OK)
                .cacheControl(CacheControl.noStore()).build();
    }

    private String sourceReference(Input input) {
        if (GOOGLE_PIN.equals(input.coordinateSource()) && Boolean.FALSE.equals(input.independentSource())) {
            if (!googlePinPersistence) {
                throw new ApiFailure(HttpStatus.FORBIDDEN, "Google Maps pins are preview-only.");
            }
            return "Google Maps pin (provider-authorized)";
        }
        if (input.coordinateSource() != null || !Boolean.TRUE.equals(input.independentSource())
                || input.sourceReference() == null || input.sourceReference().isBlank()
                || input.sourceReference().length() > 250 || input.sourceReference().indexOf(0) >= 0) {
            throw new ApiFailure(HttpStatus.BAD_REQUEST, "Use coordinates and a reference from an independent source.");
        }
        return input.sourceReference().strip();
    }

    record Input(Double latitude, Double longitude, String sourceReference, Boolean independentSource,
                 String coordinateSource) {}
    record Mark(UUID id, double latitude, double longitude) {}
}
