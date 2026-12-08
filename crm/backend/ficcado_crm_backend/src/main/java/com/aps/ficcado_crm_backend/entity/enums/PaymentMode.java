package com.aps.ficcado_crm_backend.entity.enums;

import java.util.Locale;
import java.util.Set;

/** How a sale was paid. Values match the CHECK constraint on sales.mode_of_payment (V8). */
public enum PaymentMode {
    CASH,
    UPI,
    CARD,
    BANK_TRANSFER,
    NET_BANKING,
    WALLET,
    EMI,
    PAY_LATER;

    /** Strings older CRM screens send when no payment mode was chosen. */
    private static final Set<String> NOT_SELECTED = Set.of("N/A", "NOT_SELECTED_YET");

    /**
     * Maps Razorpay's payment "method". Lenient on purpose: the money is already captured,
     * so an unfamiliar method is stored as NULL rather than failing the sale.
     */
    public static PaymentMode fromRazorpayMethod(String method) {
        if (method == null) return null;
        return switch (method.trim().toLowerCase(Locale.ROOT)) {
            case "upi" -> UPI;
            case "card" -> CARD;
            case "netbanking" -> NET_BANKING;
            case "wallet" -> WALLET;
            case "emi", "cardless_emi" -> EMI;
            case "paylater" -> PAY_LATER;
            case "bank_transfer" -> BANK_TRANSFER;
            default -> null;
        };
    }

    /**
     * Parses a label or enum name ("Bank Transfer", "netbanking", "UPI").
     * Returns null when no mode was chosen; an unknown value is a client error, never a silent default.
     */
    public static PaymentMode parseOrNull(String value) {
        if (value == null || value.isBlank()) return null;
        String normalized = value.trim().toUpperCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        if (NOT_SELECTED.contains(normalized)) return null;
        return switch (normalized) {
            case "NETBANKING" -> NET_BANKING;
            case "PAYLATER" -> PAY_LATER;
            default -> {
                try {
                    yield valueOf(normalized);
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("Unknown payment mode: " + value);
                }
            }
        };
    }
}
