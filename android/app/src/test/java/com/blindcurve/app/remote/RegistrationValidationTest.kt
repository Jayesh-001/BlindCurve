package com.blindcurve.app.remote

import org.junit.Assert.*
import org.junit.Test

class RegistrationValidationTest {
    @Test fun matchesPasswordCodePointsAndUtf8Boundary() {
        assertNotNull(registrationValidation("bad", "Fixture", "valid-fixture-password"))
        assertNotNull(registrationValidation("fixture@example.test", " ", "valid-fixture-password"))
        assertEquals(REGISTRATION_PASSWORD_HELP, registrationValidation("fixture@example.test", "Fixture", "😀".repeat(11)))
        assertNull(registrationValidation("fixture@example.test", "Fixture", "😀".repeat(18)))
        assertEquals(REGISTRATION_PASSWORD_HELP, registrationValidation("fixture@example.test", "Fixture", "😀".repeat(19)))
    }

    @Test fun trustsOnlyKnownFieldGuidanceAndKeepsConflictGeneric() {
        val known = """{"detail":"$REGISTRATION_PASSWORD_HELP"}"""
        assertEquals(REGISTRATION_PASSWORD_HELP, registrationError(BackendResponse(400, known)).message)
        assertFalse(registrationError(BackendResponse(400, """{"detail":"private input"}""")).message!!.contains("private input"))
        assertFalse(registrationError(BackendResponse(409, """{"detail":"email exists"}""")).message!!.contains("exists"))
        assertTrue(registrationError(BackendResponse(429, "", 60)).message!!.contains("60 seconds"))
    }
}
