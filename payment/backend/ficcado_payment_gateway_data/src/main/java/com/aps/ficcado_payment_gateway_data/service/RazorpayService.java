package com.aps.ficcado_payment_gateway_data.service;

import com.aps.ficcado_payment_gateway_data.dto.Paise;
import com.aps.ficcado_payment_gateway_data.dto.RazorpayPaymentItem;
import com.aps.ficcado_payment_gateway_data.client.PaymentProviderException;
import com.aps.ficcado_payment_gateway_data.client.RazorpayApiClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Razorpay cryptographic integration service.
 * Handles HMAC-SHA256 signature verification for client payment tokens and incoming webhooks.
 * Generates Razorpay order references and enforces constant-time security checks.
 */
@Slf4j
@Service
public class RazorpayService {

    @Value("${app.razorpay.key-id}")
    private String keyId;

    @Value("${app.razorpay.key-secret}")
    private String keySecret;

    @Value("${app.razorpay.webhook-secret}")
    private String webhookSecret;

    /**
     * Test-only switch: when true, order ids are generated locally instead of calling Razorpay.
     * Must stay false wherever a real Razorpay Checkout is opened, because Checkout rejects
     * order ids that do not exist on Razorpay.
     */
    @Value("${app.razorpay.mock-orders:false}")
    private boolean mockOrders;

    @Autowired
    private RazorpayApiClient razorpayApiClient;

    public String getKeyId() {
        return keyId;
    }

    /**
     * Creates a Razorpay Order via POST /v1/orders and returns its id.
     * The receipt (our transactionId) links the Razorpay order back to payment_transactions.
     */
    public String createOrder(BigDecimal amount, String currency, String receipt) {
        long amountInPaise = Paise.fromRupees(amount);

        if (mockOrders) {
            String orderId = "order_fic_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            log.info("Created MOCK Razorpay order [orderId={}, amountInPaise={}, receipt={}]",
                    orderId, amountInPaise, receipt);
            return orderId;
        }

        if (keyId == null || keyId.isBlank() || keySecret == null || keySecret.isBlank()) {
            throw new PaymentProviderException(
                    "Razorpay is not configured: set RAZORPAY_KEY_ID and RAZORPAY_KEY_SECRET");
        }

        return razorpayApiClient.createOrder(amountInPaise, currency, receipt, Map.of("transactionId", receipt));
    }

    /**
     * The Razorpay method ("upi", "card", ...) of the captured payment for an order, if Razorpay can tell us.
     * Best effort: the sale is still recorded without it, so a lookup failure is logged, not thrown.
     */
    public Optional<String> findPaymentMethod(String razorpayOrderId, String razorpayPaymentId) {
        if (mockOrders || razorpayOrderId == null) {
            return Optional.empty();
        }
        try {
            return razorpayApiClient.fetchPaymentsForOrder(razorpayOrderId).stream()
                    .filter(p -> razorpayPaymentId != null ? razorpayPaymentId.equals(p.getId()) : p.isCaptured())
                    .map(RazorpayPaymentItem::getMethod)
                    .filter(m -> m != null && !m.isBlank())
                    .findFirst();
        } catch (RuntimeException e) {
            log.warn("Could not read the payment method for Razorpay order {}: {}", razorpayOrderId, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Verifies client-side Razorpay payment signature.
     * signature = HmacSHA256(order_id + "|" + payment_id, secret)
     */
    public boolean verifyPaymentSignature(String orderId, String paymentId, String signature) {
        if (orderId == null || paymentId == null || signature == null) {
            return false;
        }

        try {
            String payload = orderId + "|" + paymentId;
            String expectedSignature = calculateHmacSha256(payload, keySecret);
            boolean valid = constantTimeEquals(expectedSignature, signature);
            if (!valid) {
                log.warn("Invalid Razorpay payment signature for orderId={}, paymentId={}", orderId, paymentId);
            }
            return valid;
        } catch (Exception e) {
            log.error("Error verifying Razorpay payment signature: {}", e.getMessage());
            return false;
        }
    }

    /**
     * Verifies Razorpay webhook payload signature.
     * signature = HmacSHA256(raw_payload, webhook_secret)
     */
    public boolean verifyWebhookSignature(String rawPayload, String signature) {
        if (rawPayload == null || signature == null) {
            return false;
        }

        try {
            String expectedSignature = calculateHmacSha256(rawPayload, webhookSecret);
            return constantTimeEquals(expectedSignature, signature);
        } catch (Exception e) {
            log.error("Error verifying Razorpay webhook signature: {}", e.getMessage());
            return false;
        }
    }

    /**
     * Calculates HMAC-SHA256 hash as lower-case hexadecimal string.
     */
    public String calculateHmacSha256(String data, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            SecretKeySpec secretKey = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
            mac.init(secretKey);
            byte[] hash = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new RuntimeException("Failed to calculate HMAC-SHA256 signature", e);
        }
    }

    private boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        byte[] aBytes = a.getBytes(StandardCharsets.UTF_8);
        byte[] bBytes = b.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(aBytes, bBytes);
    }
}
