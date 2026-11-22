# Design Note: RabbitMQ Order Notifications & Dead-Letter Architecture (VW-013)

**Document:** `docs/design/order-notification-rabbitmq.md`  
**Date:** 2026-11-10  
**Target Wave:** Wave 4 (Quality & Features)  
**Governing Documents:** `part5.md` Section Wave 4, `approvalOfExecution.md` (Decision VW-013)  
**Status:** PROPOSED — PENDING OWNER APPROVAL  

---

## 1. Problem Statement & Architectural Context

The Ficcado production stack deploys an active RabbitMQ 4.0.5 container (`ficcado-rabbitmq:5672`, management UI on port `15672`). However, as identified in finding **VW-013**, RabbitMQ is currently 100% unused by application code:
1. **Synchronous Coupling:** In `ficcado_payment_gateway_data`, `OutboxEventRelayService.java:71` polls pending outbox events from PostgreSQL and issues direct synchronous HTTP `POST` requests via `RestTemplate` to `http://localhost:8082/api/internal/notifications/order-status`.
2. **Cascading Failure Risk:** If `ficcado_website_data` is restarting, under heavy garbage collection, or experiencing elevated network latency, the payment outbox relay thread blocks for the full HTTP socket timeout (5,000 ms), delaying all pending outbox events and exhausting connection pools.
3. **Approved Direction:** Owner explicitly **approved** implementing asynchronous RabbitMQ publishing with dead-letter queue (DLQ) support and **rejected** removing the RabbitMQ container.

---

## 2. RabbitMQ Topology & Message Routing

### Exchange, Queue & Dead-Letter Configuration

```
                         [Payment Service: OutboxEventRelayService]
                                           │
                                           │ rabbitTemplate.convertAndSend
                                           ▼
                                 [ficcado.order.exchange] (Topic)
                                           │
                                           │ routingKey: order.status.<status>
                                           ▼
                                [order.notifications] (Durable Queue)
                       arguments: x-dead-letter-exchange: ficcado.order.dlx
                                  x-dead-letter-routing-key: order.notifications.dlq
                                           │
                        ┌──────────────────┴──────────────────┐
                        │ (Normal Delivery)                   │ (Exhausted / Poisoned)
                        ▼                                     ▼
      [Website-Data Service: Listener]              [ficcado.order.dlx] (Direct)
                        │                                     │
             OrderNotificationService                         ▼
                        │                          [order.notifications.dlq] (Durable)
                        ▼                                     │
           PostgreSQL (Website-Data)               [Operations Alerting & Audit]
```

### AMQP Entities Definition

| Entity | Type | Name | Attributes / Arguments | Purpose |
| :--- | :--- | :--- | :--- | :--- |
| **Main Exchange** | Topic | `ficcado.order.exchange` | `durable=true, autoDelete=false` | Broadcasts order events by routing key |
| **Main Queue** | Classic / Quorum | `order.notifications` | `durable=true`<br>`x-dead-letter-exchange: ficcado.order.dlx`<br>`x-dead-letter-routing-key: order.notifications.dlq` | Primary ingestion queue for order notifications |
| **Routing Pattern** | Binding | `order.status.*` | Exchange: `ficcado.order.exchange` → Queue: `order.notifications` | Binds order status events (`completed`, `failed`, `refunded`) |
| **DLX Exchange** | Direct | `ficcado.order.dlx` | `durable=true, autoDelete=false` | Dead-letter exchange for failed/unparseable messages |
| **DLQ Queue** | Classic | `order.notifications.dlq` | `durable=true` | Dead-letter queue for operator inspection |
| **DLQ Binding** | Binding | `order.notifications.dlq` | Exchange: `ficcado.order.dlx` → Queue: `order.notifications.dlq` | Routes all dead-lettered messages to DLQ |

---

## 3. Message Payload Schema & Serialization

Messages will be serialized using Spring AMQP's `Jackson2JsonMessageConverter` with UTF-8 encoding.

### JSON Schema (`OrderStatusNotificationMessage`)

```json
{
  "eventId": "c7a6e1a4-3f2d-4b89-a864-d62f0a1c9e54",
  "eventType": "ORDER_STATUS_CHANGED",
  "transactionId": "FIC-ORD-20261110-847291",
  "aggregateId": "847291",
  "status": "COMPLETED",
  "customerName": "Arjun Sharma",
  "customerEmail": "arjun@example.com",
  "amount": 1499.00,
  "invoiceNumber": "FIC-INV-2026-0042",
  "failureReason": null,
  "timestamp": "2026-11-10T12:00:00Z",
  "retryCount": 0
}
```

### Java DTO Definition

```java
package com.aps.ficcado_payment_gateway_data.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record OrderStatusNotificationMessage(
    UUID eventId,
    String eventType,
    String transactionId,
    String aggregateId,
    String status,
    String customerName,
    String customerEmail,
    BigDecimal amount,
    String invoiceNumber,
    String failureReason,
    Instant timestamp,
    int retryCount
) {}
```

---

## 4. Producer Architecture (`ficcado_payment_gateway_data`)

### Reliable Publishing with Outbox Pattern

The transactional outbox pattern already in place is retained to guarantee **at-least-once delivery** without distributed 2PC transactions:
1. When a payment state transitions (`PaymentVerificationService` or `PaymentWebhookService`), an `OutboxEvent` entity is saved within the local PostgreSQL transaction (`status = "PENDING"`).
2. `OutboxEventRelayService` (running on a scheduled ShedLock tick) reads top 50 pending records ordered by `createdAt ASC`.
3. For each event:
   - Serializes payload into `OrderStatusNotificationMessage`.
   - Derives routing key: `order.status.` + `status.toLowerCase()` (e.g., `order.status.completed`).
   - Publishes to `ficcado.order.exchange` via `RabbitTemplate` with confirmation.
   - Upon confirmation callback, updates `outbox_events.status = "SENT"`, `processed_at = NOW()`.
   - If broker is unreachable, message remains `PENDING` in database and will be retried on the subsequent tick without loss.

```java
@Slf4j
@Component
@RequiredArgsConstructor
public class RabbitOutboxPublisher {

    private final RabbitTemplate rabbitTemplate;

    public void publishOrderNotification(String routingKey, OrderStatusNotificationMessage message) {
        rabbitTemplate.convertAndSend(
            RabbitMqConfig.ORDER_EXCHANGE,
            routingKey,
            message,
            m -> {
                m.getMessageProperties().setMessageId(message.eventId().toString());
                m.getMessageProperties().setCorrelationId(message.transactionId());
                m.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                return m;
            }
        );
    }
}
```

---

## 5. Consumer Architecture (`ficcado_website_data`)

### Idempotent Consumer & Retry Policy

The consumer in `ficcado_website_data` processes messages asynchronously:

```java
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderNotificationListener {

    private final OrderNotificationService orderNotificationService;

    @RabbitListener(queues = RabbitMqConfig.ORDER_NOTIFICATION_QUEUE)
    public void handleOrderNotification(OrderStatusNotificationMessage message) {
        log.info("Received AMQP order notification for transactionId={}, status={}",
                message.transactionId(), message.status());

        // Adapts AMQP message to service request DTO
        OrderStatusNotificationRequest request = new OrderStatusNotificationRequest(
                message.transactionId(),
                message.status(),
                message.customerName(),
                message.customerEmail(),
                message.amount(),
                message.invoiceNumber(),
                message.failureReason()
        );

        // Service enforces exact-once processing via orderNotificationRepository.existsByTransactionId()
        orderNotificationService.processOrderStatus(request);
    }
}
```

### Retry Policy & Dead-Letter Routing

1. **In-Flight Retries:** Configured via Spring AMQP `RetryOperationsInterceptor`:
   - `initial-interval`: `1000ms`
   - `multiplier`: `2.0`
   - `max-interval`: `10000ms`
   - `max-attempts`: `3`
2. **Dead-Letter Handling:** After 3 failed attempts (or immediately on unparseable / corrupt payloads), Spring AMQP rejects the message with `requeue = false`.
3. RabbitMQ's queue level `x-dead-letter-exchange` intercepts the rejected message and routes it to `order.notifications.dlq`.
4. Original failure exception headers (`x-first-death-reason`, `x-death-count`) are attached by RabbitMQ for audit and manual remediation.

---

## 6. Configuration & Environment Variables

All connection parameters leverage existing Compose container variables from `infra/.env`:

```yaml
# application.yaml (Payment & Website-Data)
spring:
  rabbitmq:
    host: ${RABBITMQ_HOST:localhost}
    port: ${RABBITMQ_PORT:5672}
    username: ${RABBITMQ_USER:ficcado}
    password: ${RABBITMQ_PASSWORD}
    template:
      mandatory: true
      retry:
        enabled: true
        initial-interval: 1000ms
        max-attempts: 3
    listener:
      simple:
        acknowledge-mode: auto
        default-requeue-rejected: false
        retry:
          enabled: true
          initial-interval: 1000ms
          multiplier: 2.0
          max-interval: 10000ms
          max-attempts: 3
```

---

## 7. Migration & Rollback Strategy

1. **Zero Breaking Changes to Internal REST:**
   - The existing REST endpoint `/api/internal/notifications/order-status` remains intact as a manual/fallback reconciliation path.
   - A configuration toggle `app.outbox.transport: AMQP` (default) allows switching back to `HTTP` instantly if required.
2. **Rollback Plan:**
   - Set `app.outbox.transport: HTTP` in Payment backend configuration.
   - The outbox relay instantly resumes direct REST posting with zero message loss or schema changes.

