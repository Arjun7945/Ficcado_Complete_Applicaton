package com.aps.ficcado_payment_gateway_data.guard;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TestDatabaseSafetyGuardTest {

    @Test
    @DisplayName("VW-021: Valid port 5433 test database URL must be accepted")
    void validPort5433UrlAccepted() {
        assertDoesNotThrow(() ->
            TestDatabaseSafetyGuard.validateUrl("jdbc:postgresql://localhost:5433/ficcado_payment_gateway_data_test")
        );
    }

    @Test
    @DisplayName("VW-021: Null or empty URL must not throw")
    void nullOrEmptyUrlIgnored() {
        assertDoesNotThrow(() -> TestDatabaseSafetyGuard.validateUrl(null));
        assertDoesNotThrow(() -> TestDatabaseSafetyGuard.validateUrl(""));
        assertDoesNotThrow(() -> TestDatabaseSafetyGuard.validateUrl("   "));
    }

    @Test
    @DisplayName("VW-021: Port 5432 targeting host must be rejected with IllegalStateException")
    void port5432Rejected() {
        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
            TestDatabaseSafetyGuard.validateUrl("jdbc:postgresql://localhost:5432/ficcado_payment_gateway_data_test")
        );
        assertTrue(ex.getMessage().contains("CRITICAL DATABASE SAFETY GUARD REJECTION"));
        assertTrue(ex.getMessage().contains(":5432"));
    }

    @Test
    @DisplayName("VW-021: Production database name 'ficcado_payment_gateway_data' must be rejected")
    void productionDbNameRejected() {
        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
            TestDatabaseSafetyGuard.validateUrl("jdbc:postgresql://localhost:5433/ficcado_payment_gateway_data")
        );
        assertTrue(ex.getMessage().contains("CRITICAL DATABASE SAFETY GUARD REJECTION"));
        assertTrue(ex.getMessage().contains("ficcado_payment_gateway_data"));
    }
}

