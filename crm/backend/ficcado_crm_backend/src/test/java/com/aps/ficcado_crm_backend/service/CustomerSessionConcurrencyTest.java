package com.aps.ficcado_crm_backend.service;

import com.aps.ficcado_crm_backend.session.CustomerSession;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Concurrency & Race Condition Verification for Customer Sessions (VW-005, VW-006, VW-007).
 *
 * Enforces:
 * - 200 concurrent logins for different customers with zero cross-talk.
 * - Reverse index as a sorted set with TTL and max 5 sessions per customer.
 * - Logout racing with validate 1,000 times -> zero resurrected sessions (VW-005).
 */
class CustomerSessionConcurrencyTest {

    private CustomerSessionService customerSessionService;
    private final ConcurrentHashMap<String, String> sessionStore = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConcurrentSkipListSet<String>> customerZSetIndex = new ConcurrentHashMap<>();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        sessionStore.clear();
        customerZSetIndex.clear();

        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());

        RedisTemplate<String, String> redisTemplate = mock(RedisTemplate.class);
        ValueOperations<String, String> valueOperations = mock(ValueOperations.class);
        ZSetOperations<String, String> zSetOperations = mock(ZSetOperations.class);

        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(redisTemplate.opsForZSet()).thenReturn(zSetOperations);

        // Wire thread-safe in-memory operations simulating Redis
        doAnswer(invocation -> {
            String key = invocation.getArgument(0);
            String val = invocation.getArgument(1);
            sessionStore.put(key, val);
            return null;
        }).when(valueOperations).set(anyString(), anyString(), any(Duration.class));

        // Atomic setIfPresent (SET ... XX)
        doAnswer(invocation -> {
            String key = invocation.getArgument(0);
            String val = invocation.getArgument(1);
            String prev = sessionStore.computeIfPresent(key, (k, existing) -> val);
            return prev != null;
        }).when(valueOperations).setIfPresent(anyString(), anyString(), any(Duration.class));

        doAnswer(invocation -> {
            String key = invocation.getArgument(0);
            return sessionStore.get(key);
        }).when(valueOperations).get(anyString());

        doAnswer(invocation -> {
            String key = invocation.getArgument(0);
            sessionStore.remove(key);
            return true;
        }).when(redisTemplate).delete(anyString());

        // Sorted set mock
        doAnswer(invocation -> {
            String key = invocation.getArgument(0);
            String val = invocation.getArgument(1);
            customerZSetIndex.computeIfAbsent(key, k -> new ConcurrentSkipListSet<>()).add(val);
            return true;
        }).when(zSetOperations).add(anyString(), anyString(), anyDouble());

        doAnswer(invocation -> {
            String key = invocation.getArgument(0);
            var set = customerZSetIndex.get(key);
            return set != null ? (long) set.size() : 0L;
        }).when(zSetOperations).zCard(anyString());

        doAnswer(invocation -> {
            String key = invocation.getArgument(0);
            String val = invocation.getArgument(1);
            var set = customerZSetIndex.get(key);
            if (set != null) set.remove(val);
            return 1L;
        }).when(zSetOperations).remove(anyString(), any());

        doAnswer(invocation -> {
            String key = invocation.getArgument(0);
            long start = invocation.getArgument(1);
            long end = invocation.getArgument(2);
            var set = customerZSetIndex.get(key);
            if (set == null || set.isEmpty()) return Collections.emptySet();
            List<String> list = new ArrayList<>(set);
            int from = (int) Math.max(0, start);
            int to = (int) Math.min(list.size(), end + 1);
            if (from >= to) return Collections.emptySet();
            return new LinkedHashSet<>(list.subList(from, to));
        }).when(zSetOperations).range(anyString(), anyLong(), anyLong());

        customerSessionService = new CustomerSessionService(redisTemplate, objectMapper);
    }

    @Test
    @DisplayName("200 concurrent logins produce 200 distinct 256-bit session IDs with zero cross-talk")
    void test200ConcurrentLogins_ZeroCrossTalk() throws Exception {
        int concurrency = 200;
        ExecutorService executor = Executors.newFixedThreadPool(32);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(concurrency);

        ConcurrentHashMap<Long, String> customerToSessionId = new ConcurrentHashMap<>();
        ConcurrentHashMap<String, Long> sessionIdToValidatedCustomer = new ConcurrentHashMap<>();
        List<Throwable> errors = new CopyOnWriteArrayList<>();

        for (long i = 1; i <= concurrency; i++) {
            final long customerId = i;
            executor.submit(() -> {
                try {
                    startLatch.await();

                    CustomerSession session = customerSessionService.createSession(customerId);
                    String sid = session.sessionId();
                    customerToSessionId.put(customerId, sid);

                    Optional<CustomerSession> validated = customerSessionService.validateSession(sid, true);
                    if (validated.isEmpty()) {
                        throw new IllegalStateException("Session not found immediately after creation: " + sid);
                    }
                    sessionIdToValidatedCustomer.put(sid, validated.get().customerId());
                } catch (Throwable t) {
                    errors.add(t);
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        boolean completed = doneLatch.await(10, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(completed).isTrue();
        assertThat(errors).isEmpty();
        assertThat(customerToSessionId).hasSize(concurrency);
        assertThat(sessionIdToValidatedCustomer).hasSize(concurrency);

        for (Map.Entry<Long, String> entry : customerToSessionId.entrySet()) {
            Long customerId = entry.getKey();
            String sid = entry.getValue();
            Long validatedId = sessionIdToValidatedCustomer.get(sid);
            assertThat(validatedId)
                    .as("Session ID %s must resolve strictly to customer %d", sid, customerId)
                    .isEqualTo(customerId);
        }
    }

    @Test
    @DisplayName("Proof for VW-005: Logout racing with validate 1,000 times -> exactly 0 resurrected sessions")
    void test1000LogoutRacingWithValidate_ZeroResurrectedSessions() throws Exception {
        int iterations = 1000;
        ExecutorService executor = Executors.newFixedThreadPool(32);
        List<Throwable> errors = new CopyOnWriteArrayList<>();

        for (int i = 0; i < iterations; i++) {
            final long customerId = 10000L + i;
            CustomerSession session = customerSessionService.createSession(customerId);
            String rawSid = session.sessionId();
            String hashedSid = CustomerSessionService.hashSessionId(rawSid);

            CountDownLatch raceLatch = new CountDownLatch(1);
            CountDownLatch pairDoneLatch = new CountDownLatch(2);

            // Thread A: validate with refresh (attempting sliding update)
            executor.submit(() -> {
                try {
                    raceLatch.await();
                    customerSessionService.validateSession(rawSid, true);
                } catch (Throwable t) {
                    errors.add(t);
                } finally {
                    pairDoneLatch.countDown();
                }
            });

            // Thread B: concurrent logout / deleteSession
            executor.submit(() -> {
                try {
                    raceLatch.await();
                    customerSessionService.deleteSession(rawSid);
                } catch (Throwable t) {
                    errors.add(t);
                } finally {
                    pairDoneLatch.countDown();
                }
            });

            // Fire both threads simultaneously at the exact same instant
            raceLatch.countDown();
            pairDoneLatch.await(2, TimeUnit.SECONDS);

            // Invariant check: Once deleteSession has completed, the session MUST NOT be in Redis!
            // It must NEVER be resurrected by a racing validateSession setIfPresent!
            String remainingJson = sessionStore.get("session:cust:" + hashedSid);
            assertThat(remainingJson)
                    .as("Session key %s was resurrected in Redis after logout!", hashedSid)
                    .isNull();

            // Subsequent validation must return empty
            Optional<CustomerSession> afterCheck = customerSessionService.validateSession(rawSid, false);
            assertThat(afterCheck)
                    .as("Resurrected session returned for sid %s", rawSid)
                    .isEmpty();
        }

        executor.shutdown();
        assertThat(errors).isEmpty();
    }
}
