package com.aps.ficcado_crm_backend.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Custom Header + Origin Allowlist CSRF Defense for Cookie-Authenticated Endpoints (VW-010).
 *
 * Enforces:
 * - On state-changing HTTP methods (POST, PUT, DELETE, PATCH) targeting customer endpoints
 *   when a session cookie is present:
 *   1. Custom Header: Must carry X-Requested-With (or internal gateway secret header).
 *   2. Origin Allowlist: If Origin is present, it must match PUBLIC_SITE_ORIGIN or configured CORS origins.
 * - Prevents cross-site request forgery without requiring synchronous CSRF tokens in single-page apps.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class CustomerCookieCsrfFilter extends OncePerRequestFilter {

    public static final String COOKIE_NAME = "ficcado_customer_session";
    public static final String CUSTOM_HEADER = "X-Requested-With";
    public static final String GATEWAY_SECRET_HEADER = "X-Gateway-Secret";

    private final Set<String> allowedOrigins = new HashSet<>();

    public CustomerCookieCsrfFilter(
            @Value("${app.security.public-site-origin:http://localhost:3000}") String publicSiteOrigin,
            @Value("${app.cors.allowed-origins:http://localhost:3000}") String corsAllowedOrigins) {

        if (publicSiteOrigin != null && !publicSiteOrigin.isBlank()) {
            allowedOrigins.add(publicSiteOrigin.trim().toLowerCase());
        }
        if (corsAllowedOrigins != null && !corsAllowedOrigins.isBlank()) {
            for (String origin : corsAllowedOrigins.split(",")) {
                if (!origin.isBlank()) {
                    allowedOrigins.add(origin.trim().toLowerCase());
                }
            }
        }
        // Always permit local development ports
        allowedOrigins.add("http://localhost:3000");
        allowedOrigins.add("http://127.0.0.1:3000");
        allowedOrigins.add("http://localhost:3001");
        allowedOrigins.add("http://127.0.0.1:3001");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String method = request.getMethod();
        String path = request.getRequestURI();

        // Only inspect state-changing requests on customer endpoints
        boolean isStateChanging = "POST".equalsIgnoreCase(method)
                || "PUT".equalsIgnoreCase(method)
                || "DELETE".equalsIgnoreCase(method)
                || "PATCH".equalsIgnoreCase(method);

        boolean isCustomerEndpoint = path.startsWith("/api/customer/") || path.startsWith("/api/v1/customer/");

        if (!isStateChanging || !isCustomerEndpoint) {
            filterChain.doFilter(request, response);
            return;
        }

        // Exempt public non-authenticated login/registration actions if no cookie is present
        boolean hasSessionCookie = hasCustomerSessionCookie(request);
        if (!hasSessionCookie && (path.endsWith("/login") || path.endsWith("/register"))) {
            filterChain.doFilter(request, response);
            return;
        }

        // 1. Enforce Custom Header (VW-010) for cookie-authenticated state-changing requests
        String customHeader = request.getHeader(CUSTOM_HEADER);
        String gatewaySecret = request.getHeader(GATEWAY_SECRET_HEADER);

        if ((customHeader == null || customHeader.isBlank()) && (gatewaySecret == null || gatewaySecret.isBlank())) {
            log.warn("CSRF blocked request to {}: missing required custom header [{}] or [{}]", path, CUSTOM_HEADER, GATEWAY_SECRET_HEADER);
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType("application/json");
            response.getWriter().write("{\"success\":false,\"message\":\"Missing required security header (X-Requested-With).\",\"code\":\"CSRF_HEADER_MISSING\"}");
            return;
        }

        // 2. Enforce Origin Allowlist (VW-010)
        String origin = request.getHeader("Origin");
        if (origin != null && !origin.isBlank()) {
            String normalizedOrigin = origin.trim().toLowerCase();
            if (!isAllowedOrigin(normalizedOrigin)) {
                log.warn("CSRF blocked request to {}: untrusted Origin [{}]", path, origin);
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                response.setContentType("application/json");
                response.getWriter().write("{\"success\":false,\"message\":\"Untrusted origin.\",\"code\":\"CSRF_ORIGIN_INVALID\"}");
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    private boolean hasCustomerSessionCookie(HttpServletRequest request) {
        if (request.getCookies() != null) {
            return Arrays.stream(request.getCookies())
                    .anyMatch(c -> COOKIE_NAME.equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank());
        }
        String rawCookie = request.getHeader("Cookie");
        return rawCookie != null && rawCookie.contains(COOKIE_NAME + "=");
    }

    private boolean isAllowedOrigin(String origin) {
        if (allowedOrigins.contains(origin)) return true;
        // Permit exact scheme and host match
        for (String allowed : allowedOrigins) {
            if (origin.equalsIgnoreCase(allowed)) return true;
        }
        return false;
    }
}

