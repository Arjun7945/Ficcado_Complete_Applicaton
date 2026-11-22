package com.aps.ficcado_website_data.controller;

import com.aps.ficcado_website_data.dto.CartDto.*;
import com.aps.ficcado_website_data.service.CustomerCartService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Controller exposing server-side cart endpoints for authenticated shoppers (VW-031).
 * Security: Customer ID is extracted STRICTLY from the trusted X-Customer-Id header set by the API Gateway.
 */
@Slf4j
@RestController
@RequestMapping("/api/cart")
@RequiredArgsConstructor
public class CartController {

    private final CustomerCartService cartService;

    @org.springframework.beans.factory.annotation.Value("${app.gateway.shared-secret:}")
    private String gatewaySharedSecret;

    private boolean validateGatewaySecret(String header) {
        if (gatewaySharedSecret == null || gatewaySharedSecret.isBlank()) {
            return true;
        }
        return gatewaySharedSecret.equals(header);
    }

    @GetMapping
    public ResponseEntity<?> getCart(
            @RequestHeader(value = "X-Gateway-Secret", required = false) String gatewaySecretHeader,
            @RequestHeader(value = "X-Customer-Id", required = false) String customerIdHeader) {
        if (!validateGatewaySecret(gatewaySecretHeader)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "Forbidden: Direct microservice access without gateway secret rejected"));
        }
        Long customerId = resolveCustomerId(customerIdHeader);
        if (customerId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Authentication required to access server-side cart"));
        }

        return ResponseEntity.ok(cartService.getCart(customerId));
    }

    @PostMapping("/items")
    public ResponseEntity<?> addItem(
            @RequestHeader(value = "X-Gateway-Secret", required = false) String gatewaySecretHeader,
            @RequestHeader(value = "X-Customer-Id", required = false) String customerIdHeader,
            @Valid @RequestBody AddCartItemRequest request) {
        if (!validateGatewaySecret(gatewaySecretHeader)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "Forbidden: Direct microservice access without gateway secret rejected"));
        }
        Long customerId = resolveCustomerId(customerIdHeader);
        if (customerId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Authentication required to mutate server-side cart"));
        }

        CartResponse response = cartService.addItem(customerId, request.itemId(), request.size(), request.quantity());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @PutMapping("/items")
    public ResponseEntity<?> updateItem(
            @RequestHeader(value = "X-Gateway-Secret", required = false) String gatewaySecretHeader,
            @RequestHeader(value = "X-Customer-Id", required = false) String customerIdHeader,
            @Valid @RequestBody UpdateCartItemRequest request) {
        if (!validateGatewaySecret(gatewaySecretHeader)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "Forbidden: Direct microservice access without gateway secret rejected"));
        }
        Long customerId = resolveCustomerId(customerIdHeader);
        if (customerId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Authentication required to mutate server-side cart"));
        }

        CartResponse response = cartService.updateItem(customerId, request.itemId(), request.size(), request.quantity());
        return ResponseEntity.ok(response);
    }

    @DeleteMapping("/items")
    public ResponseEntity<?> removeItem(
            @RequestHeader(value = "X-Gateway-Secret", required = false) String gatewaySecretHeader,
            @RequestHeader(value = "X-Customer-Id", required = false) String customerIdHeader,
            @RequestParam("itemId") Long itemId,
            @RequestParam("size") String size) {
        if (!validateGatewaySecret(gatewaySecretHeader)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "Forbidden: Direct microservice access without gateway secret rejected"));
        }
        Long customerId = resolveCustomerId(customerIdHeader);
        if (customerId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Authentication required to mutate server-side cart"));
        }

        CartResponse response = cartService.removeItem(customerId, itemId, size);
        return ResponseEntity.ok(response);
    }

    @DeleteMapping
    public ResponseEntity<?> clearCart(
            @RequestHeader(value = "X-Gateway-Secret", required = false) String gatewaySecretHeader,
            @RequestHeader(value = "X-Customer-Id", required = false) String customerIdHeader) {
        if (!validateGatewaySecret(gatewaySecretHeader)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "Forbidden: Direct microservice access without gateway secret rejected"));
        }
        Long customerId = resolveCustomerId(customerIdHeader);
        if (customerId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Authentication required to mutate server-side cart"));
        }

        CartResponse response = cartService.clearCart(customerId);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/merge")
    public ResponseEntity<?> mergeCart(
            @RequestHeader(value = "X-Gateway-Secret", required = false) String gatewaySecretHeader,
            @RequestHeader(value = "X-Customer-Id", required = false) String customerIdHeader,
            @RequestBody MergeCartRequest request) {
        if (!validateGatewaySecret(gatewaySecretHeader)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "Forbidden: Direct microservice access without gateway secret rejected"));
        }
        Long customerId = resolveCustomerId(customerIdHeader);
        if (customerId == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "Authentication required to merge server-side cart"));
        }

        CartResponse response = cartService.mergeCart(customerId, request.items());
        return ResponseEntity.ok(response);
    }

    private Long resolveCustomerId(String header) {
        if (header == null || header.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(header.trim());
        } catch (NumberFormatException e) {
            log.warn("Invalid X-Customer-Id header value: '{}'", header);
            return null;
        }
    }
}

