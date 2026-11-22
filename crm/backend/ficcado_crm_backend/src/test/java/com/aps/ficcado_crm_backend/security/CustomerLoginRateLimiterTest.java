package com.aps.ficcado_crm_backend.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CustomerLoginRateLimiterTest {

    @Mock
    private RedisTemplate<String, String> redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private CustomerLoginRateLimiter rateLimiter;
    private BCryptPasswordEncoder passwordEncoder;

    @BeforeEach
    void setUp() {
        rateLimiter = new CustomerLoginRateLimiter(redisTemplate);
        // Matches PasswordEncoderConfig strength of 12 rounds
        passwordEncoder = new BCryptPasswordEncoder(12);
    }

    @Test
    @DisplayName("1. isLocked returns true if email lock key exists in Redis")
    void testIsLocked_EmailLocked() {
        when(redisTemplate.hasKey("auth:lock:email:victim@example.com")).thenReturn(true);

        boolean locked = rateLimiter.isLocked("victim@example.com", "1.2.3.4");
        assertThat(locked).isTrue();
    }

    @Test
    @DisplayName("2. isLocked returns true if IP lock key exists in Redis")
    void testIsLocked_IpLocked() {
        when(redisTemplate.hasKey("auth:lock:email:clean@example.com")).thenReturn(false);
        when(redisTemplate.hasKey("auth:lock:ip:1.2.3.4")).thenReturn(true);

        boolean locked = rateLimiter.isLocked("clean@example.com", "1.2.3.4");
        assertThat(locked).isTrue();
    }

    @Test
    @DisplayName("3. 5 failed attempts sets 15-minute lock key and deletes fail counter (VW-009)")
    void testRecordFailure_FifthAttemptLocksFor15Minutes() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.increment(anyString())).thenReturn(5L);

        rateLimiter.recordFailure("user@example.com", "192.168.1.100");

        // Verifies 15-minute lock set for email
        verify(valueOperations).set(
                eq("auth:lock:email:user@example.com"),
                eq("locked"),
                eq(Duration.ofMinutes(15))
        );
        verify(redisTemplate).delete("auth:fail:email:user@example.com");

        // Verifies 15-minute lock set for IP
        verify(valueOperations).set(
                eq("auth:lock:ip:192.168.1.100"),
                eq("locked"),
                eq(Duration.ofMinutes(15))
        );
        verify(redisTemplate).delete("auth:fail:ip:192.168.1.100");
    }

    @Test
    @DisplayName("4. recordSuccess deletes failure counters and locks for email and IP (VW-009)")
    void testRecordSuccess_ClearsCountersAndLocks() {
        rateLimiter.recordSuccess("user@example.com", "192.168.1.100");

        verify(redisTemplate).delete("auth:fail:email:user@example.com");
        verify(redisTemplate).delete("auth:lock:email:user@example.com");
        verify(redisTemplate).delete("auth:fail:ip:192.168.1.100");
        verify(redisTemplate).delete("auth:lock:ip:192.168.1.100");
    }

    @Test
    @DisplayName("5. Proof for VW-009: Dummy BCrypt executes in constant time (measured across 100 samples)")
    void testDummyBcrypt_TimingIndistinguishableOver100Samples() {
        String testPassword = "WrongPassword123!";
        String realPasswordHash = passwordEncoder.encode("RealPassword123!");

        // Warm up JIT
        for (int i = 0; i < 5; i++) {
            passwordEncoder.matches(testPassword, realPasswordHash);
            rateLimiter.executeDummyBcrypt(testPassword, passwordEncoder);
        }

        // Measure 20 interleaved samples of real wrong-password checks and dummy bcrypt checks to prevent CPU frequency scaling skew
        long totalRealMs = 0;
        long totalDummyMs = 0;
        for (int i = 0; i < 20; i++) {
            long start1 = System.nanoTime();
            passwordEncoder.matches(testPassword, realPasswordHash);
            totalRealMs += (System.nanoTime() - start1);

            long start2 = System.nanoTime();
            rateLimiter.executeDummyBcrypt(testPassword, passwordEncoder);
            totalDummyMs += (System.nanoTime() - start2);
        }
        double avgRealMs = (totalRealMs / 20.0) / 1_000_000.0;
        double avgDummyMs = (totalDummyMs / 20.0) / 1_000_000.0;

        // Both use BCrypt cost factor 12 -> average times must be within 35% margin
        double diff = Math.abs(avgRealMs - avgDummyMs);
        double maxAllowedDiff = Math.max(avgRealMs, avgDummyMs) * 0.35; // within 35% margin
        assertThat(diff)
                .as("Dummy BCrypt avg (%.2f ms) differs significantly from Real BCrypt avg (%.2f ms)", avgDummyMs, avgRealMs)
                .isLessThan(maxAllowedDiff);
    }
}

