package com.aps.ficcado_payment_gateway_data.config;

import com.aps.ficcado_payment_gateway_data.client.RazorpayApiClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Checks the configured Razorpay keys once at startup and says so loudly in the log.
 * A wrong or revoked key otherwise only shows up when a customer tries to pay.
 * Log only: never blocks startup and never prints the key secret.
 */
@Slf4j
@Component
public class RazorpayKeyCheck {

    private final RazorpayApiClient razorpayApiClient;

    @Value("${app.razorpay.key-id:}")
    private String keyId;

    @Value("${app.razorpay.mock-orders:false}")
    private boolean mockOrders;

    public RazorpayKeyCheck(RazorpayApiClient razorpayApiClient) {
        this.razorpayApiClient = razorpayApiClient;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void checkOnStartup() {
        check();
    }

    /** @return true when Razorpay accepted the keys (or the check does not apply). */
    public boolean check() {
        if (mockOrders) {
            return true;
        }
        if (keyId == null || keyId.isBlank()) {
            log.error("Razorpay key id is not configured: set RAZORPAY_KEY_ID / RAZORPAY_KEY_SECRET in "
                    + "infra/env/razorpay.env and restart the Payment backend. Checkout will fail until then.");
            return false;
        }
        String maskedKey = mask(keyId);
        try {
            int status = razorpayApiClient.verifyCredentials();
            if (status >= 200 && status < 300) {
                log.info("Razorpay credentials OK ({}, {} mode)", maskedKey,
                        keyId.startsWith("rzp_live_") ? "LIVE" : "TEST");
                return true;
            }
            log.error("Razorpay rejected key {} (HTTP {}): update infra/env/razorpay.env and restart the "
                    + "Payment backend. Checkout will fail until then.", maskedKey, status);
            return false;
        } catch (Exception e) {
            log.warn("Could not reach Razorpay to verify key {}: {}", maskedKey, e.getMessage());
            return false;
        }
    }

    /** rzp_test_AbCdEf123456 -> rzp_test_AbCd… */
    static String mask(String keyId) {
        int prefixEnd = keyId.startsWith("rzp_") ? keyId.indexOf('_', 4) + 1 : 0;
        int visible = Math.min(keyId.length(), prefixEnd + 4);
        return keyId.substring(0, visible) + "…";
    }
}
