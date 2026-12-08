package com.aps.ficcado_payment_gateway_data;

import com.aps.ficcado_payment_gateway_data.client.PaymentProviderException;
import com.aps.ficcado_payment_gateway_data.client.RazorpayApiClient;
import com.aps.ficcado_payment_gateway_data.service.RazorpayService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Real (non-mock) order creation: Razorpay Checkout only opens against an order id that exists on
 * Razorpay, so with mock-orders=false the service must delegate to the Orders API.
 */
class RazorpayServiceOrderCreationTest {

    private RazorpayService service;
    private RazorpayApiClient client;

    @BeforeEach
    void setUp() {
        service = new RazorpayService();
        client = mock(RazorpayApiClient.class);
        ReflectionTestUtils.setField(service, "razorpayApiClient", client);
        ReflectionTestUtils.setField(service, "keyId", "rzp_test_key");
        ReflectionTestUtils.setField(service, "keySecret", "secret");
        ReflectionTestUtils.setField(service, "mockOrders", false);
    }

    @Test
    @DisplayName("createOrder calls the Razorpay Orders API with amount in paise and the transaction id as receipt")
    void delegatesToRazorpayOrdersApi() {
        when(client.createOrder(anyLong(), anyString(), anyString(), anyMap())).thenReturn("order_REAL123");

        String orderId = service.createOrder(new BigDecimal("1499.50"), "INR", "FIC-TXN-1");

        assertEquals("order_REAL123", orderId);
        verify(client).createOrder(149950L, "INR", "FIC-TXN-1", Map.of("transactionId", "FIC-TXN-1"));
    }

    @Test
    @DisplayName("createOrder fails with PaymentProviderException when keys are not configured, never a fake id")
    void refusesWithoutKeys() {
        ReflectionTestUtils.setField(service, "keySecret", "");

        assertThrows(PaymentProviderException.class,
                () -> service.createOrder(BigDecimal.valueOf(100), "INR", "FIC-TXN-2"));
        verifyNoInteractions(client);
    }

    @Test
    @DisplayName("Razorpay failures propagate instead of producing an unpayable order")
    void propagatesProviderFailure() {
        when(client.createOrder(anyLong(), anyString(), anyString(), anyMap()))
                .thenThrow(new PaymentProviderException("Razorpay rejected order creation (HTTP 401)"));

        assertThrows(PaymentProviderException.class,
                () -> service.createOrder(BigDecimal.valueOf(100), "INR", "FIC-TXN-3"));
    }
}
