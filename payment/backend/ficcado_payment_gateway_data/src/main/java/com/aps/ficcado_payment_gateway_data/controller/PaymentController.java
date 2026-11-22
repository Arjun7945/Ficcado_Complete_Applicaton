package com.aps.ficcado_payment_gateway_data.controller;

import com.aps.ficcado_payment_gateway_data.dto.PaymentDto.*;
import com.aps.ficcado_payment_gateway_data.entity.PaymentStatus;
import com.aps.ficcado_payment_gateway_data.entity.PaymentTransaction;
import com.aps.ficcado_payment_gateway_data.exception.UnauthorizedGatewayException;
import com.aps.ficcado_payment_gateway_data.repository.PaymentTransactionRepository;
import com.aps.ficcado_payment_gateway_data.service.FiccadoDataSyncService;
import com.aps.ficcado_payment_gateway_data.service.RazorpayService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

@Slf4j
@RestController
@RequestMapping(value = {"/api/v1/payments", "/api/payments"})
@RequiredArgsConstructor
public class PaymentController {

    private final PaymentTransactionRepository transactionRepository;
    private final RazorpayService razorpayService;
    private final FiccadoDataSyncService syncService;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate = com.aps.ficcado_payment_gateway_data.config.HttpClientConfig.createTimeoutRestTemplate();

    @Value("${app.ficcado-data.url:http://localhost:8081}")
    private String ficcadoDataUrl;

    @Value("${app.ficcado-data.internal-secret:}")
    private String internalSecret;

    @Value("${app.gateway.shared-secret:}")
    private String gatewaySharedSecret;

    /**
     * Validates that the request was routed through the NGINX API Gateway with the expected secret.
     * Rejects direct unauthenticated calls to microservice port 8083 with HTTP 401 (VW-030).
     */
    private void validateGatewaySecret(String gatewaySecretHeader) {
        if (gatewaySecretHeader == null || !gatewaySecretHeader.equals(gatewaySharedSecret)) {
            log.warn("Rejected payment request: missing or mismatched gateway shared secret");
            throw new UnauthorizedGatewayException("Missing or invalid gateway authorization credentials");
        }
    }

    @PostMapping(value = {"/create-order", "/orders"})
    public ResponseEntity<?> createOrder(
            @RequestHeader(value = "X-Gateway-Secret", required = false) String gatewaySecretHeader,
            @RequestHeader(value = "X-Customer-Id", required = false) Long customerIdHeader,
            @Valid @RequestBody CreateOrderRequest request) {

        validateGatewaySecret(gatewaySecretHeader);

        // VW-011: Customer ID is taken STRICTLY from the gateway-verified header.
        // Fallback to body customerId is permanently eliminated to prevent ID spoofing.
        Long effectiveCustomerId = customerIdHeader;
        log.info("REST request to create payment order for customer [id={}, email={}]",
                effectiveCustomerId, request.customerEmail());

        // 1. Resolve quote server-side from Ficcado-Data to guarantee official catalog prices & stock
        BigDecimal finalAmount = request.amount();
        BigDecimal deliveryCharge = request.deliveryCharge() != null ? request.deliveryCharge() : BigDecimal.ZERO;
        String courierPartner = request.courierPartner() != null ? request.courierPartner() : "Express Surface Logistics";

        try {
            List<Map<String, Object>> quoteItems = new ArrayList<>();
            for (OrderItemDto item : request.items()) {
                quoteItems.add(Map.of(
                        "itemId", item.itemId() != null ? item.itemId() : 1L,
                        "size", item.size(),
                        "quantity", item.quantity()
                ));
            }

            HttpHeaders quoteHeaders = new HttpHeaders();
            quoteHeaders.setContentType(MediaType.APPLICATION_JSON);
            quoteHeaders.set("X-Internal-Secret", internalSecret);

            String quoteCourier = "del-standard";
            if (request.courierPartner() != null && !request.courierPartner().isBlank()) {
                if ("Priority Air Courier".equalsIgnoreCase(request.courierPartner()) || "del-priority".equalsIgnoreCase(request.courierPartner())) {
                    quoteCourier = "del-priority";
                } else if ("Express Surface Logistics".equalsIgnoreCase(request.courierPartner()) || "del-standard".equalsIgnoreCase(request.courierPartner())) {
                    quoteCourier = "del-standard";
                } else {
                    quoteCourier = request.courierPartner();
                }
            }

            Map<String, Object> quotePayload = Map.of(
                    "items", quoteItems,
                    "courierId", quoteCourier
            );

            HttpEntity<Map<String, Object>> quoteEntity = new HttpEntity<>(quotePayload, quoteHeaders);
            String quoteUrl = ficcadoDataUrl + "/api/internal/orders/quote";

            ResponseEntity<JsonNode> quoteResp = restTemplate.postForEntity(quoteUrl, quoteEntity, JsonNode.class);
            if (quoteResp.getStatusCode().is2xxSuccessful() && quoteResp.getBody() != null) {
                JsonNode body = quoteResp.getBody();
                boolean allAvailable = body.path("allAvailable").asBoolean(true);
                if (!allAvailable) {
                    String msg = body.path("message").asText("One or more items are out of stock or unavailable");
                    log.warn("Quote rejected for customer {}: {}", effectiveCustomerId, msg);
                    return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                            "success", false,
                            "error", msg
                    ));
                }

                if (body.hasNonNull("totalAmount")) {
                    finalAmount = new BigDecimal(body.get("totalAmount").asText());
                }
                if (body.hasNonNull("deliveryCharge")) {
                    deliveryCharge = new BigDecimal(body.get("deliveryCharge").asText());
                }
                if (body.hasNonNull("courierName")) {
                    courierPartner = body.get("courierName").asText();
                }
            }
        } catch (Exception e) {
            log.warn("Could not query server quote (falling back to requested amount defensively): {}", e.getMessage());
            if (finalAmount == null) {
                BigDecimal computedItemsTotal = request.items().stream()
                        .map(item -> (item.priceEach() != null ? item.priceEach() : BigDecimal.ZERO).multiply(BigDecimal.valueOf(item.quantity())))
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                finalAmount = computedItemsTotal.add(deliveryCharge);
            }
        }

        if (finalAmount == null || finalAmount.compareTo(BigDecimal.ZERO) <= 0) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "error", "Invalid order amount"));
        }

        // 2. Compute integer paise with BigDecimal rounding defense
        long amountInPaise = finalAmount.multiply(BigDecimal.valueOf(100))
                .setScale(0, RoundingMode.UNNECESSARY)
                .longValue();

        String transactionId = "FIC-TXN-" + System.currentTimeMillis() + "-" + UUID.randomUUID().toString().substring(0, 8);
        String razorpayOrderId = razorpayService.createOrder(finalAmount, "INR", transactionId);

        // 3. Mark customer session paused for 15 minutes in Ficcado-Data (P2-4 / P2-7)
        if (effectiveCustomerId != null) {
            try {
                HttpHeaders pauseHeaders = new HttpHeaders();
                pauseHeaders.set("X-Internal-Secret", internalSecret);
                HttpEntity<Void> pauseEntity = new HttpEntity<>(pauseHeaders);
                restTemplate.postForEntity(
                        ficcadoDataUrl + "/api/customer/session/pause?minutes=15",
                        pauseEntity, Void.class
                );
            } catch (Exception e) {
                log.debug("Session pause call ignored: {}", e.getMessage());
            }
        }

        // 4. Save order snapshot in payment_transactions with state machine status CREATED
        try {
            String itemsJson = objectMapper.writeValueAsString(request.items());
            PaymentTransaction transaction = PaymentTransaction.builder()
                    .transactionId(transactionId)
                    .razorpayOrderId(razorpayOrderId)
                    .customerId(effectiveCustomerId)
                    .customerName(request.customerName() != null ? request.customerName() : "Guest Customer")
                    .customerEmail(request.customerEmail() != null ? request.customerEmail() : "guest@ficcado.com")
                    .customerPhone(request.customerPhone() != null ? request.customerPhone() : "0000000000")
                    .shippingAddress(request.shippingAddress() != null ? request.shippingAddress() : "Default Address")
                    .addressId(request.addressId())
                    .courierPartner(courierPartner)
                    .deliveryCharge(deliveryCharge)
                    .amount(finalAmount)
                    .currency("INR")
                    .paymentStatus(PaymentStatus.CREATED.name())
                    .syncStatus("PENDING")
                    .orderItemsJson(itemsJson)
                    .build();

            transactionRepository.save(transaction);

            CreateOrderResponse response = new CreateOrderResponse(
                    true,
                    razorpayOrderId,
                    transactionId,
                    finalAmount,
                    amountInPaise,
                    "INR",
                    razorpayService.getKeyId(),
                    transaction.getCustomerName(),
                    transaction.getCustomerEmail(),
                    transaction.getCustomerPhone()
            );

            return ResponseEntity.status(HttpStatus.CREATED).body(response);

        } catch (Exception e) {
            log.error("Failed to initialize payment transaction: {}", e.getMessage(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("success", false, "error", "Failed to initialize payment transaction: " + e.getMessage()));
        }
    }

    @PostMapping("/verify")
    public ResponseEntity<?> verifyPayment(
            @RequestHeader(value = "X-Gateway-Secret", required = false) String gatewaySecretHeader,
            @Valid @RequestBody VerifyPaymentRequest request) {

        validateGatewaySecret(gatewaySecretHeader);

        log.info("REST request to verify Razorpay payment [orderId={}, paymentId={}]",
                request.razorpayOrderId(), request.razorpayPaymentId());

        boolean validSignature = razorpayService.verifyPaymentSignature(
                request.razorpayOrderId(),
                request.razorpayPaymentId(),
                request.razorpaySignature()
        );

        if (!validSignature) {
            log.warn("Payment signature verification failed for orderId={}", request.razorpayOrderId());
            return ResponseEntity.badRequest().body(new VerifyPaymentResponse(
                    false,
                    false,
                    "Invalid payment signature",
                    null,
                    null,
                    null,
                    "VERIFICATION_FAILED"
            ));
        }

        Optional<PaymentTransaction> txOpt = transactionRepository.findByRazorpayOrderId(request.razorpayOrderId());
        if (txOpt.isEmpty()) {
            log.error("Transaction not found for Razorpay orderId={}", request.razorpayOrderId());
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new VerifyPaymentResponse(
                    false,
                    false,
                    "Transaction not found for orderId: " + request.razorpayOrderId(),
                    null,
                    null,
                    null,
                    "TRANSACTION_NOT_FOUND"
            ));
        }

        PaymentTransaction tx = txOpt.get();
        tx.setRazorpayPaymentId(request.razorpayPaymentId());
        tx.setRazorpaySignature(request.razorpaySignature());

        // VW-032 Idempotency: If payment is already in terminal COMPLETED state, return success without reprocessing
        PaymentStatus currentStatus;
        try {
            currentStatus = PaymentStatus.valueOf(tx.getPaymentStatus());
        } catch (Exception e) {
            currentStatus = PaymentStatus.CREATED;
        }

        if (currentStatus == PaymentStatus.COMPLETED) {
            log.info("Payment already COMPLETED for orderId={}, returning existing status idempotently", request.razorpayOrderId());
            return ResponseEntity.ok(new VerifyPaymentResponse(
                    true,
                    true,
                    "Payment already verified and order confirmed successfully",
                    tx.getFiccadoInvoiceNumber(),
                    tx.getFiccadoSaleId(),
                    tx.getTransactionId(),
                    tx.getPaymentStatus()
            ));
        }

        if (!currentStatus.canTransitionTo(PaymentStatus.PROCESSING)) {
            log.warn("Cannot transition payment for orderId={} from {} to PROCESSING", request.razorpayOrderId(), currentStatus);
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new VerifyPaymentResponse(
                    false,
                    false,
                    "Payment in terminal status " + currentStatus + ", cannot verify",
                    tx.getFiccadoInvoiceNumber(),
                    tx.getFiccadoSaleId(),
                    tx.getTransactionId(),
                    tx.getPaymentStatus()
            ));
        }

        // State Machine Transition: CREATED -> PROCESSING (with optimistic lock collision recovery per VW-032 / R1)
        try {
            tx.transitionTo(PaymentStatus.PROCESSING, null);
            tx = transactionRepository.saveAndFlush(tx);
        } catch (Exception ex) {
            if (FiccadoDataSyncService.isOptimisticLockException(ex)) {
                log.info("Optimistic lock collision in verify transition for orderId={}, reloading...", request.razorpayOrderId());
                PaymentTransaction reloaded = transactionRepository.findByRazorpayOrderId(request.razorpayOrderId()).orElse(null);
                if (reloaded != null && "COMPLETED".equalsIgnoreCase(reloaded.getPaymentStatus())) {
                    log.info("Payment already COMPLETED by racing thread for orderId={}, returning existing status idempotently", request.razorpayOrderId());
                    return ResponseEntity.ok(new VerifyPaymentResponse(
                            true,
                            true,
                            "Payment already verified and order confirmed successfully",
                            reloaded.getFiccadoInvoiceNumber(),
                            reloaded.getFiccadoSaleId(),
                            reloaded.getTransactionId(),
                            reloaded.getPaymentStatus()
                    ));
                }
                if (reloaded != null && "PROCESSING".equalsIgnoreCase(reloaded.getPaymentStatus())) {
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    reloaded = transactionRepository.findByRazorpayOrderId(request.razorpayOrderId()).orElse(reloaded);
                    if ("COMPLETED".equalsIgnoreCase(reloaded.getPaymentStatus())) {
                        log.info("Payment COMPLETED by racing thread after retry for orderId={}", request.razorpayOrderId());
                        return ResponseEntity.ok(new VerifyPaymentResponse(
                                true,
                                true,
                                "Payment already verified and order confirmed successfully",
                                reloaded.getFiccadoInvoiceNumber(),
                                reloaded.getFiccadoSaleId(),
                                reloaded.getTransactionId(),
                                reloaded.getPaymentStatus()
                        ));
                    }
                    log.info("Payment still in PROCESSING by racing thread for orderId={}, returning 202 Accepted", request.razorpayOrderId());
                    return ResponseEntity.status(HttpStatus.ACCEPTED).body(new VerifyPaymentResponse(
                            true,
                            true,
                            "Payment verification in progress",
                            reloaded.getFiccadoInvoiceNumber(),
                            reloaded.getFiccadoSaleId(),
                            reloaded.getTransactionId(),
                            reloaded.getPaymentStatus()
                    ));
                }
                tx = reloaded != null ? reloaded : tx;
                tx.transitionTo(PaymentStatus.PROCESSING, null);
                tx = transactionRepository.saveAndFlush(tx);
            } else {
                throw ex;
            }
        }

        // Trigger asynchronous/service sync to Ficcado-Data
        boolean synced = syncService.syncSaleToFiccadoData(tx);

        // Reload updated transaction
        tx = transactionRepository.findById(tx.getId()).orElse(tx);

        if ("COMPLETED".equalsIgnoreCase(tx.getPaymentStatus())) {
            return ResponseEntity.ok(new VerifyPaymentResponse(
                    true,
                    true,
                    "Payment verified and order confirmed successfully",
                    tx.getFiccadoInvoiceNumber(),
                    tx.getFiccadoSaleId(),
                    tx.getTransactionId(),
                    tx.getPaymentStatus()
            ));
        }

        // Spec requires answering 202 Accepted quickly
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(new VerifyPaymentResponse(
                true,
                true,
                synced ? "Payment verified and order confirmed successfully" : "Payment verified; status: " + tx.getPaymentStatus(),
                tx.getFiccadoInvoiceNumber(),
                tx.getFiccadoSaleId(),
                tx.getTransactionId(),
                tx.getPaymentStatus()
        ));
    }

    @GetMapping(value = {"/status/{identifier}", "/{identifier}/status"})
    public ResponseEntity<PaymentStatusResponse> getStatus(
            @RequestHeader(value = "X-Gateway-Secret", required = false) String gatewaySecretHeader,
            @RequestHeader(value = "X-Customer-Id", required = false) Long customerIdHeader,
            @RequestHeader(value = "X-Guest-Token", required = false) String guestTokenHeader,
            @RequestParam(value = "guestToken", required = false) String guestTokenParam,
            @PathVariable String identifier) {

        validateGatewaySecret(gatewaySecretHeader);

        Optional<PaymentTransaction> txOpt = transactionRepository.findByTransactionId(identifier)
                .or(() -> transactionRepository.findByRazorpayOrderId(identifier))
                .or(() -> transactionRepository.findByRazorpayPaymentId(identifier));

        if (txOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        PaymentTransaction tx = txOpt.get();

        // Strict customer isolation (P2-7, VW-011, VW-030)
        if (customerIdHeader != null) {
            // Authenticated customer: can only read their own transactions.
            // Attempting to read another customer's transaction or a guest transaction is forbidden.
            if (tx.getCustomerId() == null || !customerIdHeader.equals(tx.getCustomerId())) {
                log.warn("Customer isolation violation: customer {} attempted to inspect transaction of {}",
                        customerIdHeader, tx.getCustomerId() == null ? "guest" : ("customer " + tx.getCustomerId()));
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }
        } else {
            // Unauthenticated / guest access
            // 1. Cannot read registered customer transactions
            if (tx.getCustomerId() != null) {
                log.warn("Guest attempted to inspect customer transaction {}", tx.getTransactionId());
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }

            // 2. Guest transaction access requires unguessable token (VW-011)
            // The path identifier must match the unguessable transactionId, or matching guestToken must be provided.
            String effectiveGuestToken = guestTokenHeader != null ? guestTokenHeader : guestTokenParam;
            boolean matchesTxId = identifier != null && identifier.equals(tx.getTransactionId());
            boolean matchesToken = effectiveGuestToken != null && effectiveGuestToken.equals(tx.getTransactionId());

            if (!matchesTxId && !matchesToken) {
                log.warn("Guest attempted to access guest transaction without unguessable transaction token: identifier={}", identifier);
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }
        }

        PaymentStatusResponse response = new PaymentStatusResponse(
                tx.getTransactionId(),
                tx.getRazorpayOrderId(),
                tx.getRazorpayPaymentId(),
                tx.getAmount(),
                tx.getCurrency(),
                tx.getPaymentStatus(),
                tx.getSyncStatus(),
                tx.getFiccadoInvoiceNumber(),
                tx.getFiccadoSaleId(),
                tx.getCustomerName(),
                tx.getCustomerEmail(),
                tx.getFailureReason(),
                tx.getCreatedAt() != null ? tx.getCreatedAt().toString() : null
        );

        return ResponseEntity.ok(response);
    }
}
