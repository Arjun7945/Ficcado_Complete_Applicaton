package com.aps.ficcado_crm_backend.guard;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestDatabaseSafetyGuardTest {

    @ParameterizedTest
    @ValueSource(strings = {
        "jdbc:postgresql://localhost:5432/ficcado_data",
        "jdbc:postgresql://127.0.0.1:5432/ficcado_data",
        "jdbc:postgresql://localhost:5432/ficcado_data_test",
        "jdbc:postgresql://localhost:5432/any_db",
        "jdbc:postgresql://remote-host:5432/db"
    })
    @DisplayName("VW-001 Guard: Rejects any URL targeting port 5432")
    void shouldRejectPort5432(String url) {
        assertThatThrownBy(() -> TestDatabaseSafetyGuard.validateUrl(url))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("targets production host port 5432");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "jdbc:postgresql://localhost:5433/ficcado_data",
        "jdbc:postgresql://127.0.0.1:5433/ficcado_data",
        "jdbc:postgresql://localhost:5433/ficcado_data?sslmode=disable",
        "jdbc:postgresql://localhost:5433/ficcado_data;currentSchema=public"
    })
    @DisplayName("VW-001 Guard: Rejects any URL targeting production DB name ficcado_data even on port 5433")
    void shouldRejectProductionDbName(String url) {
        assertThatThrownBy(() -> TestDatabaseSafetyGuard.validateUrl(url))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("targets the production database name 'ficcado_data'");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "jdbc:postgresql://localhost:5433/ficcado_data_test",
        "jdbc:postgresql://127.0.0.1:5433/ficcado_data_test",
        "jdbc:postgresql://localhost:5433/ficcado_data_test?sslmode=disable",
        "jdbc:postgresql://localhost:5433/ficcado_data_test;currentSchema=public"
    })
    @DisplayName("VW-001 Guard: Permits valid test database on port 5433")
    void shouldPermitTestDatabase(String url) {
        assertThatCode(() -> TestDatabaseSafetyGuard.validateUrl(url))
            .doesNotThrowAnyException();
    }
}

