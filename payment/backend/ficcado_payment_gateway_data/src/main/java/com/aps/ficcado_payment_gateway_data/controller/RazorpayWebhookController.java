package com.aps.ficcado_payment_gateway_data.controller;

import com.aps.ficcado_payment_gateway_data.dto.PaymentDto.OrderStatusEvent;
import com.aps.ficcado_payment_gateway_data.entity.OutboxEvent;
import com.aps.ficcado_payment_gateway_data.entity.PaymentStatus;
import com.aps.ficcado_payment_gateway_data.entity.PaymentTransaction;
import com.aps.ficcado_payment_gateway_data.entity.WebhookLog;
import com.aps.ficcado_payment_gateway_data.repository.OutboxEventRepository;
import com.aps.ficcado_payment_gateway_data.repository.PaymentTransactionRepository;
import com.aps.ficcado_payment_gateway_data.repository.WebhookLogRepository;
import com.aps.ficcado_payment_gateway_data.service.FiccadoDataSyncService;
import com.aps.ficcado_payment_gateway_data.service.RazorpayService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Optional;

@Slf4j
@RestController
@RequestMapping(value = {"/api/v1/webhooks/razorpay", "/api/payments/webhooks/razorpay", "/api/payments/webhook"})
@RequiredArgsConstructor
public class RazorpayWebhookController {

    private final RazorpayService razorpayService;
    private final WebhookLogRepository webhookLogRepository;
    private final PaymentTransactionRepository transactionRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final FiccadoDataSyncService syncService;
    private final ObjectMapper objectMapper;

    @PostMapping
    public ResponseEntity<?> handleRazorpayWebhook(
            @RequestHeader(value = "X-Razorpay-Signature", required = false) String signature,
            @RequestBody String rawPayload) {

        log.info("Received Razorpay webhook event");

        if (signature == null || !razorpayService.verifyWebhookSignature(rawPayload, signature)) {
            log.warn("Invalid Razorpay webhook signature");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("error", "Invalid webhook signature"));
        }

        String eventId = "unknown";
        String orderId = null;
        try {
            JsonNode root = objectMapper.readTree(rawPayload);
            eventId = root.hasNonNull("event_id")
                    ? root.get("event_id").asText()
                    : (root.hasNonNull("id") ? root.get("id").asText() : "evt_" + System.currentTimeMillis());
            String eventType = root.hasNonNull("event") ? root.get("event").asText() : "unknown";

            // 1. Idempotency Check: Drop if already processed
            if (webhookLogRepository.existsByEventId(eventId)) {
                log.info("Duplicate webhook event [{}] ignored", eventId);
                return ResponseEntity.ok(Map.of("status", "already_processed", "eventId", eventId));
            }

            // Extract payment and order entities
            JsonNode payloadObj = root.path("payload");
            JsonNode paymentEntity = payloadObj.path("payment").path("entity");
            JsonNode orderEntity = payloadObj.path("order").path("entity");

            JsonNode refundEntity = payloadObj.hasNonNull("refund") && payloadObj.get("refund").hasNonNull("entity")
                    ? payloadObj.get("refund").get("entity")
                    : objectMapper.createObjectNode();

            String paymentId = paymentEntity.hasNonNull("id")
                    ? paymentEntity.get("id").asText()
                    : (refundEntity.hasNonNull("payment_id") ? refundEntity.get("payment_id").asText() : null);

            String refundId = refundEntity.hasNonNull("id") ? refundEntity.get("id").asText() : null;

            orderId = paymentEntity.hasNonNull("order_id")
                    ? paymentEntity.get("order_id").asText()
                    : (orderEntity.hasNonNull("id") ? orderEntity.get("id").asText() : null);

            // Log webhook event (with unique constraint race handling)
            WebhookLog webhookLog = WebhookLog.builder()
                    .eventId(eventId)
                    .eventType(eventType)
                    .razorpayPaymentId(paymentId)
                    .razorpayOrderId(orderId)
                    .payload(rawPayload)
                    .processed(true)
                    .build();
            try {
                webhookLogRepository.saveAndFlush(webhookLog);
            } catch (org.springframework.dao.DataIntegrityViolationException dive) {
                log.info("Duplicate webhook event [{}] caught by database unique constraint", eventId);
                return ResponseEntity.ok(Map.of("status", "already_processed", "eventId", eventId));
            }

            // 2. Process event actions
            Optional<PaymentTransaction> txOpt = Optional.empty();
            if (orderId != null) {
                txOpt = transactionRepository.findByRazorpayOrderId(orderId);
            }
            if (txOpt.isEmpty() && paymentId != null) {
                txOpt = transactionRepository.findByRazorpayPaymentId(paymentId);
            }
            if (txOpt.isEmpty() && refundId != null) {
                txOpt = transactionRepository.findByRefundId(refundId);
            }

            if (txOpt.isPresent()) {
                PaymentTransaction tx = txOpt.get();
                tx.setWebhookEventsCount(tx.getWebhookEventsCount() + 1);

                switch (eventType) {
                    case "payment.captured", "order.paid" -> {
                        if (paymentId != null) tx.setRazorpayPaymentId(paymentId);
                        tx.recordPaymentMethod(paymentEntity.path("method").asText(null));

                        // VW-032: If already COMPLETED, return 200 without reprocessing or duplicate sync
                        if ("COMPLETED".equalsIgnoreCase(tx.getPaymentStatus())) {
                            log.info("Transaction {} already COMPLETED; ignoring duplicate/racing webhook event [{}]",
                                    tx.getTransactionId(), eventType);
                            return ResponseEntity.ok(Map.of("status", "already_completed", "eventId", eventId, "transactionId", tx.getTransactionId()));
                        }

                        PaymentStatus currentStatus;
                        try {
                            currentStatus = PaymentStatus.valueOf(tx.getPaymentStatus());
                        } catch (Exception e) {
                            currentStatus = PaymentStatus.CREATED;
                        }

                        if (!currentStatus.canTransitionTo(PaymentStatus.PROCESSING)) {
                            log.warn("Cannot transition transaction {} from {} to PROCESSING for webhook event [{}]",
                                    tx.getTransactionId(), currentStatus, eventType);
                            return ResponseEntity.status(HttpStatus.CONFLICT)
                                    .body(Map.of("error", "Cannot transition from " + currentStatus + " to PROCESSING", "eventId", eventId));
                        }

                        try {
                            tx.transitionTo(PaymentStatus.PROCESSING, null);
                            tx = transactionRepository.saveAndFlush(tx);
                        } catch (Exception ex) {
                            if (FiccadoDataSyncService.isOptimisticLockException(ex)) {
                                log.info("Optimistic lock collision in webhook transition for event [{}] orderId={}, reloading...", eventId, orderId);
                                PaymentTransaction reloaded = orderId != null
                                        ? transactionRepository.findByRazorpayOrderId(orderId).orElse(null)
                                        : null;
                                if (reloaded != null && "COMPLETED".equalsIgnoreCase(reloaded.getPaymentStatus())) {
                                    log.info("Transaction {} already COMPLETED by racing leg; returning 200 OK", reloaded.getTransactionId());
                                    return ResponseEntity.ok(Map.of("status", "already_completed", "eventId", eventId, "transactionId", reloaded.getTransactionId()));
                                }
                                if (reloaded != null && "PROCESSING".equalsIgnoreCase(reloaded.getPaymentStatus())) {
                                    try {
                                        Thread.sleep(100);
                                    } catch (InterruptedException ignored) {
                                        Thread.currentThread().interrupt();
                                    }
                                    reloaded = transactionRepository.findByRazorpayOrderId(orderId).orElse(reloaded);
                                    if ("COMPLETED".equalsIgnoreCase(reloaded.getPaymentStatus())) {
                                        log.info("Transaction {} COMPLETED after retry; returning 200 OK", reloaded.getTransactionId());
                                        return ResponseEntity.ok(Map.of("status", "already_completed", "eventId", eventId, "transactionId", reloaded.getTransactionId()));
                                    }
                                    log.info("Transaction {} still in PROCESSING by racing leg; returning 200 OK", reloaded.getTransactionId());
                                    return ResponseEntity.ok(Map.of("status", "processing", "eventId", eventId, "transactionId", reloaded.getTransactionId()));
                                }
                                tx = reloaded != null ? reloaded : tx;
                                tx.transitionTo(PaymentStatus.PROCESSING, null);
                                tx = transactionRepository.saveAndFlush(tx);
                            } else {
                                throw ex;
                            }
                        }

                        syncService.syncSaleToFiccadoData(tx);
                    }
                    case "payment.failed" -> {
                        if ("COMPLETED".equalsIgnoreCase(tx.getPaymentStatus())) {
                            log.warn("Received payment.failed for already COMPLETED transaction {}, ignoring", tx.getTransactionId());
                            return ResponseEntity.ok(Map.of("status", "ignored_terminal_completed", "eventId", eventId));
                        }
                        if ("FAILED".equalsIgnoreCase(tx.getPaymentStatus())) {
                            return ResponseEntity.ok(Map.of("status", "already_failed", "eventId", eventId));
                        }
                        String reason = paymentEntity.hasNonNull("error_description")
                                ? paymentEntity.get("error_description").asText()
                                : "Payment failed at gateway";
                        tx.transitionTo(PaymentStatus.FAILED, reason);
                        transactionRepository.save(tx);
                        saveOutboxEvent(tx, "FAILED", reason);
                        log.warn("Payment failed for orderId={}: {} (Zero writes to Ficcado-Data)", orderId, reason);
                    }
                    case "refund.processed" -> {
                        if ("REFUNDED".equalsIgnoreCase(tx.getPaymentStatus())) {
                            return ResponseEntity.ok(Map.of("status", "already_refunded", "eventId", eventId));
                        }
                        tx.transitionTo(PaymentStatus.REFUNDED, "Refund processed by gateway");
                        transactionRepository.save(tx);
                        saveOutboxEvent(tx, "REFUNDED", null);
                        log.info("Refund processed for orderId={}", orderId);
                    }
                    default -> log.info("Unhandled webhook event type: {}", eventType);
                }
            }

            return ResponseEntity.ok(Map.of("status", "success", "eventId", eventId));

        } catch (IllegalStateException e) {
            log.warn("Illegal state transition during webhook processing: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", e.getMessage(), "eventId", eventId != null ? eventId : "unknown"));
        } catch (Exception e) {
            if (FiccadoDataSyncService.isOptimisticLockException(e)) {
                log.info("Optimistic lock collision in webhook handler for event [{}] orderId={}, reloading final state...", eventId, orderId);
                if (orderId != null) {
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    Optional<PaymentTransaction> reloadedOpt = transactionRepository.findByRazorpayOrderId(orderId);
                    if (reloadedOpt.isPresent()) {
                        String st = reloadedOpt.get().getPaymentStatus();
                        if ("COMPLETED".equalsIgnoreCase(st) || "PROCESSING".equalsIgnoreCase(st)) {
                            return ResponseEntity.ok(Map.of("status", "COMPLETED".equalsIgnoreCase(st) ? "already_completed" : "processing", "eventId", eventId, "transactionId", reloadedOpt.get().getTransactionId()));
                        }
                    }
                }
                return ResponseEntity.ok(Map.of("status", "already_processed", "eventId", eventId != null ? eventId : "unknown"));
            }
            log.error("Error processing Razorpay webhook: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", "Webhook processing failed: " + e.getMessage()));
        }
    }

    private void saveOutboxEvent(PaymentTransaction tx, String status, String reason) {
        try {
            OrderStatusEvent event = new OrderStatusEvent(
                    "ORDER_STATUS_CHANGED",
                    tx.getTransactionId(),
                    tx.getRazorpayOrderId(),
                    status,
                    tx.getFiccadoInvoiceNumber(),
                    tx.getFiccadoSaleId(),
                    tx.getCustomerEmail(),
                    tx.getCustomerName(),
                    tx.getAmount(),
                    reason
            );

            OutboxEvent outbox = OutboxEvent.builder()
                    .eventType("order-status")
                    .aggregateId(tx.getTransactionId())
                    .payload(objectMapper.writeValueAsString(event))
                    .status("PENDING")
                    .build();

            outboxEventRepository.save(outbox);
        } catch (Exception e) {
            log.error("Failed to save webhook outbox event: {}", e.getMessage());
        }
    }
}

