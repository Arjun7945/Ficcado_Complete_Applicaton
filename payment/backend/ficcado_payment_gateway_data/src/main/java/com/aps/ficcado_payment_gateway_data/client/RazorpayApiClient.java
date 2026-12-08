package com.aps.ficcado_payment_gateway_data.client;

import com.aps.ficcado_payment_gateway_data.dto.RazorpayPaymentItem;
import com.aps.ficcado_payment_gateway_data.dto.RazorpayRefundResult;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Razorpay API Client Interface (Part 2 Phase P2-8).
 * Provides HTTP operations for payment status inspection, refund initiation, and refund inquiry.
 */
public interface RazorpayApiClient {

    /**
     * Creates a Razorpay Order (POST /v1/orders) and returns its id (order_XXXX).
     * Checkout can only be opened against an order that exists on Razorpay.
     */
    String createOrder(long amountInPaise, String currency, String receipt, Map<String, String> notes);

    /**
     * Makes one cheap authenticated call (GET /v1/orders?count=1) and returns its HTTP status
     * (200 = keys accepted, 401 = rejected). Throws if Razorpay cannot be reached at all.
     */
    int verifyCredentials();

    List<RazorpayPaymentItem> fetchPaymentsForOrder(String razorpayOrderId);

    RazorpayRefundResult initiateRefund(String paymentId, BigDecimal amount, String note);

    String fetchRefundStatus(String refundId);

    CircuitBreaker getCircuitBreaker();

    void resetCircuitBreaker();
}
