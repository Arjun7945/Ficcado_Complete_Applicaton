package com.aps.ficcado_payment_gateway_data.service;

import com.aps.ficcado_payment_gateway_data.entity.OutboxEvent;
import com.aps.ficcado_payment_gateway_data.repository.OutboxEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxEventRelayServiceTest {

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @Mock
    private RabbitOrderNotificationPublisher mockRabbitPublisher;

    @Mock
    private RestTemplate mockRestTemplate;

    private OutboxEventRelayService relayService;

    @BeforeEach
    void setUp() {
        relayService = new OutboxEventRelayService(outboxEventRepository, mockRabbitPublisher);
        ReflectionTestUtils.setField(relayService, "restTemplate", mockRestTemplate);
        ReflectionTestUtils.setField(relayService, "websiteDataUrl", "http://localhost:8082");
        ReflectionTestUtils.setField(relayService, "internalSecret", "test-secret");
        ReflectionTestUtils.setField(relayService, "outboxTransport", "AMQP");
    }

    @Test
    @DisplayName("Should successfully relay pending outbox events via RabbitMQ and mark as SENT")
    void testRelayPendingEventsAmqpSuccess() {
        OutboxEvent event = OutboxEvent.builder()
                .id(1L)
                .aggregateId("TX-12345")
                .eventType("order-status")
                .payload("{\"status\":\"COMPLETED\"}")
                .status("PENDING")
                .createdAt(Instant.now())
                .build();

        when(outboxEventRepository.findTop50ByStatusOrderByCreatedAtAsc("PENDING"))
                .thenReturn(List.of(event));

        int dispatched = relayService.relayPendingEventsNow();

        assertEquals(1, dispatched);
        assertEquals("SENT", event.getStatus());
        assertNotNull(event.getProcessedAt());

        verify(mockRabbitPublisher, times(1)).publish(eq("order.status.completed"), eq("{\"status\":\"COMPLETED\"}"), eq("TX-12345"));
        verify(outboxEventRepository, times(1)).save(event);
        verifyNoInteractions(mockRestTemplate);
    }

    @Test
    @DisplayName("Should successfully relay pending outbox events via HTTP when transport=HTTP")
    void testRelayPendingEventsHttpSuccess() {
        ReflectionTestUtils.setField(relayService, "outboxTransport", "HTTP");

        OutboxEvent event = OutboxEvent.builder()
                .id(1L)
                .aggregateId("TX-12345")
                .eventType("order-status")
                .payload("{\"status\":\"COMPLETED\"}")
                .status("PENDING")
                .createdAt(Instant.now())
                .build();

        when(outboxEventRepository.findTop50ByStatusOrderByCreatedAtAsc("PENDING"))
                .thenReturn(List.of(event));

        when(mockRestTemplate.postForEntity(eq("http://localhost:8082/api/internal/notifications/order-status"), any(HttpEntity.class), eq(String.class)))
                .thenReturn(new ResponseEntity<>("{\"success\":true}", HttpStatus.OK));

        int dispatched = relayService.relayPendingEventsNow();

        assertEquals(1, dispatched);
        assertEquals("SENT", event.getStatus());
        assertNotNull(event.getProcessedAt());

        verify(outboxEventRepository, times(1)).save(event);
        verifyNoInteractions(mockRabbitPublisher);
    }

    @Test
    @DisplayName("Should return 0 and skip publish when no pending events exist")
    void testRelayPendingEventsEmpty() {
        when(outboxEventRepository.findTop50ByStatusOrderByCreatedAtAsc("PENDING"))
                .thenReturn(Collections.emptyList());

        int dispatched = relayService.relayPendingEventsNow();

        assertEquals(0, dispatched);
        verifyNoInteractions(mockRabbitPublisher);
        verifyNoInteractions(mockRestTemplate);
        verify(outboxEventRepository, never()).save(any());
    }

    @Test
    @DisplayName("Should keep event as PENDING if RabbitMQ publish throws an exception")
    void testRelayPendingEventsAmqpFailure() {
        OutboxEvent event = OutboxEvent.builder()
                .id(2L)
                .aggregateId("TX-FAIL")
                .eventType("order-status")
                .payload("{\"status\":\"FAILED\"}")
                .status("PENDING")
                .createdAt(Instant.now())
                .build();

        when(outboxEventRepository.findTop50ByStatusOrderByCreatedAtAsc("PENDING"))
                .thenReturn(List.of(event));

        doThrow(new RuntimeException("RabbitMQ connection dropped"))
                .when(mockRabbitPublisher).publish(anyString(), anyString(), anyString());

        int dispatched = relayService.relayPendingEventsNow();

        assertEquals(0, dispatched);
        assertEquals("PENDING", event.getStatus());
        assertNull(event.getProcessedAt());
        verify(outboxEventRepository, never()).save(event);
    }
}
