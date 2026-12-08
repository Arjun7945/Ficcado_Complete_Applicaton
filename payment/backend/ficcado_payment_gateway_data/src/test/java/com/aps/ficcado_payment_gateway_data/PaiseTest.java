package com.aps.ficcado_payment_gateway_data;

import com.aps.ficcado_payment_gateway_data.dto.Paise;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PaiseTest {

    @Test
    @DisplayName("Phase2-D4: rupees convert to whole paise and back without loss")
    void roundTrip() {
        assertThat(Paise.fromRupees(new BigDecimal("1299.50"))).isEqualTo(129950L);
        assertThat(Paise.fromRupees(new BigDecimal("1299"))).isEqualTo(129900L);
        assertThat(Paise.toRupees(129950L)).isEqualByComparingTo("1299.50");
        assertThat(Paise.toRupees(129950L).scale()).isEqualTo(2);
    }

    @Test
    @DisplayName("Phase2-D4: a fraction of a paisa is rejected, never silently dropped")
    void rejectsFractionsOfAPaisa() {
        assertThatThrownBy(() -> Paise.fromRupees(new BigDecimal("10.005")))
                .isInstanceOf(ArithmeticException.class);
    }
}
