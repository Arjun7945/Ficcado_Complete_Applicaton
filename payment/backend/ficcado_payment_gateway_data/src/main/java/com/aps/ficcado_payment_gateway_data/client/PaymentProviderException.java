package com.aps.ficcado_payment_gateway_data.client;

/**
 * Razorpay could not be used for a customer-facing operation (misconfigured keys,
 * rejected request, network failure). Mapped to HTTP 502 by the global exception handler.
 */
public class PaymentProviderException extends RuntimeException {

    public PaymentProviderException(String message) {
        super(message);
    }

    public PaymentProviderException(String message, Throwable cause) {
        super(message, cause);
    }
}
