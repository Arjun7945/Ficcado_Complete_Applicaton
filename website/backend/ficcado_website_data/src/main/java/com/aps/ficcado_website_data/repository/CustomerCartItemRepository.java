package com.aps.ficcado_website_data.repository;

import com.aps.ficcado_website_data.entity.CustomerCartItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CustomerCartItemRepository extends JpaRepository<CustomerCartItem, Long> {

    List<CustomerCartItem> findByCustomerIdOrderByCreatedAtAsc(Long customerId);

    Optional<CustomerCartItem> findByCustomerIdAndItemIdAndSize(Long customerId, Long itemId, String size);

    void deleteByCustomerId(Long customerId);

    void deleteByCustomerIdAndItemIdAndSize(Long customerId, Long itemId, String size);

    @Modifying
    @Query(value = """
        INSERT INTO customer_cart_items (customer_id, item_id, size, quantity, created_at, updated_at)
        VALUES (:customerId, :itemId, :size, :quantity, NOW(), NOW())
        ON CONFLICT (customer_id, item_id, size)
        DO UPDATE SET quantity = customer_cart_items.quantity + EXCLUDED.quantity, updated_at = NOW()
        """, nativeQuery = true)
    void upsertItem(
        @Param("customerId") Long customerId,
        @Param("itemId") Long itemId,
        @Param("size") String size,
        @Param("quantity") int quantity
    );
}

