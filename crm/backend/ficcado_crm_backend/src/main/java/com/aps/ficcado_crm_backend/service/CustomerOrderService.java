package com.aps.ficcado_crm_backend.service;

import com.aps.ficcado_crm_backend.dto.CustomerAuthDto.CustomerOrderDetailResponse;
import com.aps.ficcado_crm_backend.dto.CustomerAuthDto.CustomerOrderLineItemDto;
import com.aps.ficcado_crm_backend.dto.CustomerAuthDto.CustomerOrderStatusEvent;
import com.aps.ficcado_crm_backend.dto.CustomerAuthDto.CustomerOrderSummaryResponse;
import com.aps.ficcado_crm_backend.entity.Sale;
import com.aps.ficcado_crm_backend.entity.SaleLineItem;
import com.aps.ficcado_crm_backend.repository.SaleRepository;
import com.aps.ficcado_crm_backend.repository.SaleStatusHistoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/**
 * A signed-in customer's own orders (Phase 2 W3). Every query is scoped by the customer id, so an order
 * that belongs to someone else is indistinguishable from one that doesn't exist.
 */
@Service
@RequiredArgsConstructor
public class CustomerOrderService {

    private final SaleRepository saleRepository;
    private final SaleStatusHistoryRepository saleStatusHistoryRepository;

    @Transactional(readOnly = true)
    public List<CustomerOrderSummaryResponse> listOrders(Long customerId) {
        return saleRepository.findByCustomerIdOrderByCreatedAtDesc(customerId).stream().map(this::toSummary).toList();
    }

    @Transactional(readOnly = true)
    public Optional<CustomerOrderDetailResponse> getOrder(Long customerId, Long saleId) {
        return saleRepository.findByIdAndCustomerId(saleId, customerId).map(sale -> new CustomerOrderDetailResponse(
                toSummary(sale),
                sale.getTrackingUrl(),
                sale.getExpectedDeliveryDate(),
                sale.getUpdatedAt(),
                saleStatusHistoryRepository.findBySaleIdOrderByChangedAtAscIdAsc(sale.getId()).stream()
                        .map(h -> new CustomerOrderStatusEvent(h.getToStatus().name(), h.getChangedAt()))
                        .toList()));
    }

    private CustomerOrderSummaryResponse toSummary(Sale s) {
        List<CustomerOrderLineItemDto> lineItems = s.getLineItems().stream().map(this::toLineItem).toList();
        BigDecimal subtotal = lineItems.stream()
                .map(item -> item.priceEach().multiply(BigDecimal.valueOf(item.quantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new CustomerOrderSummaryResponse(
                s.getId(),
                s.getInvoiceNumber(),
                s.getSaleStatus().name(),
                s.getPaymentStatus().name(),
                s.getDeliveryStatus().name(),
                s.getCourierName(),
                s.getTrackingNumber(),
                subtotal,
                s.getDeliveryChargeAmount() != null ? s.getDeliveryChargeAmount() : BigDecimal.ZERO,
                s.getTotalAmount() != null ? s.getTotalAmount() : subtotal,
                s.getCreatedAt(),
                lineItems);
    }

    private CustomerOrderLineItemDto toLineItem(SaleLineItem item) {
        return new CustomerOrderLineItemDto(
                item.getId(),
                item.getItem() != null ? item.getItem().getId() : null,
                item.getItemName(),
                item.getSize(),
                item.getQuantity() != null ? item.getQuantity() : 1,
                item.getPriceEach() != null ? item.getPriceEach() : BigDecimal.ZERO);
    }
}
