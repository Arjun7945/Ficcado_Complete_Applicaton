package com.aps.ficcado_payment_gateway_data;

import com.aps.ficcado_payment_gateway_data.client.CrmQuoteClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

/** Parses the real CRM response shape (InternalOrderDto.OrderQuoteResponse / QuoteLineItem). */
class CrmQuoteClientTest {

    private CrmQuoteClient client;
    private MockRestServiceServer server;

    @BeforeEach
    void setUp() {
        client = new CrmQuoteClient(new ObjectMapper());
        ReflectionTestUtils.setField(client, "ficcadoDataUrl", "http://crm");
        ReflectionTestUtils.setField(client, "internalSecret", "secret");
        RestTemplate restTemplate = (RestTemplate) ReflectionTestUtils.getField(client, "restTemplate");
        server = MockRestServiceServer.bindTo(restTemplate).build();
    }

    private CrmQuoteClient.Quote fetch() {
        return client.fetchQuote(List.of(new CrmQuoteClient.QuoteItem(1L, "S", 1)), "del-standard");
    }

    @Test
    @DisplayName("valid=false is detected and the unavailable line's error becomes the reason")
    void outOfStockIsDetected() {
        server.expect(requestTo("http://crm/api/internal/orders/quote"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Internal-Secret", "secret"))
                .andRespond(withSuccess("""
                        {"valid":false,"message":"One or more items are unavailable or out of stock",
                         "lineItems":[{"itemId":1,"itemName":"Camera Blue","size":"S","quantity":1,
                                       "unitPrice":699.00,"lineTotal":0,"available":false,
                                       "error":"Insufficient stock. Available: 0"}],
                         "subtotal":0,"deliveryCharge":0,"courierId":"del-standard",
                         "courierName":"Express Surface Logistics","totalAmount":0}
                        """, MediaType.APPLICATION_JSON));

        CrmQuoteClient.Quote quote = fetch();

        assertFalse(quote.valid());
        assertEquals("Camera Blue (S): Insufficient stock. Available: 0", quote.unavailableReason());
    }

    @Test
    @DisplayName("valid quote returns the server total, delivery charge and courier name")
    void validQuoteParsed() {
        server.expect(requestTo("http://crm/api/internal/orders/quote"))
                .andRespond(withSuccess("""
                        {"valid":true,"message":"Quote calculated successfully","lineItems":[],
                         "subtotal":699.00,"deliveryCharge":0,"courierId":"del-standard",
                         "courierName":"Express Surface Logistics","totalAmount":699.00}
                        """, MediaType.APPLICATION_JSON));

        CrmQuoteClient.Quote quote = fetch();

        assertTrue(quote.valid());
        assertEquals(0, new BigDecimal("699.00").compareTo(quote.totalAmount()));
        assertEquals("Express Surface Logistics", quote.courierName());
    }

    @Test
    @DisplayName("CRM 4xx becomes QuoteRejectedException carrying the CRM message")
    void crm4xxRejected() {
        server.expect(requestTo("http://crm/api/internal/orders/quote"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"valid\":false,\"message\":\"Unknown courier option: Fake\"}"));

        CrmQuoteClient.QuoteRejectedException e =
                assertThrows(CrmQuoteClient.QuoteRejectedException.class, this::fetch);
        assertEquals("Unknown courier option: Fake", e.getMessage());
    }

    @Test
    @DisplayName("CRM 5xx becomes QuoteUnavailableException")
    void crm5xxUnavailable() {
        server.expect(requestTo("http://crm/api/internal/orders/quote")).andRespond(withServerError());
        assertThrows(CrmQuoteClient.QuoteUnavailableException.class, this::fetch);
    }
}
