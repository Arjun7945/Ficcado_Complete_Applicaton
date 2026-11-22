package com.aps.ficcado_website_data;

import com.aps.ficcado_website_data.dto.CartDto.*;
import com.aps.ficcado_website_data.repository.CustomerCartItemRepository;
import com.aps.ficcado_website_data.service.CustomerCartService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class CartIsolationAndConcurrencyTest {

    @Autowired
    private CustomerCartService cartService;

    @Autowired
    private CustomerCartItemRepository cartItemRepository;

    @BeforeEach
    void setUp() {
        cartItemRepository.deleteAll();
    }

    @Test
    @DisplayName("VW-031: Customer isolation - two customers never see or modify each other's cart")
    void testCustomerCartIsolation() {
        Long customerA = 5001L;
        Long customerB = 5002L;

        // Customer A adds items
        cartService.addItem(customerA, 101L, "M", 2);
        cartService.addItem(customerA, 102L, "L", 1);

        // Customer B checks cart -> must be completely empty
        CartResponse cartB = cartService.getCart(customerB);
        assertEquals(0, cartB.itemCount());
        assertEquals(0, cartB.totalQuantity());
        assertTrue(cartB.items().isEmpty());

        // Customer A checks cart -> must have 2 lines, total quantity 3
        CartResponse cartA = cartService.getCart(customerA);
        assertEquals(2, cartA.itemCount());
        assertEquals(3, cartA.totalQuantity());

        // Customer B attempts to remove Customer A's item -> Customer A's item is untouched
        cartService.removeItem(customerB, 101L, "M");
        CartResponse cartAAfterBRemove = cartService.getCart(customerA);
        assertEquals(2, cartAAfterBRemove.itemCount());
        assertEquals(3, cartAAfterBRemove.totalQuantity());
    }

    @Test
    @DisplayName("VW-031: Concurrency - concurrent adds to distinct items lose nothing")
    void testConcurrentDistinctItemAdds() throws InterruptedException, ExecutionException {
        Long customerId = 6001L;
        int threadCount = 20;
        ExecutorService executor = Executors.newFixedThreadPool(10);
        List<Callable<Void>> tasks = new ArrayList<>();

        for (int i = 1; i <= threadCount; i++) {
            final long itemId = 200L + i;
            tasks.add(() -> {
                cartService.addItem(customerId, itemId, "M", 1);
                return null;
            });
        }

        List<Future<Void>> futures = executor.invokeAll(tasks);
        for (Future<Void> future : futures) {
            future.get();
        }
        executor.shutdown();

        CartResponse cart = cartService.getCart(customerId);
        assertEquals(threadCount, cart.itemCount(), "Every concurrent item addition must be persisted");
        assertEquals(threadCount, cart.totalQuantity(), "Total quantity must match number of items added");
    }

    @Test
    @DisplayName("VW-031: Merge-on-login - guest cart items merge correctly into existing server cart")
    void testMergeGuestCartOnLogin() {
        Long customerId = 7001L;

        // Existing server cart has Item 1 (Size M, qty 2)
        cartService.addItem(customerId, 1L, "M", 2);

        // Guest cart has Item 1 (Size M, qty 3) and Item 2 (Size L, qty 1)
        List<AddCartItemRequest> guestItems = List.of(
                new AddCartItemRequest(1L, "M", 3),
                new AddCartItemRequest(2L, "L", 1)
        );

        CartResponse merged = cartService.mergeCart(customerId, guestItems);

        assertEquals(2, merged.itemCount());
        assertEquals(6, merged.totalQuantity());

        // Verify line quantities: Item 1 should have 2 + 3 = 5
        var item1 = merged.items().stream()
                .filter(i -> i.itemId().equals(1L) && "M".equals(i.size()))
                .findFirst()
                .orElseThrow();
        assertEquals(5, item1.quantity());

        // Verify Item 2 has qty 1
        var item2 = merged.items().stream()
                .filter(i -> i.itemId().equals(2L) && "L".equals(i.size()))
                .findFirst()
                .orElseThrow();
        assertEquals(1, item2.quantity());
    }

    @Test
    @DisplayName("VW-031: 50 parallel adds -> exact sum")
    void testFiftyConcurrentItemAdds() throws InterruptedException, ExecutionException {
        Long customerId = 6002L;
        int threadCount = 50;
        ExecutorService executor = Executors.newFixedThreadPool(20);
        List<Callable<Void>> tasks = new ArrayList<>();

        for (int i = 1; i <= threadCount; i++) {
            final long itemId = 300L + i;
            tasks.add(() -> {
                cartService.addItem(customerId, itemId, "M", 1);
                return null;
            });
        }

        List<Future<Void>> futures = executor.invokeAll(tasks);
        for (Future<Void> future : futures) {
            future.get();
        }
        executor.shutdown();

        CartResponse cart = cartService.getCart(customerId);
        assertEquals(threadCount, cart.itemCount(), "Every concurrent item addition must be persisted");
        assertEquals(threadCount, cart.totalQuantity(), "Total quantity must match number of items added");
    }

    @Test
    @DisplayName("VW-031: Merge-on-login caps quantity at MAX_QUANTITY_PER_LINE (10)")
    void testMergeGuestCartCapsAtMaximum() {
        Long customerId = 7002L;

        // Existing server cart has Item 1 (Size M, qty 7)
        cartService.addItem(customerId, 1L, "M", 7);

        // Guest cart has Item 1 (Size M, qty 6) -> 7 + 6 = 13, capped at 10
        List<AddCartItemRequest> guestItems = List.of(
                new AddCartItemRequest(1L, "M", 6)
        );

        CartResponse merged = cartService.mergeCart(customerId, guestItems);

        assertEquals(1, merged.itemCount());
        assertEquals(10, merged.totalQuantity(), "Merged quantity must be capped at 10");
        assertEquals(10, merged.items().get(0).quantity());
    }
}

