package com.aps.ficcado_payment_gateway_data.client;

import com.aps.ficcado_payment_gateway_data.config.HttpClientConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Asks Ficcado-Data (CRM) for the authoritative price, stock and delivery charge of an order
 * (POST /api/internal/orders/quote). The payment amount must come from this quote only, never
 * from the browser, so every failure is surfaced as an exception instead of a fallback amount.
 */
@Slf4j
@Component
public class CrmQuoteClient {

    private final RestTemplate restTemplate = HttpClientConfig.createTimeoutRestTemplate();
    private final ObjectMapper objectMapper;

    @Value("${app.ficcado-data.url:http://localhost:8081}")
    private String ficcadoDataUrl;

    @Value("${app.ficcado-data.internal-secret:}")
    private String internalSecret;

    public CrmQuoteClient(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public record QuoteItem(long itemId, String size, int quantity) {}

    /**
     * @param valid              false when any line is unknown, inactive or out of stock
     * @param unavailableReason  customer-facing reason built from the unavailable lines (null when valid)
     */
    public record Quote(boolean valid, String unavailableReason, BigDecimal totalAmount,
                        BigDecimal deliveryCharge, String courierName) {}

    /** The CRM refused the quote request itself (HTTP 4xx), e.g. an unknown courier option. */
    public static class QuoteRejectedException extends RuntimeException {
        public QuoteRejectedException(String message) { super(message); }
    }

    /** The CRM could not be reached or failed (timeout, 5xx, unreadable response). */
    public static class QuoteUnavailableException extends RuntimeException {
        public QuoteUnavailableException(String message, Throwable cause) { super(message, cause); }
    }

    public Quote fetchQuote(List<QuoteItem> items, String courierId) {
        List<Map<String, Object>> quoteItems = new ArrayList<>();
        for (QuoteItem item : items) {
            quoteItems.add(Map.of("itemId", item.itemId(), "size", item.size(), "quantity", item.quantity()));
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Internal-Secret", internalSecret);
        HttpEntity<Map<String, Object>> entity =
                new HttpEntity<>(Map.of("items", quoteItems, "courierId", courierId), headers);

        JsonNode body;
        try {
            ResponseEntity<JsonNode> resp = restTemplate.postForEntity(
                    ficcadoDataUrl + "/api/internal/orders/quote", entity, JsonNode.class);
            body = resp.getBody();
        } catch (HttpClientErrorException e) {
            String message = readMessage(e.getResponseBodyAsString());
            log.warn("CRM rejected quote request (HTTP {}): {}", e.getStatusCode().value(), message);
            throw new QuoteRejectedException(message != null ? message : "The order details could not be validated");
        } catch (Exception e) {
            log.error("CRM quote unavailable: {}", e.getMessage());
            throw new QuoteUnavailableException("CRM quote unavailable", e);
        }

        if (body == null || !body.hasNonNull("totalAmount")) {
            throw new QuoteUnavailableException("CRM quote response had no totalAmount", null);
        }

        // The CRM DTO (InternalOrderDto.OrderQuoteResponse) names the flag "valid";
        // "allAvailable" is accepted only for compatibility with older CRM builds.
        boolean valid = body.has("valid")
                ? body.path("valid").asBoolean(false)
                : body.path("allAvailable").asBoolean(false);

        return new Quote(
                valid,
                valid ? null : unavailableReason(body),
                new BigDecimal(body.get("totalAmount").asText()),
                body.hasNonNull("deliveryCharge") ? new BigDecimal(body.get("deliveryCharge").asText()) : BigDecimal.ZERO,
                body.hasNonNull("courierName") ? body.get("courierName").asText() : null
        );
    }

    /** e.g. "Camera Blue (S): Insufficient stock. Available: 0" for each unavailable line. */
    private String unavailableReason(JsonNode body) {
        List<String> reasons = new ArrayList<>();
        for (JsonNode line : body.path("lineItems")) {
            if (!line.path("available").asBoolean(true)) {
                String name = line.path("itemName").asText("Item");
                String size = line.path("size").asText("");
                // CRM QuoteLineItem carries the per-line reason in "error"
                String reason = line.path("error").asText("Unavailable");
                reasons.add(name + (size.isBlank() ? "" : " (" + size + ")") + ": " + reason);
            }
        }
        if (!reasons.isEmpty()) {
            return String.join("; ", reasons);
        }
        return body.path("message").asText("One or more items are out of stock or unavailable");
    }

    private String readMessage(String rawBody) {
        try {
            JsonNode node = objectMapper.readTree(rawBody);
            String message = node.path("message").asText(null);
            return message != null && !message.isBlank() ? message : null;
        } catch (Exception ignored) {
            return null;
        }
    }
}
