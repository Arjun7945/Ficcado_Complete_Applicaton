package com.aps.ficcado_payment_gateway_data.exception;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(UnauthorizedGatewayException.class)
    public ResponseEntity<Map<String, Object>> handleUnauthorizedGateway(UnauthorizedGatewayException ex) {
        log.warn("Unauthorized gateway access attempt: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("success", false, "error", ex.getMessage()));
    }

    @ExceptionHandler(com.aps.ficcado_payment_gateway_data.client.PaymentProviderException.class)
    public ResponseEntity<Map<String, Object>> handlePaymentProvider(
            com.aps.ficcado_payment_gateway_data.client.PaymentProviderException ex) {
        log.error("Payment provider failure: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("success", false, "error", "Payment provider is unavailable. Please try again shortly."));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalState(IllegalStateException ex) {
        log.warn("Illegal state transition: {}", ex.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("success", false, "error", ex.getMessage(), "status", "CONFLICT"));
    }

    @ExceptionHandler({
            org.springframework.orm.ObjectOptimisticLockingFailureException.class,
            jakarta.persistence.OptimisticLockException.class,
            org.hibernate.StaleObjectStateException.class
    })
    public ResponseEntity<Map<String, Object>> handleOptimisticLockingCollision(Exception ex) {
        log.warn("Optimistic lock collision intercepted by global handler: {}", ex.getMessage());
        return ResponseEntity.ok(Map.of(
                "success", true,
                "status", "already_completed",
                "message", "Transaction completed concurrently by racing leg"
        ));
    }
}

