package com.aps.ficcado_website_data.service;

import com.aps.ficcado_website_data.dto.CartDto.*;
import com.aps.ficcado_website_data.entity.CustomerCartItem;
import com.aps.ficcado_website_data.repository.CustomerCartItemRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Service managing server-side cart operations for authenticated customers (VW-031).
 * Completely isolated to Website-Data database (zero changes to CRM tables).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CustomerCartService {

    public static final int MAX_QUANTITY_PER_LINE = 10;

    private final CustomerCartItemRepository cartItemRepository;

    @Transactional(readOnly = true)
    public CartResponse getCart(Long customerId) {
        if (customerId == null) {
            throw new IllegalArgumentException("Customer ID cannot be null");
        }

        List<CustomerCartItem> items = cartItemRepository.findByCustomerIdOrderByCreatedAtAsc(customerId);
        return buildCartResponse(customerId, items);
    }

    @Transactional
    public CartResponse addItem(Long customerId, Long itemId, String size, int quantity) {
        if (customerId == null || itemId == null || size == null || size.isBlank()) {
            throw new IllegalArgumentException("Invalid cart item parameters");
        }
        if (quantity <= 0) {
            throw new IllegalArgumentException("Quantity must be positive");
        }

        String normalizedSize = size.trim().toUpperCase();
        cartItemRepository.upsertItem(customerId, itemId, normalizedSize, quantity);
        log.info("Upserted cart item [cust={}, item={}, size={}, qty={}]", customerId, itemId, normalizedSize, quantity);

        return getCart(customerId);
    }

    @Transactional
    public CartResponse updateItem(Long customerId, Long itemId, String size, int quantity) {
        if (customerId == null || itemId == null || size == null || size.isBlank()) {
            throw new IllegalArgumentException("Invalid cart item parameters");
        }

        String normalizedSize = size.trim().toUpperCase();
        if (quantity <= 0) {
            cartItemRepository.deleteByCustomerIdAndItemIdAndSize(customerId, itemId, normalizedSize);
            log.info("Removed cart item due to <= 0 quantity [cust={}, item={}, size={}]", customerId, itemId, normalizedSize);
        } else {
            Optional<CustomerCartItem> existingOpt = cartItemRepository.findByCustomerIdAndItemIdAndSize(
                    customerId, itemId, normalizedSize);
            if (existingOpt.isPresent()) {
                CustomerCartItem existing = existingOpt.get();
                int newQty = Math.min(MAX_QUANTITY_PER_LINE, quantity);
                existing.setQuantity(newQty);
                cartItemRepository.save(existing);
                log.info("Updated quantity for cart item [cust={}, item={}, size={}, qty={}]",
                        customerId, itemId, normalizedSize, newQty);
            }
        }

        return getCart(customerId);
    }

    @Transactional
    public CartResponse removeItem(Long customerId, Long itemId, String size) {
        if (customerId == null || itemId == null || size == null || size.isBlank()) {
            throw new IllegalArgumentException("Invalid cart item parameters");
        }

        String normalizedSize = size.trim().toUpperCase();
        cartItemRepository.deleteByCustomerIdAndItemIdAndSize(customerId, itemId, normalizedSize);
        log.info("Removed cart item [cust={}, item={}, size={}]", customerId, itemId, normalizedSize);

        return getCart(customerId);
    }

    @Transactional
    public CartResponse clearCart(Long customerId) {
        if (customerId == null) {
            throw new IllegalArgumentException("Customer ID cannot be null");
        }

        cartItemRepository.deleteByCustomerId(customerId);
        log.info("Cleared cart for customerId={}", customerId);

        return buildCartResponse(customerId, Collections.emptyList());
    }

    @Transactional
    public CartResponse mergeCart(Long customerId, List<AddCartItemRequest> guestItems) {
        if (customerId == null) {
            throw new IllegalArgumentException("Customer ID cannot be null");
        }

        if (guestItems != null && !guestItems.isEmpty()) {
            log.info("Merging {} guest cart item(s) for customerId={}", guestItems.size(), customerId);
            for (AddCartItemRequest guestItem : guestItems) {
                if (guestItem.itemId() != null && guestItem.size() != null && guestItem.quantity() != null && guestItem.quantity() > 0) {
                    String size = guestItem.size().trim().toUpperCase();
                    Optional<CustomerCartItem> existingOpt = cartItemRepository.findByCustomerIdAndItemIdAndSize(
                            customerId, guestItem.itemId(), size);

                    if (existingOpt.isPresent()) {
                        CustomerCartItem existing = existingOpt.get();
                        int mergedQty = Math.min(MAX_QUANTITY_PER_LINE, existing.getQuantity() + guestItem.quantity());
                        existing.setQuantity(mergedQty);
                        cartItemRepository.save(existing);
                    } else {
                        CustomerCartItem newItem = CustomerCartItem.builder()
                                .customerId(customerId)
                                .itemId(guestItem.itemId())
                                .size(size)
                                .quantity(Math.min(MAX_QUANTITY_PER_LINE, guestItem.quantity()))
                                .build();
                        cartItemRepository.save(newItem);
                    }
                }
            }
        }

        return getCart(customerId);
    }

    private CartResponse buildCartResponse(Long customerId, List<CustomerCartItem> items) {
        int totalQty = 0;
        Instant latestUpdate = Instant.EPOCH;

        List<CartItemResponse> responses = new java.util.ArrayList<>();
        for (CustomerCartItem item : items) {
            totalQty += item.getQuantity();
            if (item.getUpdatedAt() != null && item.getUpdatedAt().isAfter(latestUpdate)) {
                latestUpdate = item.getUpdatedAt();
            }
            responses.add(new CartItemResponse(
                    item.getId(),
                    item.getItemId(),
                    item.getSize(),
                    item.getQuantity(),
                    item.getCreatedAt(),
                    item.getUpdatedAt()
            ));
        }

        return new CartResponse(
                customerId,
                items.size(),
                totalQty,
                responses,
                latestUpdate.equals(Instant.EPOCH) ? Instant.now() : latestUpdate
        );
    }
}

