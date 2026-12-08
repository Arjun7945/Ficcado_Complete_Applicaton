package com.aps.ficcado_crm_backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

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
