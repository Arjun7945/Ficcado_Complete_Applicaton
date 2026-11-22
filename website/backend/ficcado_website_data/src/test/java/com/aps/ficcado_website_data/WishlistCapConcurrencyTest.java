package com.aps.ficcado_website_data;

import com.aps.ficcado_website_data.entity.WishlistItem;
import com.aps.ficcado_website_data.exception.WishlistLimitExceededException;
import com.aps.ficcado_website_data.repository.WishlistRepository;
import com.aps.ficcado_website_data.service.WishlistService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class WishlistCapConcurrencyTest {

    @Autowired
    private WishlistService wishlistService;

    @Autowired
    private WishlistRepository wishlistRepository;

    @AfterEach
    void tearDown() {
        wishlistRepository.deleteAll();
    }

    @Test
    @DisplayName("VW-008 Proof: 190 pre-seeded items + 200 concurrent parallel adds -> final count <= 200 and exactly 10 accepted")
    void parallelAddsEnforceCap200Strictly() throws Exception {
        Long customerId = 8888L;

        // 1. Pre-seed 190 items
        List<WishlistItem> initialItems = new ArrayList<>();
        for (long i = 1; i <= 190; i++) {
            initialItems.add(WishlistItem.builder()
                    .customerId(customerId)
                    .itemId(i)
                    .createdAt(Instant.now())
                    .build());
        }
        wishlistRepository.saveAllAndFlush(initialItems);
        assertThat(wishlistRepository.countByCustomerId(customerId)).isEqualTo(190);

        // 2. Fire 200 parallel add requests for distinct items (items 191..390)
        int parallelThreads = 200;
        ExecutorService executor = Executors.newFixedThreadPool(30);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(parallelThreads);

        AtomicInteger acceptedCount = new AtomicInteger(0);
        AtomicInteger rejectedCount = new AtomicInteger(0);

        for (int i = 1; i <= parallelThreads; i++) {
            final long itemId = 190L + i;
            executor.submit(() -> {
                try {
                    startLatch.await();
                    wishlistService.addToWishlist(customerId, itemId);
                    acceptedCount.incrementAndGet();
                } catch (WishlistLimitExceededException e) {
                    rejectedCount.incrementAndGet();
                } catch (Exception e) {
                    // unexpected error
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        // Fire all threads simultaneously
        startLatch.countDown();
        boolean completed = doneLatch.await(30, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(completed).isTrue();

        long finalCount = wishlistRepository.countByCustomerId(customerId);
        System.out.println("VW-008 Concurrency Test: Final count = " + finalCount
                + ", accepted = " + acceptedCount.get() + ", rejected = " + rejectedCount.get());

        // Strict Cap Proof:
        assertThat(finalCount).isLessThanOrEqualTo(200);
        assertThat(acceptedCount.get()).isEqualTo(10);
        assertThat(rejectedCount.get()).isEqualTo(190);
    }
}

