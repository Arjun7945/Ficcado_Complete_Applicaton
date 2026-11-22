package com.aps.ficcado_website_data;

import com.aps.ficcado_website_data.controller.CartController;
import com.aps.ficcado_website_data.dto.CartDto.*;
import com.aps.ficcado_website_data.service.CustomerCartService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Collections;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(CartController.class)
class CartControllerTest {

    private static final String SECRET = "ficcado-gateway-internal-secret-2026";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private CustomerCartService cartService;

    @Test
    @DisplayName("GET /api/cart without X-Gateway-Secret returns 403 Forbidden")
    void testDirectAccessWithoutGatewaySecretRejected() throws Exception {
        mockMvc.perform(get("/api/cart").header("X-Customer-Id", "101"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Forbidden: Direct microservice access without gateway secret rejected"));
    }

    @Test
    @DisplayName("GET /api/cart with secret but without X-Customer-Id returns 401 Unauthorized")
    void testGetCartUnauthorized() throws Exception {
        mockMvc.perform(get("/api/cart")
                        .header("X-Gateway-Secret", SECRET))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").exists());
    }

    @Test
    @DisplayName("GET /api/cart with valid X-Customer-Id returns 200 with cart contents")
    void testGetCartSuccess() throws Exception {
        CartResponse mockResponse = new CartResponse(
                101L,
                1,
                2,
                List.of(new CartItemResponse(1L, 10L, "M", 2, Instant.now(), Instant.now())),
                Instant.now()
        );

        when(cartService.getCart(101L)).thenReturn(mockResponse);

        mockMvc.perform(get("/api/cart")
                        .header("X-Gateway-Secret", SECRET)
                        .header("X-Customer-Id", "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(101))
                .andExpect(jsonPath("$.itemCount").value(1))
                .andExpect(jsonPath("$.totalQuantity").value(2))
                .andExpect(jsonPath("$.items[0].itemId").value(10))
                .andExpect(jsonPath("$.items[0].size").value("M"));
    }

    @Test
    @DisplayName("POST /api/cart/items adds item and returns 201 Created")
    void testAddItemSuccess() throws Exception {
        AddCartItemRequest request = new AddCartItemRequest(10L, "L", 3);
        CartResponse mockResponse = new CartResponse(
                101L,
                1,
                3,
                List.of(new CartItemResponse(2L, 10L, "L", 3, Instant.now(), Instant.now())),
                Instant.now()
        );

        when(cartService.addItem(eq(101L), eq(10L), eq("L"), eq(3))).thenReturn(mockResponse);

        mockMvc.perform(post("/api/cart/items")
                        .header("X-Gateway-Secret", SECRET)
                        .header("X-Customer-Id", "101")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerId").value(101))
                .andExpect(jsonPath("$.itemCount").value(1))
                .andExpect(jsonPath("$.totalQuantity").value(3));
    }

    @Test
    @DisplayName("PUT /api/cart/items updates item quantity and returns 200 OK")
    void testUpdateItemSuccess() throws Exception {
        UpdateCartItemRequest request = new UpdateCartItemRequest(10L, "L", 5);
        CartResponse mockResponse = new CartResponse(
                101L,
                1,
                5,
                List.of(new CartItemResponse(2L, 10L, "L", 5, Instant.now(), Instant.now())),
                Instant.now()
        );

        when(cartService.updateItem(eq(101L), eq(10L), eq("L"), eq(5))).thenReturn(mockResponse);

        mockMvc.perform(put("/api/cart/items")
                        .header("X-Gateway-Secret", SECRET)
                        .header("X-Customer-Id", "101")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalQuantity").value(5));
    }

    @Test
    @DisplayName("DELETE /api/cart/items removes item line")
    void testRemoveItemSuccess() throws Exception {
        CartResponse emptyResponse = new CartResponse(101L, 0, 0, Collections.emptyList(), Instant.now());
        when(cartService.removeItem(eq(101L), eq(10L), eq("L"))).thenReturn(emptyResponse);

        mockMvc.perform(delete("/api/cart/items")
                        .header("X-Gateway-Secret", SECRET)
                        .header("X-Customer-Id", "101")
                        .param("itemId", "10")
                        .param("size", "L"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(0));
    }

    @Test
    @DisplayName("DELETE /api/cart clears entire cart")
    void testClearCartSuccess() throws Exception {
        CartResponse emptyResponse = new CartResponse(101L, 0, 0, Collections.emptyList(), Instant.now());
        when(cartService.clearCart(101L)).thenReturn(emptyResponse);

        mockMvc.perform(delete("/api/cart")
                        .header("X-Gateway-Secret", SECRET)
                        .header("X-Customer-Id", "101"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itemCount").value(0));
    }

    @Test
    @DisplayName("POST /api/cart/merge merges guest items into server cart")
    void testMergeCartSuccess() throws Exception {
        MergeCartRequest request = new MergeCartRequest(List.of(new AddCartItemRequest(20L, "S", 2)));
        CartResponse mergedResponse = new CartResponse(
                101L,
                1,
                2,
                List.of(new CartItemResponse(3L, 20L, "S", 2, Instant.now(), Instant.now())),
                Instant.now()
        );

        when(cartService.mergeCart(eq(101L), anyList())).thenReturn(mergedResponse);

        mockMvc.perform(post("/api/cart/merge")
                        .header("X-Gateway-Secret", SECRET)
                        .header("X-Customer-Id", "101")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalQuantity").value(2));
    }
}
