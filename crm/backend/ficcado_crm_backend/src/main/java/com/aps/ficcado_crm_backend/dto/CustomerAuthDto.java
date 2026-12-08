package com.aps.ficcado_crm_backend.dto;

import com.aps.ficcado_crm_backend.util.PhoneNormalizer;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Data Transfer Objects for Customer Storefront Authentication & Profile.
 */
public class CustomerAuthDto {

    public record CustomerRegistrationRequest(
            @NotBlank(message = "Customer name is required")
            String name,

            @NotBlank(message = "Email address is required")
            @Email(message = "Valid email is required")
            String email,

            @NotBlank(message = "Phone number is required")
            @Pattern(regexp = "^[6-9]\\d{9}$", message = "Valid 10-digit Indian mobile number is required")
            String phone,

            @NotBlank(message = "Password is required")
            @Size(min = 6, message = "Password must be at least 6 characters")
            String password,

            String address
    ) {
        public CustomerRegistrationRequest {
            phone = PhoneNormalizer.normalize(phone);
        }
    }

    public record CustomerLoginRequest(
            @NotBlank(message = "Email address is required")
            @Email(message = "Valid email is required")
            String email,

            @NotBlank(message = "Password is required")
            String password
    ) {}

    public record CustomerOtpLoginRequest(
            @NotBlank(message = "Email address is required")
            @Email(message = "Valid email is required")
            String email,

            @NotBlank(message = "Verification token is required")
            String verificationToken
    ) {}

    public record CustomerAuthResponse(
            boolean success,
            String message,
            String token,
            CustomerProfileResponse customer
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CustomerProfileResponse(
            Long id,
            String name,
            String email,
            String phone,
            boolean emailVerified,
            boolean phoneVerified,
            Integer totalOrders,
            List<CustomerAddressDto> addresses
    ) {}

    public record CustomerAddressDto(
            Long id,
            String address,
            boolean isDefault
    ) {}

    public record UpdateProfileRequest(
            String name,
            String phone,
            String address
    ) {
        public UpdateProfileRequest {
            if (phone != null && !phone.isBlank()) {
                phone = PhoneNormalizer.normalize(phone);
            }
        }
    }

    // Dates are written as ISO-8601 strings here because JacksonConfig replaces Boot's ObjectMapper and
    // would otherwise send epoch numbers and arrays, which the storefront can't pass to new Date(...).
    public record CustomerOrderSummaryResponse(
            Long id,
            String invoiceNumber,
            String saleStatus,
            String paymentStatus,
            String deliveryStatus,
            String courierPartner,
            String trackingNumber,
            BigDecimal subtotal,
            BigDecimal deliveryCharge,
            BigDecimal grandTotal,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant createdAt,
            List<CustomerOrderLineItemDto> lineItems
    ) {}

    public record CustomerOrderLineItemDto(
            Long id,
            Long itemId,
            String itemName,
            String size,
            Integer quantity,
            BigDecimal priceEach
    ) {}

    /** One order for its owner (Phase 2 W3): the summary plus tracking details and the delivery timeline. */
    public record CustomerOrderDetailResponse(
            CustomerOrderSummaryResponse order,
            String trackingUrl,
            @JsonFormat(shape = JsonFormat.Shape.STRING) LocalDate expectedDeliveryDate,
            @JsonFormat(shape = JsonFormat.Shape.STRING) Instant updatedAt,
            List<CustomerOrderStatusEvent> timeline
    ) {}

    /** A delivery status change as customers see it: status and time only, never who or why. */
    public record CustomerOrderStatusEvent(String status, @JsonFormat(shape = JsonFormat.Shape.STRING) Instant changedAt) {}
}
