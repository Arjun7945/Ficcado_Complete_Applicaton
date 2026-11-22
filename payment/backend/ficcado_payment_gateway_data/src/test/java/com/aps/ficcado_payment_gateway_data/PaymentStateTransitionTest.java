package com.aps.ficcado_payment_gateway_data;

import com.aps.ficcado_payment_gateway_data.entity.PaymentStatus;
import com.aps.ficcado_payment_gateway_data.entity.PaymentTransaction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PaymentStateTransitionTest {

    @Test
    @DisplayName("VW-032: Verify all 49 state-transition pairs on PaymentStatus")
    void testAll49StateTransitions() {
        for (PaymentStatus from : PaymentStatus.values()) {
            for (PaymentStatus to : PaymentStatus.values()) {
                boolean expected;
                if (from == to) {
                    expected = true; // Idempotent self-transition
                } else {
                    expected = switch (from) {
                        case CREATED -> to == PaymentStatus.PROCESSING || to == PaymentStatus.FAILED || to == PaymentStatus.EXPIRED;
                        case PROCESSING -> to == PaymentStatus.COMPLETED || to == PaymentStatus.REFUND_PENDING || to == PaymentStatus.FAILED || to == PaymentStatus.EXPIRED;
                        case REFUND_PENDING -> to == PaymentStatus.REFUNDED;
                        case COMPLETED, FAILED, REFUNDED, EXPIRED -> false;
                    };
                }

                boolean actual = from.canTransitionTo(to);
                assertEquals(expected, actual, "Transition from " + from + " to " + to + " failed expectation");

                // Also test on PaymentTransaction
                PaymentTransaction tx = PaymentTransaction.builder()
                        .transactionId("FIC-TXN-TRANS-" + from + "-" + to)
                        .razorpayOrderId("order_test")
                        .amount(BigDecimal.valueOf(1000))
                        .customerName("User")
                        .customerEmail("u@ficcado.in")
                        .customerPhone("9876543210")
                        .shippingAddress("Kochi")
                        .orderItemsJson("[]")
                        .paymentStatus(from.name())
                        .build();

                if (expected) {
                    assertDoesNotThrow(() -> tx.transitionTo(to, "valid test transition"),
                            "Transitioning tx from " + from + " to " + to + " should succeed");
                    assertEquals(to.name(), tx.getPaymentStatus());
                } else {
                    IllegalStateException ex = assertThrows(IllegalStateException.class,
                            () -> tx.transitionTo(to, "invalid transition"),
                            "Transitioning tx from " + from + " to " + to + " must throw IllegalStateException");
                    assertTrue(ex.getMessage().contains("Illegal payment status transition"));
                }
            }
        }
    }

    @ParameterizedTest
    @EnumSource(PaymentStatus.class)
    @DisplayName("VW-032: Idempotent self-transitions always succeed for every state")
    void testSelfTransitionsAreAlwaysAllowed(PaymentStatus status) {
        assertTrue(status.canTransitionTo(status), "Self-transition must be permitted for " + status);

        PaymentTransaction tx = PaymentTransaction.builder()
                .transactionId("FIC-TXN-SELF-" + status)
                .paymentStatus(status.name())
                .build();

        assertDoesNotThrow(() -> tx.transitionTo(status, null));
        assertEquals(status.name(), tx.getPaymentStatus());
    }

    @Test
    @DisplayName("VW-032: COMPLETED is terminal and cannot transition to PROCESSING or FAILED")
    void completedCannotTransitionToProcessing() {
        assertFalse(PaymentStatus.COMPLETED.canTransitionTo(PaymentStatus.PROCESSING));
        assertFalse(PaymentStatus.COMPLETED.canTransitionTo(PaymentStatus.FAILED));
        assertFalse(PaymentStatus.COMPLETED.canTransitionTo(PaymentStatus.CREATED));
    }
}

