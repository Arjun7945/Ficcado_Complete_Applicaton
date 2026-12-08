package com.aps.ficcado_payment_gateway_data;

import com.aps.ficcado_payment_gateway_data.client.RazorpayApiClient;
import com.aps.ficcado_payment_gateway_data.dto.RazorpayPaymentItem;
import com.aps.ficcado_payment_gateway_data.entity.PaymentStatus;
import com.aps.ficcado_payment_gateway_data.entity.PaymentTransaction;
import com.aps.ficcado_payment_gateway_data.repository.PaymentTransactionRepository;
import com.aps.ficcado_payment_gateway_data.service.FiccadoDataSyncService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** Phase 2 C1: a paid website order reaches the CRM with how and when it was paid, and each line's colour. */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "app.razorpay.mock-orders=false")
class CrmSyncPayloadTest {

    private static HttpServer crmStub;
    private static final AtomicReference<String> lastBody = new AtomicReference<>();

    @Autowired private FiccadoDataSyncService syncService;
    @Autowired private PaymentTransactionRepository transactionRepository;
    @Autowired private ObjectMapper objectMapper;
    @MockBean private RazorpayApiClient razorpayApiClient;

    @BeforeAll
    static void startCrmStub() throws Exception {
        crmStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        crmStub.createContext("/api/internal/orders/website-orders", exchange -> {
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"saleId\":5001,\"invoiceNumber\":\"FIC-SYNC-5001\",\"totalAmount\":1499.00,\"status\":\"CREATED\",\"isDuplicate\":false}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(response);
            }
        });
        crmStub.start();
    }

    @AfterAll
    static void stopCrmStub() {
        crmStub.stop(0);
    }

    @Test
    @DisplayName("Phase2-C1: sync sends the Razorpay method, the paid time and each line's colour")
    void syncPayloadCarriesPaymentDetails() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        PaymentTransaction tx = PaymentTransaction.builder()
                .transactionId("FIC-TXN-SYNC-" + suffix)
                .razorpayOrderId("order_sync_" + suffix)
                .razorpayPaymentId("pay_sync_" + suffix)
                .amount(new BigDecimal("1499.00"))
                .currency("INR")
                .customerName("Sync Buyer")
                .customerEmail("sync@example.com")
                .customerPhone("9876543210")
                .shippingAddress("Kochi")
                .deliveryCharge(BigDecimal.ZERO)
                .orderItemsJson("[{\"itemId\":101,\"itemName\":\"Tee\",\"size\":\"M\",\"quantity\":1,\"priceEach\":1499.00,\"color\":\"Navy\"}]")
                .paymentStatus(PaymentStatus.CREATED.name())
                .syncStatus("PENDING")
                .build();
        tx.transitionTo(PaymentStatus.PROCESSING, null);
        tx = transactionRepository.save(tx);

        when(razorpayApiClient.fetchPaymentsForOrder(tx.getRazorpayOrderId())).thenReturn(List.of(
                RazorpayPaymentItem.builder().id("pay_other").status("failed").method("card").build(),
                RazorpayPaymentItem.builder().id(tx.getRazorpayPaymentId()).status("captured").method("upi").build()));

        ReflectionTestUtils.setField(syncService, "ficcadoDataUrl", "http://127.0.0.1:" + crmStub.getAddress().getPort());
        syncService.executeSyncSale(tx);

        JsonNode payload = objectMapper.readTree(lastBody.get());
        assertThat(payload.get("paymentMethod").asText()).isEqualTo("upi");
        PaymentTransaction stored = transactionRepository.findById(tx.getId()).orElseThrow();
        assertThat(Instant.parse(payload.get("paidAt").asText())).isEqualTo(stored.getPaidAt());
        assertThat(payload.get("lineItems").get(0).get("color").asText()).isEqualTo("Navy");
        assertThat(stored.getPaymentMethod()).isEqualTo("upi");
    }

    @Test
    @DisplayName("Phase2-C1: the first capture sets paid_at once; unexpected method names are ignored, not stored")
    void paidAtAndMethodGuards() {
        PaymentTransaction tx = PaymentTransaction.builder().transactionId("t").paymentStatus("CREATED").build();
        assertThat(tx.getPaidAt()).isNull();

        tx.transitionTo(PaymentStatus.PROCESSING, null);
        Instant firstPaidAt = tx.getPaidAt();
        assertThat(firstPaidAt).isNotNull();
        tx.transitionTo(PaymentStatus.COMPLETED, null);
        assertThat(tx.getPaidAt()).isEqualTo(firstPaidAt);

        tx.recordPaymentMethod("UPI; DROP TABLE");
        assertThat(tx.getPaymentMethod()).isNull();
        tx.recordPaymentMethod("netbanking");
        tx.recordPaymentMethod("card");
        assertThat(tx.getPaymentMethod()).isEqualTo("netbanking");
    }
}
