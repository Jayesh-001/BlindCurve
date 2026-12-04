package com.blindcurve.backend.hazard;

import com.blindcurve.backend.common.error.ApiFailure;
import java.security.Principal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;

class BlindCurveMarksTest {
    private final RecordingJdbc jdbc = new RecordingJdbc();
    private final UUID account = UUID.randomUUID();
    private final Principal principal = account::toString;
    private final BlindCurveMarks.Input googlePin =
            new BlindCurveMarks.Input(30.0, 78.0, null, false, "google-maps-pin");

    @Test
    void disabledCapabilityRejectsGooglePinBeforeWriting() {
        var service = new BlindCurveMarks(jdbc, false);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiFailure.class, () -> service.save(principal, googlePin)).status());
        assertEquals(0, jdbc.writes);
    }

    @Test
    void enabledCapabilityStoresGoogleProvenanceAndUsesExistingDuplicateHandling() {
        var service = new BlindCurveMarks(jdbc, true);
        assertEquals(HttpStatus.CREATED, service.save(principal, googlePin).getStatusCode());
        assertEquals(HttpStatus.OK, service.save(principal, googlePin).getStatusCode());
        assertTrue(jdbc.sql.contains("ON CONFLICT"));
        assertEquals(account, jdbc.args[1]);
        assertEquals("Google Maps pin (provider-authorized)", jdbc.args[4]);
    }

    @Test
    void googleProvenanceCannotBeSubmittedAsIndependent() {
        var service = new BlindCurveMarks(jdbc, true);
        var mislabeled = new BlindCurveMarks.Input(30.0, 78.0, "Survey", true, "google-maps-pin");
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiFailure.class, () -> service.save(principal, mislabeled)).status());
        assertEquals(0, jdbc.writes);
    }
    private static final class RecordingJdbc extends JdbcTemplate {
        int writes;
        String sql;
        Object[] args;

        @Override
        public int update(String sql, Object... args) {
            this.sql = sql;
            this.args = args;
            return writes++ == 0 ? 1 : 0;
        }
    }
}
