package com.aps.ficcado_crm_backend.service;

import com.aps.ficcado_crm_backend.exception.SessionServiceUnavailableException;
import com.aps.ficcado_crm_backend.session.CustomerSession;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Server-side Customer Session Management Service backed by dedicated Redis (Port 6380, noeviction).
 *
 * Implements:
 * - VW-007: Hashed session keys (SHA-256). Redis stores hashed session IDs; raw tokens are never persisted.
 * - VW-005: Atomic validate-and-refresh using Redis setIfPresent (SET ... XX) to guarantee zero resurrected sessions.
 * - VW-006: Sorted-set reverse index with TTL; max 5 concurrent sessions per customer, oldest dropped.
 * - VW-033: Bounded retry for session deletion on logout.
 */
@Slf4j
@Service
public class CustomerSessionService {

    public static final String SESSION_KEY_PREFIX = "session:cust:";
    public static final String CUSTOMER_SESSIONS_PREFIX = "cust:sessions:";
    public static final int MAX_SESSIONS_PER_CUSTOMER = 5;
    public static final long ABSOLUTE_TIMEOUT_SECONDS = 86400L; // 24 hours (Decision O-1)

    private final RedisTemplate<String, String> sessionRedisTemplate;
    private final ObjectMapper objectMapper;
    private final SecureRandom secureRandom = new SecureRandom();

    @Value("${app.session.idle-timeout-seconds:1800}")
    private long idleTimeoutSeconds = 1800L;

    public CustomerSessionService(
            @Qualifier("sessionRedisTemplate") RedisTemplate<String, String> sessionRedisTemplate,
            ObjectMapper objectMapper) {
        this.sessionRedisTemplate = sessionRedisTemplate;
        this.objectMapper = objectMapper;
    }

    public void setIdleTimeoutSeconds(long idleTimeoutSeconds) {
        this.idleTimeoutSeconds = idleTimeoutSeconds;
    }

    public long getIdleTimeoutSeconds() {
        return this.idleTimeoutSeconds;
    }

    /**
     * Hashes the raw 256-bit session token with SHA-256 for Redis storage (VW-007).
     */
    public static String hashSessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return "";
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(sessionId.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", e);
        }
    }

    /**
     * Creates a new 256-bit SecureRandom customer session in Redis (VW-006, VW-007).
     *
     * Reverse index is a Redis Sorted Set (ZSET) scored by creation epoch millisecond.
     * Enforces maximum 5 sessions per customer: drops and deletes the oldest sessions if exceeded.
     */
    public CustomerSession createSession(Long customerId) {
        if (customerId == null) {
            throw new IllegalArgumentException("Customer ID cannot be null");
        }

        byte[] randomBytes = new byte[32]; // 256 bits
        secureRandom.nextBytes(randomBytes);
        String rawSessionId = HexFormat.of().formatHex(randomBytes);
        String hashedSid = hashSessionId(rawSessionId);

        Instant now = Instant.now();
        CustomerSession sessionForRedis = new CustomerSession(hashedSid, customerId, now, now, null);

        try {
            String json = objectMapper.writeValueAsString(sessionForRedis);
            String sessionKey = SESSION_KEY_PREFIX + hashedSid;
            String userZSetKey = CUSTOMER_SESSIONS_PREFIX + customerId;

            // 1. Store session payload under hashed key with idle TTL (VW-007)
            sessionRedisTemplate.opsForValue().set(sessionKey, json, Duration.ofSeconds(idleTimeoutSeconds));

            // 2. Add to reverse index sorted set with creation timestamp score (VW-006)
            double score = (double) now.toEpochMilli();
            sessionRedisTemplate.opsForZSet().add(userZSetKey, hashedSid, score);

            // 3. Set TTL on sorted set so reverse index automatically expires (VW-006)
            long zsetTtl = Math.max(idleTimeoutSeconds, 86400L); // at least 24h
            sessionRedisTemplate.expire(userZSetKey, Duration.ofSeconds(zsetTtl));

            // 4. Enforce max 5 sessions: drop oldest if count > 5 (VW-006)
            Long count = sessionRedisTemplate.opsForZSet().zCard(userZSetKey);
            if (count != null && count > MAX_SESSIONS_PER_CUSTOMER) {
                long toRemove = count - MAX_SESSIONS_PER_CUSTOMER;
                Set<String> oldestHashedSids = sessionRedisTemplate.opsForZSet().range(userZSetKey, 0, toRemove - 1);
                if (oldestHashedSids != null && !oldestHashedSids.isEmpty()) {
                    for (String oldSid : oldestHashedSids) {
                        sessionRedisTemplate.delete(SESSION_KEY_PREFIX + oldSid);
                        sessionRedisTemplate.opsForZSet().remove(userZSetKey, oldSid);
                        log.info("Dropped oldest customer session due to max 5 session limit [customerId={}, droppedHashedSid={}]",
                                customerId, oldSid);
                    }
                }
            }

            log.info("Created customer session [customerId={}, hashedSid={}]", customerId, hashedSid);
            // Return CustomerSession containing rawSessionId for client token issuance
            return new CustomerSession(rawSessionId, customerId, now, now, null);
        } catch (Exception e) {
            log.error("Failed to create customer session in Redis [customerId={}]: {}", customerId, e.getMessage());
            throw new SessionServiceUnavailableException("Session service temporarily unavailable", e);
        }
    }

    /**
     * Validates a session by sessionId (VW-005, VW-007).
     *
     * Atomic validate-and-refresh:
     * When isUserInitiated is true, refreshes the sliding idle timeout using setIfPresent (SET ... XX).
     * If the session was deleted concurrently by logout or expiration, setIfPresent returns false,
     * preventing resurrection of deleted sessions.
     */
    public Optional<CustomerSession> validateSession(String sessionId, boolean isUserInitiated) {
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }

        String hashedSid = hashSessionId(sessionId);
        String sessionKey = SESSION_KEY_PREFIX + hashedSid;

        try {
            String json = sessionRedisTemplate.opsForValue().get(sessionKey);
            if (json == null || json.isBlank()) {
                return Optional.empty();
            }

            CustomerSession session = objectMapper.readValue(json, CustomerSession.class);

            // Enforce 24-hour absolute session lifetime from creation (Decision O-1)
            Instant absoluteExpiry = session.createdAt().plus(Duration.ofSeconds(ABSOLUTE_TIMEOUT_SECONDS));
            Instant now = Instant.now();
            if (now.isAfter(absoluteExpiry)) {
                log.info("Customer session exceeded 24-hour absolute lifetime [hashedSid={}, customerId={}]",
                        hashedSid, session.customerId());
                deleteSession(sessionId);
                return Optional.empty();
            }

            if (session.isPaused()) {
                // Session is paused for payment — counts as active without changing TTL
                return Optional.of(session);
            }

            if (isUserInitiated) {
                // Atomic validate-and-refresh (VW-005): update only if key exists (SET ... XX)
                long remainingAbsolute = Duration.between(now, absoluteExpiry).toSeconds();
                long refreshTtl = Math.min(idleTimeoutSeconds, remainingAbsolute);
                if (refreshTtl <= 0) {
                    log.info("Session absolute lifetime expired during refresh [hashedSid={}]", hashedSid);
                    deleteSession(sessionId);
                    return Optional.empty();
                }

                CustomerSession updated = new CustomerSession(
                        session.sessionId(),
                        session.customerId(),
                        session.createdAt(),
                        now,
                        null
                );
                String updatedJson = objectMapper.writeValueAsString(updated);
                Boolean updatedOk = sessionRedisTemplate.opsForValue().setIfPresent(
                        sessionKey, updatedJson, Duration.ofSeconds(refreshTtl)
                );

                if (Boolean.FALSE.equals(updatedOk)) {
                    // Session was deleted concurrently during the call — do not resurrect
                    log.debug("Session deleted concurrently during sliding refresh [hashedSid={}]", hashedSid);
                    return Optional.empty();
                }
                return Optional.of(updated);
            }

            return Optional.of(session);
        } catch (Exception e) {
            log.error("Error validating session in Redis [hashedSid={}]: {}", hashedSid, e.getMessage());
            throw new SessionServiceUnavailableException("Session service temporarily unavailable", e);
        }
    }

    /**
     * Read-only lookup of session without refreshing activity or expiration.
     */
    public Optional<CustomerSession> getSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }

        String hashedSid = hashSessionId(sessionId);
        String sessionKey = SESSION_KEY_PREFIX + hashedSid;
        try {
            String json = sessionRedisTemplate.opsForValue().get(sessionKey);
            if (json == null || json.isBlank()) {
                return Optional.empty();
            }
            CustomerSession session = objectMapper.readValue(json, CustomerSession.class);
            return Optional.of(session);
        } catch (Exception e) {
            log.error("Error reading session from Redis [hashedSid={}]: {}", hashedSid, e.getMessage());
            throw new SessionServiceUnavailableException("Session service temporarily unavailable", e);
        }
    }

    /**
     * Returns remaining TTL in seconds for the session without extending it.
     */
    public long getRemainingSeconds(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return 0;
        }

        String hashedSid = hashSessionId(sessionId);
        String sessionKey = SESSION_KEY_PREFIX + hashedSid;
        try {
            Long ttl = sessionRedisTemplate.getExpire(sessionKey, TimeUnit.SECONDS);
            return (ttl != null && ttl > 0) ? ttl : 0;
        } catch (Exception e) {
            log.error("Error getting session TTL from Redis [hashedSid={}]: {}", hashedSid, e.getMessage());
            throw new SessionServiceUnavailableException("Session service temporarily unavailable", e);
        }
    }

    /**
     * Touch keep-alive endpoint: refreshes sliding idle timeout.
     */
    public Optional<CustomerSession> touchSession(String sessionId) {
        return validateSession(sessionId, true);
    }

    /**
     * Pauses session for up to 15 minutes (for payment flows).
     */
    public Optional<CustomerSession> pauseSession(String sessionId, int minutes) {
        int clampedMinutes = Math.min(Math.max(minutes, 1), 15);
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }

        String hashedSid = hashSessionId(sessionId);
        String sessionKey = SESSION_KEY_PREFIX + hashedSid;
        try {
            String json = sessionRedisTemplate.opsForValue().get(sessionKey);
            if (json == null || json.isBlank()) {
                return Optional.empty();
            }

            CustomerSession existing = objectMapper.readValue(json, CustomerSession.class);
            Instant pausedUntil = Instant.now().plus(Duration.ofMinutes(clampedMinutes));
            CustomerSession paused = new CustomerSession(
                    existing.sessionId(),
                    existing.customerId(),
                    existing.createdAt(),
                    Instant.now(),
                    pausedUntil
            );

            long pauseSeconds = clampedMinutes * 60L + 60L; // buffer
            long ttlSeconds = Math.max(idleTimeoutSeconds, pauseSeconds);
            String updatedJson = objectMapper.writeValueAsString(paused);
            Boolean updatedOk = sessionRedisTemplate.opsForValue().setIfPresent(
                    sessionKey, updatedJson, Duration.ofSeconds(ttlSeconds)
            );

            if (Boolean.FALSE.equals(updatedOk)) {
                return Optional.empty();
            }

            log.info("Paused customer session [hashedSid={}, customerId={}, minutes={}]",
                    hashedSid, existing.customerId(), clampedMinutes);
            return Optional.of(paused);
        } catch (Exception e) {
            log.error("Error pausing session in Redis [hashedSid={}]: {}", hashedSid, e.getMessage());
            throw new SessionServiceUnavailableException("Session service temporarily unavailable", e);
        }
    }

    /**
     * Deletes single session from Redis with bounded retry (VW-033).
     */
    public void deleteSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) return;

        String hashedSid = hashSessionId(sessionId);
        String sessionKey = SESSION_KEY_PREFIX + hashedSid;

        int maxAttempts = 3;
        Exception lastException = null;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                String json = sessionRedisTemplate.opsForValue().get(sessionKey);
                if (json != null && !json.isBlank()) {
                    CustomerSession session = objectMapper.readValue(json, CustomerSession.class);
                    String userZSetKey = CUSTOMER_SESSIONS_PREFIX + session.customerId();
                    sessionRedisTemplate.opsForZSet().remove(userZSetKey, hashedSid);
                }
                sessionRedisTemplate.delete(sessionKey);
                log.info("Deleted customer session from Redis [hashedSid={}, attempt={}]", hashedSid, attempt);
                return;
            } catch (Exception e) {
                lastException = e;
                log.warn("Redis deleteSession attempt {}/{} failed for [hashedSid={}]: {}",
                        attempt, maxAttempts, hashedSid, e.getMessage());
                if (attempt < maxAttempts) {
                    try {
                        Thread.sleep(50L * attempt);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }

        log.error("Failed to delete customer session in Redis after {} attempts [hashedSid={}]: {}",
                maxAttempts, hashedSid, lastException != null ? lastException.getMessage() : "unknown");
        throw new SessionServiceUnavailableException("Session service temporarily unavailable during deletion", lastException);
    }

    /**
     * Deletes all sessions for a customer (on password change).
     */
    public void deleteAllSessionsForCustomer(Long customerId) {
        if (customerId == null) return;

        String userZSetKey = CUSTOMER_SESSIONS_PREFIX + customerId;
        try {
            Set<String> hashedSids = sessionRedisTemplate.opsForZSet().range(userZSetKey, 0, -1);
            if (hashedSids != null && !hashedSids.isEmpty()) {
                for (String sid : hashedSids) {
                    sessionRedisTemplate.delete(SESSION_KEY_PREFIX + sid);
                }
            }
            sessionRedisTemplate.delete(userZSetKey);
            log.info("Deleted all sessions for customer [customerId={}, count={}]",
                    customerId, hashedSids != null ? hashedSids.size() : 0);
        } catch (Exception e) {
            log.error("Error deleting all sessions for customer: {}", e.getMessage());
            throw new SessionServiceUnavailableException("Session service temporarily unavailable", e);
        }
    }
}
