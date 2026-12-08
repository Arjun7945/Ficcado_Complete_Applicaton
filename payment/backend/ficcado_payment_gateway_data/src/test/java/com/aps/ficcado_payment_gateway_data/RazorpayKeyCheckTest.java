package com.aps.ficcado_payment_gateway_data;

import com.aps.ficcado_payment_gateway_data.client.PaymentProviderException;
import com.aps.ficcado_payment_gateway_data.client.RazorpayApiClient;
import com.aps.ficcado_payment_gateway_data.config.RazorpayKeyCheck;
import com.aps.ficcado_payment_gateway_data.exception.GlobalExceptionHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RazorpayKeyCheckTest {

    private RazorpayKeyCheck keyCheck(RazorpayApiClient client, String keyId, boolean mockOrders) {
        RazorpayKeyCheck check = new RazorpayKeyCheck(client);
        ReflectionTestUtils.setField(check, "keyId", keyId);
        ReflectionTestUtils.setField(check, "mockOrders", mockOrders);
        return check;
    }

    @Test
    @DisplayName("Accepted keys (HTTP 200) pass the startup check")
    void acceptedKeysPass() {
        RazorpayApiClient client = mock(RazorpayApiClient.class);
        when(client.verifyCredentials()).thenReturn(200);
        assertTrue(keyCheck(client, "rzp_test_Abcdef123", false).check());
    }

    @Test
    @DisplayName("Revoked or wrong keys (HTTP 401) fail the startup check")
    void rejectedKeysFail() {
        RazorpayApiClient client = mock(RazorpayApiClient.class);
        when(client.verifyCredentials()).thenReturn(401);
        assertFalse(keyCheck(client, "rzp_test_Abcdef123", false).check());
    }

    @Test
    @DisplayName("Mock-order mode (tests) never calls Razorpay")
    void mockModeSkipsCheck() {
        RazorpayApiClient client = mock(RazorpayApiClient.class);
        assertTrue(keyCheck(client, "rzp_test_mock_key", true).check());
        verifyNoInteractions(client);
    }

    @Test
    @DisplayName("Missing key id fails without calling Razorpay")
    void missingKeyFails() {
        RazorpayApiClient client = mock(RazorpayApiClient.class);
        assertFalse(keyCheck(client, "", false).check());
        verifyNoInteractions(client);
    }

    @Test
    @DisplayName("PaymentProviderException maps to 503 (passed through by nginx) with a customer-facing error")
    void providerFailureMapsTo503() {
        ResponseEntity<Map<String, Object>> resp = new GlobalExceptionHandler()
                .handlePaymentProvider(new PaymentProviderException("Razorpay rejected order creation (HTTP 401)"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, resp.getStatusCode());
        assertEquals(false, resp.getBody().get("success"));
        assertNotNull(resp.getBody().get("error"));
    }
}
