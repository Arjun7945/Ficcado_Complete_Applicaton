package com.aps.ficcado_payment_gateway_data.service;

import com.aps.ficcado_payment_gateway_data.entity.OutboxEvent;
import com.aps.ficcado_payment_gateway_data.repository.OutboxEventRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.time.Instant;
import java.util.List;

/**
 * Background relay service for outbox events (VW-013 & P2-8).
 * Scans for PENDING outbox events and pushes them to RabbitMQ (default)
 * or falls back to synchronous HTTP if configured. Guarded by ShedLock.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.outbox.relay-enabled", havingValue = "true", matchIfMissing = true)
public class OutboxEventRelayService {

    private final OutboxEventRepository outboxEventRepository;
    private final RabbitOrderNotificationPublisher rabbitPublisher;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    @Value("${app.outbox.transport:AMQP}")
    private String outboxTransport = "AMQP";

    @Value("${app.website-data.url:http://localhost:8082}")
    private String websiteDataUrl;

    @Value("${app.website-data.internal-secret:}")
    private String internalSecret;

    @Autowired
    public OutboxEventRelayService(OutboxEventRepository outboxEventRepository,
                                  @Autowired(required = false) RabbitOrderNotificationPublisher rabbitPublisher) {
        this.outboxEventRepository = outboxEventRepository;
        this.rabbitPublisher = rabbitPublisher;
        this.restTemplate = com.aps.ficcado_payment_gateway_data.config.HttpClientConfig.createTimeoutRestTemplate();
        this.objectMapper = new ObjectMapper();
    }

    public OutboxEventRelayService(OutboxEventRepository outboxEventRepository) {
        this(outboxEventRepository, null);
    }

    @Scheduled(fixedDelayString = "${app.outbox.relay-fixed-delay-ms:5000}")
    @SchedulerLock(name = "outboxRelayLock", lockAtLeastFor = "PT2S", lockAtMostFor = "PT4S")
    public void scheduleRelayPendingEvents() {
        relayPendingEventsNow();
    }

    /**
     * Relays all currently pending outbox events up to batch size 50.
     * Can be invoked directly in integration tests or by the scheduler.
     *
     * @return number of successfully relayed events
     */
    public int relayPendingEventsNow() {
        List<OutboxEvent> pendingEvents = outboxEventRepository.findTop50ByStatusOrderByCreatedAtAsc("PENDING");
        if (pendingEvents.isEmpty()) {
            return 0;
        }

        log.debug("Found {} pending outbox event(s) to relay via transport={}", pendingEvents.size(), outboxTransport);
        int dispatched = 0;

        for (OutboxEvent event : pendingEvents) {
            try {
                if ("AMQP".equalsIgnoreCase(outboxTransport) && rabbitPublisher != null) {
                    String status = "unknown";
                    try {
                        JsonNode node = objectMapper.readTree(event.getPayload());
                        if (node.hasNonNull("status")) {
                            status = node.get("status").asText().toLowerCase();
                        }
                    } catch (Exception ignored) {}

                    String routingKey = "order.status." + status;
                    rabbitPublisher.publish(routingKey, event.getPayload(), event.getAggregateId());

                    event.setStatus("SENT");
                    event.setProcessedAt(Instant.now());
                    outboxEventRepository.save(event);
                    dispatched++;
                    log.info("Relayed outbox event [id={}, aggregateId={}, eventType={}] to RabbitMQ routingKey='{}'",
                            event.getId(), event.getAggregateId(), event.getEventType(), routingKey);
                } else {
                    // Fallback to HTTP
                    HttpHeaders headers = new HttpHeaders();
                    headers.setContentType(MediaType.APPLICATION_JSON);
                    headers.set("X-Internal-Secret", internalSecret);

                    HttpEntity<String> entity = new HttpEntity<>(event.getPayload(), headers);
                    String targetUrl = websiteDataUrl + "/api/internal/notifications/order-status";

                    ResponseEntity<String> response = restTemplate.postForEntity(targetUrl, entity, String.class);
                    if (response.getStatusCode().is2xxSuccessful()) {
                        event.setStatus("SENT");
                        event.setProcessedAt(Instant.now());
                        outboxEventRepository.save(event);
                        dispatched++;
                        log.info("Relayed outbox event [id={}, aggregateId={}, eventType={}] to website-data via HTTP",
                                event.getId(), event.getAggregateId(), event.getEventType());
                    } else {
                        log.warn("Website-data returned non-2xx status {} for outbox event id={}",
                                response.getStatusCode(), event.getId());
                    }
                }
            } catch (Exception ex) {
                log.error("Failed to relay outbox event id={} [aggregateId={}]: {}",
                        event.getId(), event.getAggregateId(), ex.getMessage());
            }
        }

        return dispatched;
    }
}
