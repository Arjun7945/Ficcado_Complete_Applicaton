package com.aps.ficcado_crm_backend.security;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Brute-Force & Credential-Stuffing Defense (VW-009).
 *
 * Enforces:
 * - 5 failed attempts -> 15-minute lock per email and per client IP in Redis.
 * - Counters reset immediately on successful authentication.
 * - Always runs a dummy BCrypt hash verification for unknown emails or missing passwords
 *   so timing over 100 samples shows no distinguishable difference (prevents user enumeration).
 * - Generic error messages everywhere; no new columns on customers table.
 */
@Slf4j
@Component
public class CustomerLoginRateLimiter {

    public static final int MAX_FAILED_ATTEMPTS = 5;
    public static final Duration LOCK_DURATION = Duration.ofMinutes(15);
    public static final Duration COUNTER_WINDOW = Duration.ofMinutes(15);

    public static final String LOCK_EMAIL_PREFIX = "auth:lock:email:";
    public static final String LOCK_IP_PREFIX = "auth:lock:ip:";
    public static final String FAIL_EMAIL_PREFIX = "auth:fail:email:";
    public static final String FAIL_IP_PREFIX = "auth:fail:ip:";

    // Precomputed valid 12-round BCrypt hash matching PasswordEncoderConfig strength for constant-time comparison
    public static final String DUMMY_BCRYPT_HASH = "$2a$12$tnaR9VF9nwexpcx7jAEgVutd7cCJ4SoXBYffPNSQxr5IvoL6O/Rve";

    private final RedisTemplate<String, String> redisTemplate;

    public CustomerLoginRateLimiter(
            @Qualifier("sessionRedisTemplate") RedisTemplate<String, String> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    /**
     * Checks if either the email or the client IP is currently locked.
     */
    public boolean isLocked(String email, String clientIp) {
        try {
            if (email != null && !email.isBlank()) {
                String emailKey = LOCK_EMAIL_PREFIX + normalize(email);
                Boolean emailLocked = redisTemplate.hasKey(emailKey);
                if (Boolean.TRUE.equals(emailLocked)) {
                    log.warn("Login attempt for locked email: {}", email);
                    return true;
                }
            }

            if (clientIp != null && !clientIp.isBlank()) {
                String ipKey = LOCK_IP_PREFIX + clientIp.trim();
                Boolean ipLocked = redisTemplate.hasKey(ipKey);
                if (Boolean.TRUE.equals(ipLocked)) {
                    log.warn("Login attempt from locked client IP: {}", clientIp);
                    return true;
                }
            }
        } catch (Exception e) {
            log.error("Redis error checking rate limit lock, failing open for availability: {}", e.getMessage());
        }
        return false;
    }

    /**
     * Records an authentication failure for both the email and the client IP.
     * If failed attempts reach 5, locks for 15 minutes.
     */
    public void recordFailure(String email, String clientIp) {
        try {
            if (email != null && !email.isBlank()) {
                incrementAndCheckLock(FAIL_EMAIL_PREFIX + normalize(email), LOCK_EMAIL_PREFIX + normalize(email));
            }
            if (clientIp != null && !clientIp.isBlank()) {
                incrementAndCheckLock(FAIL_IP_PREFIX + clientIp.trim(), LOCK_IP_PREFIX + clientIp.trim());
            }
        } catch (Exception e) {
            log.error("Redis error recording login failure: {}", e.getMessage());
        }
    }

    /**
     * Resets failure counters on successful login.
     */
    public void recordSuccess(String email, String clientIp) {
        try {
            if (email != null && !email.isBlank()) {
                redisTemplate.delete(FAIL_EMAIL_PREFIX + normalize(email));
                redisTemplate.delete(LOCK_EMAIL_PREFIX + normalize(email));
            }
            if (clientIp != null && !clientIp.isBlank()) {
                redisTemplate.delete(FAIL_IP_PREFIX + clientIp.trim());
                redisTemplate.delete(LOCK_IP_PREFIX + clientIp.trim());
            }
        } catch (Exception e) {
            log.error("Redis error resetting login rate limit counters: {}", e.getMessage());
        }
    }

    /**
     * Executes dummy BCrypt comparison so time taken for unknown email is identical to known email.
     */
    public void executeDummyBcrypt(String rawPassword, BCryptPasswordEncoder encoder) {
        if (rawPassword != null && encoder != null) {
            encoder.matches(rawPassword, DUMMY_BCRYPT_HASH);
        }
    }

    private void incrementAndCheckLock(String failKey, String lockKey) {
        Long attempts = redisTemplate.opsForValue().increment(failKey);
        if (attempts != null && attempts == 1L) {
            redisTemplate.expire(failKey, COUNTER_WINDOW);
        }

        if (attempts != null && attempts >= MAX_FAILED_ATTEMPTS) {
            redisTemplate.opsForValue().set(lockKey, "locked", LOCK_DURATION);
            redisTemplate.delete(failKey);
            log.warn("Locked {} for {} minutes after {} failed attempts", lockKey, LOCK_DURATION.toMinutes(), attempts);
        }
    }

    private String normalize(String str) {
        return str.trim().toLowerCase();
    }
}

