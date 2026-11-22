package com.aps.ficcado_crm_backend.service;

import com.aps.ficcado_crm_backend.exception.SessionServiceUnavailableException;
import com.aps.ficcado_crm_backend.session.CustomerSession;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.ZSetOperations;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class CustomerSessionServiceTest {

    @Mock
    private RedisTemplate<String, String> sessionRedisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private ZSetOperations<String, String> zSetOperations;

    private ObjectMapper objectMapper;
    private CustomerSessionService customerSessionService;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        customerSessionService = new CustomerSessionService(sessionRedisTemplate, objectMapper);
        customerSessionService.setIdleTimeoutSeconds(3600);
    }

    @Test
    @DisplayName("1. createSession creates 256-bit SecureRandom hex session and stores in Redis with hashed key (VW-007)")
    void testCreateSession_StoresInRedisWithConfiguredTtl() {
        when(sessionRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(sessionRedisTemplate.opsForZSet()).thenReturn(zSetOperations);
        when(zSetOperations.zCard(eq("cust:sessions:101"))).thenReturn(1L);

        CustomerSession session = customerSessionService.createSession(101L);

        assertThat(session).isNotNull();
        assertThat(session.customerId()).isEqualTo(101L);
        assertThat(session.sessionId()).hasSize(64); // 256 bits = 32 bytes = 64 hex chars
        assertThat(session.sessionId()).matches("^[0-9a-f]{64}$");

        String expectedHashedSid = CustomerSessionService.hashSessionId(session.sessionId());

        verify(valueOperations).set(
                eq("session:cust:" + expectedHashedSid),
                anyString(),
                eq(Duration.ofSeconds(3600))
        );
        verify(zSetOperations).add(
                eq("cust:sessions:101"),
                eq(expectedHashedSid),
                anyDouble()
        );
        verify(sessionRedisTemplate).expire(eq("cust:sessions:101"), any(Duration.class));
    }

    @Test
    @DisplayName("2. validateSession with user-initiated request extends 3600s sliding window atomically via setIfPresent (VW-005)")
    void testActivity_ExtendsSlidingWindow() throws Exception {
        when(sessionRedisTemplate.opsForValue()).thenReturn(valueOperations);

        String rawSid = "a".repeat(64);
        String hashedSid = CustomerSessionService.hashSessionId(rawSid);
        CustomerSession existing = new CustomerSession(hashedSid, 101L, Instant.now().minusSeconds(100), Instant.now().minusSeconds(100), null);
        String json = objectMapper.writeValueAsString(existing);

        when(valueOperations.get("session:cust:" + hashedSid)).thenReturn(json);
        when(valueOperations.setIfPresent(eq("session:cust:" + hashedSid), anyString(), eq(Duration.ofSeconds(3600)))).thenReturn(true);

        Optional<CustomerSession> validated = customerSessionService.validateSession(rawSid, true);

        assertThat(validated).isPresent();
        assertThat(validated.get().customerId()).isEqualTo(101L);

        // Verify setIfPresent was called (SET ... XX atomic update)
        verify(valueOperations).setIfPresent(
                eq("session:cust:" + hashedSid),
                anyString(),
                eq(Duration.ofSeconds(3600))
        );
    }

    @Test
    @DisplayName("3. validateSession prevents session resurrection when deleted concurrently (VW-005)")
    void testValidateSession_PreventsResurrection_WhenDeletedConcurrently() throws Exception {
        when(sessionRedisTemplate.opsForValue()).thenReturn(valueOperations);

        String rawSid = "r".repeat(64);
        String hashedSid = CustomerSessionService.hashSessionId(rawSid);
        CustomerSession existing = new CustomerSession(hashedSid, 101L, Instant.now().minusSeconds(100), Instant.now().minusSeconds(100), null);
        String json = objectMapper.writeValueAsString(existing);

        when(valueOperations.get("session:cust:" + hashedSid)).thenReturn(json);
        // Simulate concurrent logout deleting the key -> setIfPresent returns false
        when(valueOperations.setIfPresent(eq("session:cust:" + hashedSid), anyString(), eq(Duration.ofSeconds(3600)))).thenReturn(false);

        Optional<CustomerSession> validated = customerSessionService.validateSession(rawSid, true);

        // Must NOT resurrect: returns empty
        assertThat(validated).isEmpty();
    }

    @Test
    @DisplayName("4. validateSession with background request (X-Ficcado-Background: 1) does NOT extend sliding window")
    void testBackgroundHeader_DoesNotExtendSlidingWindow() throws Exception {
        when(sessionRedisTemplate.opsForValue()).thenReturn(valueOperations);

        String rawSid = "b".repeat(64);
        String hashedSid = CustomerSessionService.hashSessionId(rawSid);
        CustomerSession existing = new CustomerSession(hashedSid, 101L, Instant.now().minusSeconds(100), Instant.now().minusSeconds(100), null);
        String json = objectMapper.writeValueAsString(existing);

        when(valueOperations.get("session:cust:" + hashedSid)).thenReturn(json);

        Optional<CustomerSession> validated = customerSessionService.validateSession(rawSid, false);

        assertThat(validated).isPresent();
        assertThat(validated.get().customerId()).isEqualTo(101L);

        verify(valueOperations, never()).set(anyString(), anyString(), any(Duration.class));
        verify(valueOperations, never()).setIfPresent(anyString(), anyString(), any(Duration.class));
    }

    @Test
    @DisplayName("5. deleteSession deletes single session on customer logout with retry (VW-033)")
    void testLogout_DeletesSessionFromRedis() throws Exception {
        when(sessionRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(sessionRedisTemplate.opsForZSet()).thenReturn(zSetOperations);

        String rawSid = "c".repeat(64);
        String hashedSid = CustomerSessionService.hashSessionId(rawSid);
        CustomerSession existing = new CustomerSession(hashedSid, 101L, Instant.now(), Instant.now(), null);
        when(valueOperations.get("session:cust:" + hashedSid)).thenReturn(objectMapper.writeValueAsString(existing));

        customerSessionService.deleteSession(rawSid);

        verify(sessionRedisTemplate).delete("session:cust:" + hashedSid);
        verify(zSetOperations).remove("cust:sessions:101", hashedSid);
    }

    @Test
    @DisplayName("6. deleteAllSessionsForCustomer invalidates all sessions on password change via ZSet (VW-006)")
    void testPasswordChange_DeletesAllSessionsForCustomer() {
        when(sessionRedisTemplate.opsForZSet()).thenReturn(zSetOperations);

        String sid1 = "d1".repeat(32);
        String sid2 = "d2".repeat(32);
        when(zSetOperations.range("cust:sessions:101", 0, -1)).thenReturn(Set.of(sid1, sid2));

        customerSessionService.deleteAllSessionsForCustomer(101L);

        verify(sessionRedisTemplate).delete("session:cust:" + sid1);
        verify(sessionRedisTemplate).delete("session:cust:" + sid2);
        verify(sessionRedisTemplate).delete("cust:sessions:101");
    }

    @Test
    @DisplayName("7. Sixth login drops the oldest session to enforce max 5 concurrent sessions (VW-006)")
    void testSixthLogin_DropsOldestSession_Max5Limit() {
        when(sessionRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(sessionRedisTemplate.opsForZSet()).thenReturn(zSetOperations);

        // When 6th session is added, zCard returns 6
        when(zSetOperations.zCard("cust:sessions:101")).thenReturn(6L);
        String oldestHashedSid = "oldest_hashed_sid_12345";
        when(zSetOperations.range("cust:sessions:101", 0, 0)).thenReturn(Set.of(oldestHashedSid));

        CustomerSession session = customerSessionService.createSession(101L);

        assertThat(session).isNotNull();
        // Verifies oldest session is deleted from Redis value store and removed from ZSet
        verify(sessionRedisTemplate).delete("session:cust:" + oldestHashedSid);
        verify(zSetOperations).remove("cust:sessions:101", oldestHashedSid);
    }

    @Test
    @DisplayName("8. Paused session for payment window counts as active without expiring")
    void testPausedSession_SurvivesAndCountsAsActive() throws Exception {
        when(sessionRedisTemplate.opsForValue()).thenReturn(valueOperations);

        String rawSid = "e".repeat(64);
        String hashedSid = CustomerSessionService.hashSessionId(rawSid);
        Instant pausedUntil = Instant.now().plusSeconds(900); // 15 mins
        CustomerSession pausedSession = new CustomerSession(hashedSid, 101L, Instant.now().minusSeconds(1000), Instant.now().minusSeconds(1000), pausedUntil);

        when(valueOperations.get("session:cust:" + hashedSid)).thenReturn(objectMapper.writeValueAsString(pausedSession));

        Optional<CustomerSession> validated = customerSessionService.validateSession(rawSid, true);

        assertThat(validated).isPresent();
        assertThat(validated.get().isPaused()).isTrue();
    }

    @Test
    @DisplayName("9. pauseSession clamps duration to 15 minutes max and sets pausedUntil")
    void testPauseSession_ClampedTo15Minutes() throws Exception {
        when(sessionRedisTemplate.opsForValue()).thenReturn(valueOperations);

        String rawSid = "f".repeat(64);
        String hashedSid = CustomerSessionService.hashSessionId(rawSid);
        CustomerSession existing = new CustomerSession(hashedSid, 101L, Instant.now(), Instant.now(), null);
        when(valueOperations.get("session:cust:" + hashedSid)).thenReturn(objectMapper.writeValueAsString(existing));
        when(valueOperations.setIfPresent(eq("session:cust:" + hashedSid), anyString(), any(Duration.class))).thenReturn(true);

        Optional<CustomerSession> paused = customerSessionService.pauseSession(rawSid, 30); // Requested 30 mins, must clamp to 15

        assertThat(paused).isPresent();
        assertThat(paused.get().pausedUntil()).isNotNull();
        long diffSeconds = Duration.between(Instant.now(), paused.get().pausedUntil()).toSeconds();
        assertThat(diffSeconds).isBetween(890L, 910L);
    }

    @Test
    @DisplayName("10. Redis down throws SessionServiceUnavailableException (503 fail-closed)")
    void testRedisDown_ThrowsSessionServiceUnavailableException_FailsClosed() {
        when(sessionRedisTemplate.opsForValue()).thenThrow(new RedisConnectionFailureException("Redis connection refused"));

        assertThatThrownBy(() -> customerSessionService.createSession(101L))
                .isInstanceOf(SessionServiceUnavailableException.class)
                .hasMessageContaining("Session service temporarily unavailable");

        assertThatThrownBy(() -> customerSessionService.validateSession("some-sid", true))
                .isInstanceOf(SessionServiceUnavailableException.class);

        assertThatThrownBy(() -> customerSessionService.getSession("some-sid"))
                .isInstanceOf(SessionServiceUnavailableException.class);
    }

    @Test
    @DisplayName("11. Tampered or non-existent session returns Optional.empty")
    void testTamperedOrNonExistentSession_ReturnsEmpty() {
        when(sessionRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(anyString())).thenReturn(null);

        Optional<CustomerSession> session = customerSessionService.validateSession("unknown", true);
        assertThat(session).isEmpty();

        Optional<CustomerSession> readOnly = customerSessionService.getSession("unknown");
        assertThat(readOnly).isEmpty();

        assertThat(customerSessionService.validateSession(null, true)).isEmpty();
        assertThat(customerSessionService.validateSession("", true)).isEmpty();
    }

    @Test
    @DisplayName("12. touchSession refreshes session and extends sliding window to 3600s atomically")
    void testTouchSession_RefreshesSession() throws Exception {
        when(sessionRedisTemplate.opsForValue()).thenReturn(valueOperations);

        String rawSid = "g".repeat(64);
        String hashedSid = CustomerSessionService.hashSessionId(rawSid);
        CustomerSession existing = new CustomerSession(hashedSid, 101L, Instant.now().minusSeconds(300), Instant.now().minusSeconds(300), null);
        when(valueOperations.get("session:cust:" + hashedSid)).thenReturn(objectMapper.writeValueAsString(existing));
        when(valueOperations.setIfPresent(eq("session:cust:" + hashedSid), anyString(), eq(Duration.ofSeconds(3600)))).thenReturn(true);

        Optional<CustomerSession> touched = customerSessionService.touchSession(rawSid);

        assertThat(touched).isPresent();
        verify(valueOperations).setIfPresent(eq("session:cust:" + hashedSid), anyString(), eq(Duration.ofSeconds(3600)));
    }

    @Test
    @DisplayName("13. BN5-04 / O-1: Session past 24-hour absolute maximum lifetime is expired and deleted")
    void testValidateSession_AbsoluteTimeoutEnforced() throws Exception {
        when(sessionRedisTemplate.opsForValue()).thenReturn(valueOperations);
        when(sessionRedisTemplate.opsForZSet()).thenReturn(zSetOperations);

        String rawSid = "h".repeat(64);
        String hashedSid = CustomerSessionService.hashSessionId(rawSid);
        // Created 25 hours ago, last accessed 5 minutes ago (within idle, but past absolute)
        CustomerSession expiredAbsolute = new CustomerSession(
                hashedSid, 101L,
                Instant.now().minus(Duration.ofHours(25)),
                Instant.now().minus(Duration.ofMinutes(5)),
                null
        );
        when(valueOperations.get("session:cust:" + hashedSid)).thenReturn(objectMapper.writeValueAsString(expiredAbsolute));

        Optional<CustomerSession> validated = customerSessionService.validateSession(rawSid, true);

        assertThat(validated).isEmpty();
        verify(sessionRedisTemplate).delete("session:cust:" + hashedSid);
    }

    @Test
    @DisplayName("14. BN5-04 / O-1: Sliding window is bounded by remaining absolute lifetime")
    void testValidateSession_SlidingWindowBoundedByAbsoluteLifetime() throws Exception {
        when(sessionRedisTemplate.opsForValue()).thenReturn(valueOperations);

        customerSessionService.setIdleTimeoutSeconds(1800); // 30 min idle

        String rawSid = "j".repeat(64);
        String hashedSid = CustomerSessionService.hashSessionId(rawSid);
        // Created 23 hours and 45 minutes ago (only 15 minutes = 900 seconds remaining of 24h absolute cap)
        CustomerSession nearExpiry = new CustomerSession(
                hashedSid, 101L,
                Instant.now().minus(Duration.ofMinutes(1425)),
                Instant.now().minus(Duration.ofMinutes(5)),
                null
        );
        when(valueOperations.get("session:cust:" + hashedSid)).thenReturn(objectMapper.writeValueAsString(nearExpiry));
        when(valueOperations.setIfPresent(eq("session:cust:" + hashedSid), anyString(), any(Duration.class))).thenReturn(true);

        Optional<CustomerSession> validated = customerSessionService.validateSession(rawSid, true);

        assertThat(validated).isPresent();
        // The refresh TTL must be bounded to <= 900 seconds (remaining absolute), NOT 1800 seconds
        org.mockito.ArgumentCaptor<Duration> durationCaptor = org.mockito.ArgumentCaptor.forClass(Duration.class);
        verify(valueOperations).setIfPresent(eq("session:cust:" + hashedSid), anyString(), durationCaptor.capture());
        assertThat(durationCaptor.getValue().getSeconds()).isLessThanOrEqualTo(905);
        assertThat(durationCaptor.getValue().getSeconds()).isGreaterThan(800);
    }
}
