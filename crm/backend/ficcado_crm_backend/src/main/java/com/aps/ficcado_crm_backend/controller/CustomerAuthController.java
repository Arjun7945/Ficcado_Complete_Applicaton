package com.aps.ficcado_crm_backend.controller;

import com.aps.ficcado_crm_backend.dto.CustomerAuthDto.CustomerAuthResponse;
import com.aps.ficcado_crm_backend.dto.CustomerAuthDto.CustomerLoginRequest;
import com.aps.ficcado_crm_backend.dto.CustomerAuthDto.CustomerRegistrationRequest;
import com.aps.ficcado_crm_backend.entity.Customer;
import com.aps.ficcado_crm_backend.service.CustomerAuthService;
import com.aps.ficcado_crm_backend.service.CustomerSessionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.Map;

/**
 * Storefront Customer Authentication Endpoints.
 *
 * Handles customer sign-up, password login, logout, and session checks.
 * Sets the httpOnly "ficcado_customer_session" cookie.
 *
 * Implements:
 * - VW-009: 5 failed attempts -> 15-minute lock per email and per IP; generic error message; dummy BCrypt.
 * - VW-033: Logout always expires the cookie; Redis delete retried; UI message on failure.
 */
@Slf4j
@RestController
@RequestMapping("/api/customer/auth")
@Tag(name = "Customer Authentication")
@RequiredArgsConstructor
public class CustomerAuthController {

    public static final String COOKIE_NAME = "ficcado_customer_session";

    private final CustomerAuthService customerAuthService;

    @PostMapping("/register")
    @Operation(summary = "Customer registration — creates customer account and issues session")
    public ResponseEntity<CustomerAuthResponse> register(
            @Valid @RequestBody CustomerRegistrationRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        log.info("Customer registration attempt for email: {}", request.email());

        CustomerAuthResponse response = customerAuthService.registerCustomer(request);
        if (!response.success()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
        }

        if (response.token() != null) {
            // Decision O-1: Set cookie Max-Age to 24 hours (86400s) matching absolute session lifetime
            Cookie cookie = buildSessionCookie(httpRequest, response.token(), (int) CustomerSessionService.ABSOLUTE_TIMEOUT_SECONDS);
            httpResponse.addCookie(cookie);
        }

        // VW-028: Stop returning JWT in response body. Enforce HttpOnly cookie only.
        CustomerAuthResponse sanitizedResponse = new CustomerAuthResponse(
                response.success(), response.message(), null, response.customer()
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(sanitizedResponse);
    }

    @PostMapping("/login")
    @Operation(summary = "Customer login — email & password — sets httpOnly ficcado_customer_session cookie")
    public ResponseEntity<CustomerAuthResponse> login(
            @Valid @RequestBody CustomerLoginRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        String clientIp = getClientIp(httpRequest);
        log.info("Customer login attempt for email: {} from ip: {}", request.email(), clientIp);

        // VW-009: Check brute-force lock (5 failed attempts -> 15-minute lock)
        if (customerAuthService.isLoginLocked(request.email(), clientIp)) {
            log.warn("Customer login rejected - account or IP locked due to too many failed attempts [email={}, ip={}]",
                    request.email(), clientIp);
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(
                    new CustomerAuthResponse(false, "Too many failed login attempts. Please try again after 15 minutes.", null, null)
            );
        }

        var maybeCustomer = customerAuthService.authenticate(request.email(), request.password(), clientIp);
        if (maybeCustomer.isEmpty()) {
            log.warn("Customer login failed for email: {} from ip: {}", request.email(), clientIp);
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(
                    new CustomerAuthResponse(false, "Invalid email address or password.", null, null)
            );
        }

        Customer customer = maybeCustomer.get();
        String token = customerAuthService.generateCustomerToken(customer);
        // Decision O-1: Set cookie Max-Age to 24 hours (86400s) matching absolute session lifetime
        Cookie cookie = buildSessionCookie(httpRequest, token, (int) CustomerSessionService.ABSOLUTE_TIMEOUT_SECONDS);
        httpResponse.addCookie(cookie);

        log.info("Customer login successful [id={}, email={}]", customer.getId(), customer.getEmailId());
        return ResponseEntity.ok(new CustomerAuthResponse(
                true, "Login successful", null, customerAuthService.mapToProfileResponse(customer)
        ));
    }

    @PostMapping("/logout")
    @Operation(summary = "Customer logout — revokes current customer session and clears cookie")
    public ResponseEntity<?> logout(
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        // VW-033: ALWAYS expire session cookie on httpResponse FIRST!
        Cookie cookie = buildSessionCookie(httpRequest, "", 0);
        httpResponse.addCookie(cookie);

        String token = extractTokenFromRequest(httpRequest);
        boolean redisSuccess = true;
        if (token != null) {
            try {
                customerAuthService.revokeToken(token);
            } catch (Exception e) {
                log.warn("Logout session revocation failed in Redis store: {}", e.getMessage());
                redisSuccess = false;
            }
        }

        if (!redisSuccess) {
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "message", "Logged out successfully (session cleanup delayed)",
                    "warning", "Session store temporarily unreachable"
            ));
        }

        return ResponseEntity.ok(Map.of("success", true, "message", "Logged out successfully"));
    }

    @GetMapping("/me")
    @Operation(summary = "Get current authenticated customer profile")
    public ResponseEntity<?> me(@AuthenticationPrincipal Customer customer) {
        if (customer == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(
                    Map.of("success", false, "message", "Not authenticated")
            );
        }

        return ResponseEntity.ok(Map.of(
                "success", true,
                "data", customerAuthService.mapToProfileResponse(customer)
        ));
    }

    @Value("${app.session.cookie-secure:false}")
    private boolean cookieSecureConfig;

    // ── Cookie & Client Helpers ───────────────────────────────────────────────

    private Cookie buildSessionCookie(HttpServletRequest httpRequest, String value, int maxAgeSecs) {
        Cookie cookie = new Cookie(COOKIE_NAME, value);
        cookie.setHttpOnly(true);
        boolean isSecure = httpRequest.isSecure()
                || "https".equalsIgnoreCase(httpRequest.getHeader("X-Forwarded-Proto"))
                || cookieSecureConfig;
        cookie.setSecure(isSecure);
        cookie.setPath("/");
        cookie.setMaxAge(maxAgeSecs);
        cookie.setAttribute("SameSite", "Lax");
        return cookie;
    }

    private String extractTokenFromRequest(HttpServletRequest request) {
        if (request.getCookies() != null) {
            var cookie = Arrays.stream(request.getCookies())
                    .filter(c -> COOKIE_NAME.equals(c.getName()))
                    .map(Cookie::getValue)
                    .filter(v -> !v.isBlank())
                    .findFirst();
            if (cookie.isPresent()) return cookie.get();
        }

        String rawCookie = request.getHeader("Cookie");
        if (rawCookie != null && !rawCookie.isBlank()) {
            String token = Arrays.stream(rawCookie.split(";"))
                    .map(pair -> pair.trim().split("=", 2))
                    .filter(parts -> parts.length == 2 && COOKIE_NAME.equals(parts[0].trim()))
                    .map(parts -> parts[1].trim())
                    .findFirst()
                    .orElse(null);
            if (token != null && !token.isBlank()) return token;
        }

        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            return authHeader.substring(7).trim();
        }

        return null;
    }

    public static String getClientIp(HttpServletRequest request) {
        String xForwardedFor = request.getHeader("X-Forwarded-For");
        if (xForwardedFor != null && !xForwardedFor.isBlank()) {
            return xForwardedFor.split(",")[0].trim();
        }
        String xRealIp = request.getHeader("X-Real-IP");
        if (xRealIp != null && !xRealIp.isBlank()) {
            return xRealIp.trim();
        }
        return request.getRemoteAddr();
    }
}
