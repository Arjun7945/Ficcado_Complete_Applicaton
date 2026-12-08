package com.aps.ficcado_crm_backend.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public class InternalOrderDto {

    public record InternalOrderLineItem(
            Long itemId,
            @NotBlank String itemName,
            @NotBlank String size,
            @NotNull @Positive Integer quantity,
            @NotNull BigDecimal priceEach,
            String color
    ) {
        public InternalOrderLineItem(Long itemId, String itemName, String size, Integer quantity, BigDecimal priceEach) {
            this(itemId, itemName, size, quantity, priceEach, null);
        }
    }

    /**
     * Sent by the payment service after a verified payment.
     * paymentMethod is Razorpay's raw method ("upi", "card", "netbanking"...); paidAt is when the payment was confirmed.
     */
    public record CreatePaidSaleRequest(
            @NotBlank String transactionId,
            String razorpayOrderId,
            @NotNull BigDecimal amount,
            Long customerId,
            String customerName,
            String customerEmail,
            String customerPhone,
            String customerAddress,
            BigDecimal deliveryChargeAmount,
            String courierPartner,
            @NotEmpty List<InternalOrderLineItem> lineItems,
            String paymentMethod,
            Instant paidAt
    ) {
        public CreatePaidSaleRequest(
                String transactionId,
                String razorpayOrderId,
                BigDecimal amount,
                String customerName,
                String customerEmail,
                String customerPhone,
                String customerAddress,
                BigDecimal deliveryChargeAmount,
                String courierPartner,
                List<InternalOrderLineItem> lineItems
        ) {
            this(transactionId, razorpayOrderId, amount, null, customerName, customerEmail, customerPhone, customerAddress, deliveryChargeAmount, courierPartner, lineItems, null, null);
        }
    }

    public record InternalSaleResponse(
            boolean success,
            String message,
            Long saleId,
            String invoiceNumber,
            BigDecimal totalAmount,
            String status,
            boolean isDuplicate
    ) {}

    /** Hard caps for a WhatsApp order: the endpoint behind it is reachable from a public form. */
    public static final int WHATSAPP_MAX_LINES = 20;
    public static final int WHATSAPP_MAX_QTY_PER_LINE = 10;
    public static final int WHATSAPP_MAX_TOTAL_QTY = 50;

    public record WhatsAppOrderLineItem(
            @NotNull @Positive Long itemId,
            @NotBlank @Size(max = 20) String size,
            @Size(max = 50) String color,
            @NotNull @Min(1) @Max(WHATSAPP_MAX_QTY_PER_LINE) Integer quantity
    ) {}

    /**
     * Sent by the website's /api/orders route. Prices, delivery charge and totals are computed here, never taken
     * from the request. submissionId is the idempotency key (unique index on sales.submission_id).
     */
    public record CreateWhatsAppOrderRequest(
            @NotBlank @Pattern(regexp = "^[A-Za-z0-9_-]{16,64}$") String submissionId,
            @NotBlank @Size(min = 2, max = 100) String customerName,
            @NotBlank @Pattern(regexp = "^[6-9]\\d{9}$") String customerPhone,
            @Email @Size(max = 120) String customerEmail,
            @NotBlank @Size(max = 700) String customerAddress,
            @NotBlank @Size(max = 64) String courierId,
            @NotEmpty @Size(max = WHATSAPP_MAX_LINES) List<@Valid WhatsAppOrderLineItem> lineItems
    ) {}

    public record WhatsAppOrderLine(
            Long itemId,
            String itemName,
            String size,
            String color,
            Integer quantity,
            BigDecimal unitPrice,
            BigDecimal lineTotal
    ) {}

    public record WhatsAppOrderResponse(
            String invoiceNumber,
            boolean isDuplicate,
            List<WhatsAppOrderLine> lineItems,
            BigDecimal subtotal,
            BigDecimal deliveryCharge,
            String courierName,
            BigDecimal totalAmount
    ) {}

    public record QuoteRequestItem(
            @NotNull Long itemId,
            @NotBlank String size,
            @NotNull @Positive Integer quantity
    ) {}

    public record QuoteRequest(
            @NotEmpty List<QuoteRequestItem> items,
            String courierId
    ) {}

    public record QuoteLineItem(
            Long itemId,
            String itemName,
            String size,
            Integer quantity,
            BigDecimal unitPrice,
            BigDecimal lineTotal,
            boolean available,
            String error
    ) {}

    public record OrderQuoteResponse(
            boolean valid,
            String message,
            List<QuoteLineItem> lineItems,
            BigDecimal subtotal,
            BigDecimal deliveryCharge,
            String courierId,
            String courierName,
            BigDecimal totalAmount
    ) {}
}
