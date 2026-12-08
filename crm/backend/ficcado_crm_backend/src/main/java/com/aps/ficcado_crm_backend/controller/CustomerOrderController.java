package com.aps.ficcado_crm_backend.controller;

import com.aps.ficcado_crm_backend.entity.Customer;
import com.aps.ficcado_crm_backend.service.CustomerOrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * The signed-in customer's own orders. Ownership is enforced in CustomerOrderService: every query is
 * scoped by the authenticated customer's id.
 */
@RestController
@RequestMapping("/api/customer/orders")
@Tag(name = "Customer Orders")
@RequiredArgsConstructor
public class CustomerOrderController {

    private final CustomerOrderService customerOrderService;

    @GetMapping
    @Operation(summary = "Get list of past orders for the authenticated customer")
    public ResponseEntity<?> getCustomerOrders(@AuthenticationPrincipal Customer customer) {
        if (customer == null) {
            return notAuthenticated();
        }
        return ResponseEntity.ok(Map.of("success", true, "data", customerOrderService.listOrders(customer.getId())));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get one of the authenticated customer's orders with its delivery timeline; 404 for anyone else's")
    public ResponseEntity<?> getCustomerOrder(@AuthenticationPrincipal Customer customer, @PathVariable Long id) {
        if (customer == null) {
            return notAuthenticated();
        }
        return customerOrderService.getOrder(customer.getId(), id)
                .<ResponseEntity<?>>map(order -> ResponseEntity.ok(Map.of("success", true, "data", order)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                        .body(Map.of("success", false, "message", "Order not found")));
    }

    private static ResponseEntity<?> notAuthenticated() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("success", false, "message", "Not authenticated"));
    }
}
