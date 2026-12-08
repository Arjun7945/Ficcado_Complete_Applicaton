package com.aps.ficcado_crm_backend.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/**
 * Tells the storefront to drop cached catalog data after a committed change (Phase 2 W2 / D6).
 * Runs after commit and asynchronously with a short timeout; a failure is only logged and never
 * affects the save. If the call is lost, the storefront's 60 s cache lifetime is the safety net.
 */
@Slf4j
@Component
public class StorefrontRevalidationClient {

    static final String SECRET_HEADER = "X-Revalidate-Secret";
    private static final int MIN_SECRET_BYTES = 32;
    private static final Duration TIMEOUT = Duration.ofSeconds(2);

    private final ObjectMapper objectMapper;
    private final URI revalidateUrl;
    private final String secret;
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();

    public StorefrontRevalidationClient(
            ObjectMapper objectMapper,
            @Value("${app.storefront.revalidate-url}") String revalidateUrl,
            @Value("${app.storefront.revalidate-secret:}") String secret) {
        this.objectMapper = objectMapper;
        this.secret = secret == null ? "" : secret;
        if (this.secret.isEmpty()) {
            this.revalidateUrl = null;
            log.warn("STOREFRONT_REVALIDATE_SECRET is not set: CRM changes reach the storefront only when its cache expires (about 60 s)");
            return;
        }
        if (this.secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("STOREFRONT_REVALIDATE_SECRET must be at least 32 bytes");
        }
        this.revalidateUrl = absoluteHttpUrl(revalidateUrl);
    }

    private static URI absoluteHttpUrl(String value) {
        URI uri = value == null || value.isBlank() ? null : URI.create(value.trim());
        if (uri == null || uri.getHost() == null || !("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))) {
            throw new IllegalStateException("STOREFRONT_REVALIDATE_URL must be an absolute http(s) URL when STOREFRONT_REVALIDATE_SECRET is set");
        }
        return uri;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onStorefrontChange(StorefrontChange change) {
        if (secret.isEmpty() || change.tags().isEmpty()) {
            return;
        }
        String body;
        try {
            body = objectMapper.writeValueAsString(Map.of("tags", change.tags()));
        } catch (JsonProcessingException e) {
            log.warn("Could not build the storefront revalidation request: {}", e.getMessage());
            return;
        }
        HttpRequest request = HttpRequest.newBuilder(revalidateUrl)
                .timeout(TIMEOUT)
                .header("Content-Type", "application/json")
                .header(SECRET_HEADER, secret)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        httpClient.sendAsync(request, HttpResponse.BodyHandlers.discarding())
                .whenComplete((response, error) -> {
                    if (error != null) {
                        log.warn("Storefront revalidation of {} failed: {}", change.tags(), error.getMessage());
                    } else if (response.statusCode() != 200) {
                        log.warn("Storefront revalidation of {} returned HTTP {}", change.tags(), response.statusCode());
                    } else {
                        log.debug("Storefront revalidated {}", change.tags());
                    }
                });
    }
}
