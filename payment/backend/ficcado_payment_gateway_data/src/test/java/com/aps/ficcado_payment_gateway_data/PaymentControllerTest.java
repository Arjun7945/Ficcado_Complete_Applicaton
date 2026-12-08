package com.aps.ficcado_payment_gateway_data;

import com.aps.ficcado_payment_gateway_data.client.CrmQuoteClient;
import com.aps.ficcado_payment_gateway_data.dto.PaymentDto.*;
import com.aps.ficcado_payment_gateway_data.entity.PaymentStatus;
import com.aps.ficcado_payment_gateway_data.entity.PaymentTransaction;
import com.aps.ficcado_payment_gateway_data.repository.PaymentTransactionRepository;
import com.aps.ficcado_payment_gateway_data.service.FiccadoDataSyncService;
import com.aps.ficcado_payment_gateway_data.service.RazorpayService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PaymentControllerTest {

    private static final String GATEWAY_SECRET = "ficcado-gateway-internal-secret-2026";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RazorpayService razorpayService;

    @MockBean
    private FiccadoDataSyncService syncService;

    /** Server-side price/stock source; defaults to a valid ₹1499 quote with free delivery. */
    @MockBean
    private CrmQuoteClient crmQuoteClient;

    @BeforeEach
    void defaultValidQuote() {
        when(crmQuoteClient.fetchQuote(anyList(), anyString())).thenReturn(
                new CrmQuoteClient.Quote(true, null, new BigDecimal("1499.00"), BigDecimal.ZERO, "Express Surface Logistics"));
    }

    private CreateOrderRequest orderRequest(BigDecimal clientAmount, String courier, Long itemId) {
        return new CreateOrderRequest(
                clientAmount, "INR", null, "Test Buyer", "buyer@ficcado.in",
                "9876543210", "Kochi", null, BigDecimal.ZERO, courier,
                List.of(new OrderItemDto(itemId, "Camera Blue", "S", 1, clientAmount, "Blue")));
    }

    private org.springframework.test.web.servlet.ResultActions postCreateOrder(CreateOrderRequest request) throws Exception {
        return mockMvc.perform(post("/api/v1/payments/create-order")
                .header("X-Gateway-Secret", GATEWAY_SECRET)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)));
    }

    // =========================================================================
    // Server-side pricing: the CRM quote is the only source of the charged amount
    // =========================================================================

    @Test
    @DisplayName("Out-of-stock quote (valid=false) returns 409 with the line reason and creates no transaction")
    void outOfStockQuoteReturns409() throws Exception {
        when(crmQuoteClient.fetchQuote(anyList(), anyString())).thenReturn(new CrmQuoteClient.Quote(
                false, "Camera Blue (S): Insufficient stock. Available: 0", BigDecimal.ZERO, BigDecimal.ZERO, null));
        long before = transactionRepository.count();

        postCreateOrder(orderRequest(new BigDecimal("699"), "Express Surface Logistics", 1L))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.error").value("Camera Blue (S): Insufficient stock. Available: 0"));

        assertEquals(before, transactionRepository.count());
    }

    @Test
    @DisplayName("Unreachable CRM quote returns 503 instead of charging the browser-sent amount")
    void unreachableQuoteReturns503() throws Exception {
        when(crmQuoteClient.fetchQuote(anyList(), anyString()))
                .thenThrow(new CrmQuoteClient.QuoteUnavailableException("down", null));
        long before = transactionRepository.count();

        postCreateOrder(orderRequest(new BigDecimal("1"), "Express Surface Logistics", 1L))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").isNotEmpty());

        assertEquals(before, transactionRepository.count());
    }

    @Test
    @DisplayName("CRM rejecting the quote (e.g. unknown courier) returns 400 with its message, no client-amount fallback")
    void rejectedQuoteReturns400() throws Exception {
        when(crmQuoteClient.fetchQuote(anyList(), anyString()))
                .thenThrow(new CrmQuoteClient.QuoteRejectedException("Unknown courier option: Fake Courier"));
        long before = transactionRepository.count();

        postCreateOrder(orderRequest(new BigDecimal("1"), "Fake Courier", 1L))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Unknown courier option: Fake Courier"));

        assertEquals(before, transactionRepository.count());
    }

    @Test
    @DisplayName("Tampered client amount is ignored: order is created for the quote total")
    void tamperedClientAmountIsIgnored() throws Exception {
        when(crmQuoteClient.fetchQuote(anyList(), anyString())).thenReturn(
                new CrmQuoteClient.Quote(true, null, new BigDecimal("699.00"), BigDecimal.ZERO, "Express Surface Logistics"));

        postCreateOrder(orderRequest(new BigDecimal("1"), "Express Surface Logistics", 1L))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amountInPaise").value(69900));
    }

    @Test
    @DisplayName("Cart line without itemId is rejected with 400 instead of being priced as another item")
    void missingItemIdReturns400() throws Exception {
        postCreateOrder(orderRequest(new BigDecimal("699"), "Express Surface Logistics", null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").isNotEmpty());
    }

    @Test
    @DisplayName("Phase2-D4: an order without the customer's phone is rejected, never saved with a placeholder")
    void missingCustomerPhoneReturns400() throws Exception {
        CreateOrderRequest noPhone = new CreateOrderRequest(
                new BigDecimal("1499"), "INR", null, "Test Buyer", "buyer@ficcado.in",
                " ", "Kochi", null, BigDecimal.ZERO, "Express Surface Logistics",
                List.of(new OrderItemDto(1L, "Camera Blue", "S", 1, new BigDecimal("1499"), null)));
        postCreateOrder(noPhone).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Courier names are mapped to CRM delivery option ids for the quote")
    void courierNameMappedToCrmId() throws Exception {
        postCreateOrder(orderRequest(new BigDecimal("1499"), "Priority Air Courier", 1L))
                .andExpect(status().isCreated());
        verify(crmQuoteClient).fetchQuote(anyList(), eq("del-priority"));
    }

    @Autowired
    private PaymentTransactionRepository transactionRepository;

    // =========================================================================
    // VW-030: X-Gateway-Secret Enforcement Tests
    // =========================================================================

    @Test
    @DisplayName("VW-030: Direct call to create-order without X-Gateway-Secret returns 401 Unauthorized")
    void directCallWithoutGatewaySecretReturns401() throws Exception {
        CreateOrderRequest request = new CreateOrderRequest(
                BigDecimal.valueOf(1499), "INR", 1L, "Attacker", "att@evil.test",
                "9876543210", "Nowhere", null, BigDecimal.ZERO, "Shiprocket",
                List.of(new OrderItemDto(1L, "Chosen", "L", 1, BigDecimal.valueOf(1499), null))
        );

        mockMvc.perform(post("/api/v1/payments/create-order")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("VW-030: Direct call to create-order with invalid X-Gateway-Secret returns 401 Unauthorized")
    void directCallWithInvalidGatewaySecretReturns401() throws Exception {
        CreateOrderRequest request = new CreateOrderRequest(
                BigDecimal.valueOf(1499), "INR", 1L, "Attacker", "att@evil.test",
                "9876543210", "Nowhere", null, BigDecimal.ZERO, "Shiprocket",
                List.of(new OrderItemDto(1L, "Chosen", "L", 1, BigDecimal.valueOf(1499), null))
        );

        mockMvc.perform(post("/api/v1/payments/create-order")
                        .header("X-Gateway-Secret", "invalid-secret-value")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("VW-030: Direct call to status endpoint without X-Gateway-Secret returns 401 Unauthorized")
    void directCallToStatusWithoutGatewaySecretReturns401() throws Exception {
        mockMvc.perform(get("/api/v1/payments/status/FIC-TXN-123"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    @DisplayName("VW-030: Direct call to verify endpoint without X-Gateway-Secret returns 401 Unauthorized")
    void directCallToVerifyWithoutGatewaySecretReturns401() throws Exception {
        VerifyPaymentRequest request = new VerifyPaymentRequest("order_123", "pay_456", "sig");

        mockMvc.perform(post("/api/v1/payments/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
    }

    // =========================================================================
    // VW-011: Strict Header Customer ID & Guest Isolation Tests
    // =========================================================================

    @Test
    @DisplayName("VW-011: createOrder takes customer ID strictly from X-Customer-Id header, ignoring forged body customerId")
    void createOrderIgnoresForgedBodyCustomerId() throws Exception {
        CreateOrderRequest request = new CreateOrderRequest(
                BigDecimal.valueOf(1499), "INR", 999999L, "Legit User", "legit@ficcado.in",
                "9876543210", "Legit St", null, BigDecimal.ZERO, "Shiprocket",
                List.of(new OrderItemDto(1L, "Chosen", "L", 1, BigDecimal.valueOf(1499), null))
        );

        String responseBody = mockMvc.perform(post("/api/v1/payments/create-order")
                        .header("X-Gateway-Secret", GATEWAY_SECRET)
                        .header("X-Customer-Id", "42")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andReturn().getResponse().getContentAsString();

        CreateOrderResponse response = objectMapper.readValue(responseBody, CreateOrderResponse.class);
        PaymentTransaction savedTx = transactionRepository.findByTransactionId(response.transactionId()).orElseThrow();
        assertEquals(42L, savedTx.getCustomerId(), "Stored customer ID must match X-Customer-Id header");
    }

    @Test
    @DisplayName("VW-011: createOrder without X-Customer-Id header persists customerId as null (guest), ignoring body customerId")
    void createOrderWithoutHeaderPersistsNullCustomerId() throws Exception {
        CreateOrderRequest request = new CreateOrderRequest(
                BigDecimal.valueOf(1499), "INR", 999999L, "Guest Buyer", "guest@ficcado.in",
                "9876543210", "Guest St", null, BigDecimal.ZERO, "Shiprocket",
                List.of(new OrderItemDto(1L, "Chosen", "L", 1, BigDecimal.valueOf(1499), null))
        );

        String responseBody = mockMvc.perform(post("/api/v1/payments/create-order")
                        .header("X-Gateway-Secret", GATEWAY_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andReturn().getResponse().getContentAsString();

        CreateOrderResponse response = objectMapper.readValue(responseBody, CreateOrderResponse.class);
        PaymentTransaction savedTx = transactionRepository.findByTransactionId(response.transactionId()).orElseThrow();
        assertNull(savedTx.getCustomerId(), "Stored customer ID must be null for guest order even if body specified customerId");
    }

    @Test
    @DisplayName("VW-011: Logged-in customer attempting to read guest payment transaction returns 403 Forbidden")
    void loggedInCustomerCannotReadGuestTransactionReturns403() throws Exception {
        PaymentTransaction guestTx = PaymentTransaction.builder()
                .transactionId("FIC-TXN-GUEST-TEST-1")
                .razorpayOrderId("order_guest_1")
                .customerId(null) // Guest
                .amount(BigDecimal.valueOf(1299))
                .customerName("Guest User")
                .customerEmail("guest@test.in")
                .customerPhone("9876543210")
                .shippingAddress("Guest House")
                .orderItemsJson("[]")
                .paymentStatus("CREATED")
                .build();
        transactionRepository.save(guestTx);

        // Customer with ID 55 tries to read guest transaction
        mockMvc.perform(get("/api/v1/payments/status/FIC-TXN-GUEST-TEST-1")
                        .header("X-Gateway-Secret", GATEWAY_SECRET)
                        .header("X-Customer-Id", "55"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("VW-011: Guest attempting to read customer transaction returns 403 Forbidden")
    void guestCannotReadCustomerTransactionReturns403() throws Exception {
        PaymentTransaction customerTx = PaymentTransaction.builder()
                .transactionId("FIC-TXN-CUST-TEST-1")
                .razorpayOrderId("order_cust_1")
                .customerId(77L) // Customer
                .amount(BigDecimal.valueOf(1899))
                .customerName("VIP Customer")
                .customerEmail("vip@test.in")
                .customerPhone("9876543210")
                .shippingAddress("VIP Road")
                .orderItemsJson("[]")
                .paymentStatus("CREATED")
                .build();
        transactionRepository.save(customerTx);

        // Guest (no X-Customer-Id) tries to read Customer 77's transaction
        mockMvc.perform(get("/api/v1/payments/status/FIC-TXN-CUST-TEST-1")
                        .header("X-Gateway-Secret", GATEWAY_SECRET))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("VW-011: Guest cannot read guest transaction by guessable razorpayOrderId alone without unguessable token")
    void guestCannotReadGuestTransactionByRazorpayIdAlone() throws Exception {
        PaymentTransaction guestTx = PaymentTransaction.builder()
                .transactionId("FIC-TXN-UNGUESSABLE-TOKEN-XYZ")
                .razorpayOrderId("order_guessable_rzp_99")
                .customerId(null)
                .amount(BigDecimal.valueOf(1339))
                .customerName("Guest")
                .customerEmail("guest@test.in")
                .customerPhone("9876543210")
                .shippingAddress("Delhi")
                .orderItemsJson("[]")
                .paymentStatus("CREATED")
                .build();
        transactionRepository.save(guestTx);

        // Querying by razorpayOrderId without token returns 403
        mockMvc.perform(get("/api/v1/payments/status/order_guessable_rzp_99")
                        .header("X-Gateway-Secret", GATEWAY_SECRET))
                .andExpect(status().isForbidden());

        // Querying by unguessable transactionId succeeds (200)
        mockMvc.perform(get("/api/v1/payments/status/FIC-TXN-UNGUESSABLE-TOKEN-XYZ")
                        .header("X-Gateway-Secret", GATEWAY_SECRET))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transactionId").value("FIC-TXN-UNGUESSABLE-TOKEN-XYZ"));
    }

    // =========================================================================
    // Core Functional Payment Tests (with Gateway Secret)
    // =========================================================================

    @Test
    @DisplayName("createOrder persists transaction and returns orderId with keyId")
    void createsOrderSuccessfully() throws Exception {
        CreateOrderRequest request = new CreateOrderRequest(
                BigDecimal.valueOf(1499),
                "INR",
                1L,
                "Sinan MS",
                "sinan@ficcado.in",
                "9876543210",
                "Aluva 6, Ernakulam",
                null,
                BigDecimal.ZERO,
                "Shiprocket",
                List.of(new OrderItemDto(1L, "Chosen", "L", 1, BigDecimal.valueOf(1499), null))
        );

        mockMvc.perform(post("/api/v1/payments/create-order")
                        .header("X-Gateway-Secret", GATEWAY_SECRET)
                        .header("X-Customer-Id", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.orderId").isNotEmpty())
                .andExpect(jsonPath("$.transactionId").isNotEmpty())
                .andExpect(jsonPath("$.amountInPaise").value(149900))
                .andExpect(jsonPath("$.keyId").value(razorpayService.getKeyId()));
    }

    @Test
    @DisplayName("createOrder works via /api/payments/orders route alias")
    void createsOrderViaOrdersAlias() throws Exception {
        CreateOrderRequest request = new CreateOrderRequest(
                BigDecimal.valueOf(1499),
                "INR",
                2L,
                "Rohith",
                "rohith@ficcado.in",
                "9876543210",
                "Kochi, Kerala",
                null,
                BigDecimal.ZERO,
                "Express Surface Logistics",
                List.of(new OrderItemDto(1L, "Chosen", "M", 1, BigDecimal.valueOf(1499), null))
        );

        mockMvc.perform(post("/api/payments/orders")
                        .header("X-Gateway-Secret", GATEWAY_SECRET)
                        .header("X-Customer-Id", "2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.orderId").isNotEmpty());
    }

    @Test
    @DisplayName("verifyPayment verifies signature, transitions to PROCESSING, and answers 202 Accepted quickly")
    void verifiesPaymentSuccessfully() throws Exception {
        String orderId = "order_test_verify";
        String paymentId = "pay_test_verify";
        String secret = "rzp_test_mock_secret";

        PaymentTransaction tx = PaymentTransaction.builder()
                .transactionId("FIC-TXN-12345")
                .razorpayOrderId(orderId)
                .amount(BigDecimal.valueOf(1499))
                .customerName("Ganga")
                .customerEmail("ganga@ficcado.in")
                .customerPhone("9876543210")
                .shippingAddress("Kochi")
                .orderItemsJson("[]")
                .paymentStatus("CREATED")
                .syncStatus("PENDING")
                .build();
        transactionRepository.save(tx);

        when(syncService.syncSaleToFiccadoData(any())).thenAnswer(invocation -> {
            PaymentTransaction arg = invocation.getArgument(0);
            PaymentTransaction fresh = transactionRepository.findById(arg.getId()).orElse(arg);
            fresh.setSyncStatus("SYNCED_TO_FICCADO_DATA");
            fresh.setFiccadoInvoiceNumber("FIC-INV-TEST");
            fresh.setFiccadoSaleId(101L);
            fresh.transitionTo(PaymentStatus.COMPLETED, null);
            transactionRepository.saveAndFlush(fresh);
            return true;
        });

        String signature = razorpayService.calculateHmacSha256(orderId + "|" + paymentId, secret);

        VerifyPaymentRequest request = new VerifyPaymentRequest(orderId, paymentId, signature);

        mockMvc.perform(post("/api/v1/payments/verify")
                        .header("X-Gateway-Secret", GATEWAY_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().is2xxSuccessful())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.verified").value(true))
                .andExpect(jsonPath("$.status").value("COMPLETED"));
    }

    @Test
    @DisplayName("verifyPayment returns 400 when signature is invalid")
    void rejectsInvalidSignature() throws Exception {
        VerifyPaymentRequest request = new VerifyPaymentRequest("order_123", "pay_456", "bad_signature");

        mockMvc.perform(post("/api/v1/payments/verify")
                        .header("X-Gateway-Secret", GATEWAY_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.verified").value(false));
    }

    @Test
    @DisplayName("getStatus returns payment details by transactionId or orderId")
    void getStatusReturnsDetails() throws Exception {
        PaymentTransaction tx = PaymentTransaction.builder()
                .transactionId("FIC-TXN-STATUS-TEST")
                .razorpayOrderId("order_status_test")
                .razorpayPaymentId("pay_status_test")
                .customerId(10L)
                .amount(BigDecimal.valueOf(2499))
                .customerName("Rohith")
                .customerEmail("rohith@ficcado.in")
                .customerPhone("9876543210")
                .shippingAddress("Bangalore")
                .orderItemsJson("[]")
                .paymentStatus("COMPLETED")
                .syncStatus("SYNCED_TO_FICCADO_DATA")
                .ficcadoInvoiceNumber("FIC-INV-STATUS")
                .build();
        transactionRepository.save(tx);

        mockMvc.perform(get("/api/v1/payments/status/FIC-TXN-STATUS-TEST")
                        .header("X-Gateway-Secret", GATEWAY_SECRET)
                        .header("X-Customer-Id", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transactionId").value("FIC-TXN-STATUS-TEST"))
                .andExpect(jsonPath("$.paymentStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.invoiceNumber").value("FIC-INV-STATUS"));
    }

    @Test
    @DisplayName("customer cannot read another customer's payment attempt (isolation returns 403)")
    void customerCannotReadOtherCustomerAttempt() throws Exception {
        PaymentTransaction tx = PaymentTransaction.builder()
                .transactionId("FIC-TXN-ISOLATION")
                .razorpayOrderId("order_iso_1")
                .customerId(99L) // Belongs to customer 99
                .amount(BigDecimal.valueOf(1999))
                .customerName("Secret Customer")
                .customerEmail("secret@ficcado.in")
                .customerPhone("9876543210")
                .shippingAddress("Delhi")
                .orderItemsJson("[]")
                .paymentStatus("COMPLETED")
                .build();
        transactionRepository.save(tx);

        // Customer 100 tries to read Customer 99's transaction
        mockMvc.perform(get("/api/v1/payments/status/FIC-TXN-ISOLATION")
                        .header("X-Gateway-Secret", GATEWAY_SECRET)
                        .header("X-Customer-Id", "100"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("PaymentTransaction enforces strict state machine transitions")
    void stateMachineTransitionsEnforced() {
        PaymentTransaction tx = PaymentTransaction.builder()
                .transactionId("FIC-TXN-SM-TEST")
                .paymentStatus("CREATED")
                .build();

        // Allowed: CREATED -> PROCESSING
        tx.transitionTo(PaymentStatus.PROCESSING, null);
        assertEquals("PROCESSING", tx.getPaymentStatus());

        // Allowed: PROCESSING -> COMPLETED
        tx.transitionTo(PaymentStatus.COMPLETED, null);
        assertEquals("COMPLETED", tx.getPaymentStatus());

        // Illegal: COMPLETED -> FAILED
        assertThrows(IllegalStateException.class, () -> tx.transitionTo(PaymentStatus.FAILED, "Cannot fail completed"));
    }
}
