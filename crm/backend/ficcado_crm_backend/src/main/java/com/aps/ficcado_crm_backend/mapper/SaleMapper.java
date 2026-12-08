package com.aps.ficcado_crm_backend.mapper;

import com.aps.ficcado_crm_backend.dto.SaleDto;
import com.aps.ficcado_crm_backend.entity.Admin;
import com.aps.ficcado_crm_backend.entity.Item;
import com.aps.ficcado_crm_backend.entity.Sale;
import com.aps.ficcado_crm_backend.entity.SaleLineItem;
import com.aps.ficcado_crm_backend.entity.enums.DeliveryStatus;
import com.aps.ficcado_crm_backend.entity.enums.FulfilmentSource;
import com.aps.ficcado_crm_backend.entity.enums.PaymentMode;
import com.aps.ficcado_crm_backend.entity.enums.PaymentStatus;
import com.aps.ficcado_crm_backend.entity.enums.SaleSource;
import com.aps.ficcado_crm_backend.entity.enums.SaleStatus;
import com.aps.ficcado_crm_backend.repository.AdminRepository;
import com.aps.ficcado_crm_backend.repository.ItemRepository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Manual mapper for the Sale module.
 * Centralises all Sale ↔ DTO projection logic,
 * including entity transformations for requests and responses.
 */
public final class SaleMapper {

    private SaleMapper() {}

    public static SaleDto.LineItemResponse toLineItemResponse(SaleLineItem li) {
        return new SaleDto.LineItemResponse(
                li.getId(),
                li.getItem() != null ? li.getItem().getId() : null,
                li.getItemName(),
                li.getSize(),
                li.getColor(),
                li.getQuantity(),
                li.getPriceEach(),
                li.getTotalPrice()
        );
    }

    public static SaleDto.SaleResponse toResponse(Sale s) {
        String fStatus = s.getFulfilmentRequestStatus() != null && !s.getFulfilmentRequestStatus().isBlank()
                ? s.getFulfilmentRequestStatus()
                : "Normal";
        boolean locked = false;
        switch (s.getSaleStatus()) {
            case REPLACE_REQUESTED -> {
                fStatus = "Replace-Requested";
                locked = true;
            }
            case REFUND_REQUESTED -> {
                fStatus = "Refund-Requested";
                locked = true;
            }
            case null, default -> {
                if ("Replace-Requested".equalsIgnoreCase(fStatus) || "Refund-Requested".equalsIgnoreCase(fStatus)) {
                    locked = true;
                }
            }
        }

        List<SaleDto.LineItemResponse> lineItems = s.getLineItems() != null
                ? s.getLineItems().stream().map(SaleMapper::toLineItemResponse).toList()
                : List.of();

        return new SaleDto.SaleResponse(
                s.getId(),
                s.getInvoiceNumber(),
                s.getSaleSource().name(),
                s.getSaleSource().fullEditAllowed(),
                s.getCustomer() != null ? s.getCustomer().getId() : null,
                s.getCustomerName(),
                s.getCustomerPhoneNumber(),
                s.getCustomerAddress(),
                s.getCustomerEmail(),
                s.getSaleStatus().name(),
                s.getPaymentStatus().name(),
                s.getModeOfPayment() != null ? s.getModeOfPayment().name() : null,
                s.getTransactionId(),
                s.getRazorpayOrderId(),
                s.getPaidAmount(),
                s.getPaidAt(),
                s.getDeliveryStatus().name(),
                s.getCourierName(),
                s.getTrackingNumber(),
                s.getTrackingUrl(),
                s.getExpectedDeliveryDate(),
                Boolean.TRUE.equals(s.getDeliveryChargeEnabled()),
                s.getDeliveryChargeAmount(),
                s.getFulfilmentSource() != null ? s.getFulfilmentSource().name() : null,
                s.getFulfilmentRequestStatus() != null ? s.getFulfilmentRequestStatus() : fStatus,
                fStatus,
                locked,
                s.getDiscount(),
                s.getTotalAmount(),
                s.getSaleClosedByAdmin() != null ? s.getSaleClosedByAdmin().getId() : null,
                s.getSaleClosedByAdmin() != null ? s.getSaleClosedByAdmin().getAdminName() : null,
                s.getReceivedBy(),
                s.getRemarks(),
                s.getVersion() != null ? s.getVersion() : 1,
                s.getCreatedAt(),
                s.getUpdatedAt(),
                lineItems
        );
    }

    /**
     * Placeholder strings older CRM screens send for "not provided". Stored as NULL, never as text:
     * a stored placeholder becomes a fake customer email and breaks idx_customers_email_unique.
     */
    private static final Set<String> NOT_PROVIDED = Set.of(
            "n/a", "no_transaction_id_collected_yet", "address_not_provided_yet",
            "no_email_provided", "not_received_yet", "no_remarks");

    public static String textOrNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() || NOT_PROVIDED.contains(trimmed.toLowerCase(Locale.ROOT)) ? null : trimmed;
    }

    /**
     * Sources an admin may record through "New Sale". WEBSITE is excluded: those sales only
     * come from a server-verified payment, so an admin can't create one that looks paid online.
     */
    static SaleSource adminSaleSource(String requested) {
        if (requested == null || requested.isBlank()) return SaleSource.ADMIN;
        SaleSource source;
        try {
            source = SaleSource.valueOf(requested.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown sale source: " + requested);
        }
        if (source == SaleSource.WEBSITE) {
            throw new IllegalArgumentException("Website sales are created only from verified online payments.");
        }
        return source;
    }

    public static Sale toEntity(SaleDto.SaleRequest r, Admin admin,
                                ItemRepository itemRepository, AdminRepository adminRepository) {
        PaymentMode modeOfPayment = PaymentMode.parseOrNull(r.modeOfPayment());

        String transactionId = textOrNull(r.transactionId());
        String customerAddress = textOrNull(r.customerAddress());
        String customerEmail = textOrNull(r.customerEmail());
        String receivedBy = textOrNull(r.receivedBy());

        String remarks = textOrNull(r.remarks());

        String fRequestStatus = r.fulfilmentRequestStatus() != null && !r.fulfilmentRequestStatus().isBlank()
                ? r.fulfilmentRequestStatus().trim()
                : (r.fulfilmentStatus() != null && !r.fulfilmentStatus().isBlank() ? r.fulfilmentStatus().trim() : "Normal");

        Sale sale = Sale.builder()
                .invoiceNumber(r.invoiceNumber())
                .saleSource(adminSaleSource(r.saleSource()))
                .customerName(r.customerName() != null && !r.customerName().isBlank() ? r.customerName().trim() : "Walk-in Customer")
                .customerPhoneNumber(r.customerPhoneNumber())
                .customerAddress(customerAddress)
                .customerEmail(customerEmail)
                .saleStatus(r.saleStatus() != null ? SaleStatus.fromString(r.saleStatus()) : SaleStatus.COMPLETED)
                .paymentStatus(r.paymentStatus() != null ? PaymentStatus.fromString(r.paymentStatus()) : PaymentStatus.PAID)
                .modeOfPayment(modeOfPayment)
                .transactionId(transactionId)
                .deliveryStatus(r.deliveryStatus() != null ? DeliveryStatus.fromString(r.deliveryStatus()) : DeliveryStatus.DELIVERED)
                .deliveryChargeEnabled(Boolean.TRUE.equals(r.deliveryChargeEnabled()))
                .deliveryChargeAmount(r.deliveryChargeAmount() != null ? r.deliveryChargeAmount() : BigDecimal.ZERO)
                .fulfilmentRequestStatus(fRequestStatus)
                .fulfilmentSource(r.fulfilmentSource() != null ? FulfilmentSource.fromString(r.fulfilmentSource()) : FulfilmentSource.TAKE_FROM_INVENTORY)
                .discount(r.discount() != null ? r.discount() : BigDecimal.ZERO)
                .totalAmount(r.totalAmount() != null ? r.totalAmount() : BigDecimal.ZERO)
                .receivedBy(receivedBy)
                .remarks(remarks)
                .createdByAdmin(admin)
                .updatedByAdmin(admin)
                .build();

        if (r.saleClosedByAdminId() != null) {
            adminRepository.findById(r.saleClosedByAdminId()).ifPresent(sale::setSaleClosedByAdmin);
        } else if (sale.getSaleStatus() == SaleStatus.PURCHASE_SATISFIED_AND_ORDER_COMPLETED
                || sale.getSaleStatus() == SaleStatus.COMPLETED) {
            sale.setSaleClosedByAdmin(admin);
        }

        if (r.lineItems() != null) {
            r.lineItems().stream()
                    .map(li -> toLineItemEntity(li, sale, itemRepository))
                    .forEach(sale.getLineItems()::add);
        }

        return sale;
    }

    public static SaleLineItem toLineItemEntity(SaleDto.LineItemRequest li, Sale sale, ItemRepository itemRepository) {
        Item item = null;
        if (li.itemId() != null) {
            item = itemRepository.findById(li.itemId()).orElse(null);
        }
        if (item == null && li.itemName() != null && !li.itemName().isBlank()) {
            item = itemRepository.findByItemNameIgnoreCase(li.itemName().trim()).orElse(null);
        }
        return SaleLineItem.builder()
                .sale(sale)
                .item(item)
                .itemName(item != null ? item.getItemName() : li.itemName())
                .size(li.size())
                .color(textOrNull(li.color()))
                .quantity(li.quantity())
                .priceEach(li.priceEach() != null ? li.priceEach() : BigDecimal.ZERO)
                .totalPrice(li.totalPrice() != null ? li.totalPrice() : BigDecimal.ZERO)
                .build();
    }
}
