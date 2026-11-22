package com.aps.ficcado_payment_gateway_data;

import com.aps.ficcado_payment_gateway_data.config.HttpClientConfig;
import com.aps.ficcado_payment_gateway_data.entity.PaymentTransaction;
import com.aps.ficcado_payment_gateway_data.repository.PaymentTransactionRepository;
import com.aps.ficcado_payment_gateway_data.service.FiccadoDataSyncService;
import com.aps.ficcado_payment_gateway_data.service.FiccadoDataSyncService.SyncOutcome;
import com.aps.ficcado_payment_gateway_data.service.FiccadoDataSyncService.SyncResultType;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class OutboundClientTimeoutTest {

    private static HttpServer delayStubServer;
    private static int stubPort;
    private static final AtomicInteger requestCount = new AtomicInteger(0);

    @Autowired
    private FiccadoDataSyncService syncService;

    @Autowired
    private PaymentTransactionRepository transactionRepository;

    @BeforeAll
    static void startDelayStub() throws Exception {
        delayStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stubPort = delayStubServer.getAddress().getPort();

        // Stub endpoint that sleeps for 10 seconds before replying
        delayStubServer.createContext("/api/delayed-endpoint", exchange -> {
            requestCount.incrementAndGet();
            try {
                Thread.sleep(10000); // 10 second delay
            } catch (InterruptedException ignored) {}

            byte[] response = "{\"status\":\"ok\"}".getBytes();
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(response);
            }
        });

        // Stub endpoint for 8-second delay verification (succeeds under 15s timeout per VW-012 amendment)
        delayStubServer.createContext("/api/delayed-8s", exchange -> {
            try {
                Thread.sleep(8000); // 8 second delay
            } catch (InterruptedException ignored) {}

            byte[] response = """
                    {
                      "success": true,
                      "message": "Sale recorded successfully after 8s delay",
                      "saleId": 4008,
                      "invoiceNumber": "INV-TEST-4008"
                    }
                    """.getBytes();
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(response);
            }
        });

        // Stub endpoint for retry duplicate verification (20s delay on attempt 1, exceeds 15s timeout)
        delayStubServer.createContext("/api/internal/orders/website-orders", exchange -> {
            int attempt = requestCount.incrementAndGet();
            if (attempt == 1) {
                // First attempt delays 20s to trigger the 15s read timeout
                try {
                    Thread.sleep(20000);
                } catch (InterruptedException ignored) {}
            }
            // Subsequent retry replies immediately with invoice details
            byte[] response = """
                    {
                      "success": true,
                      "message": "Sale recorded successfully",
                      "saleId": 4001,
                      "invoiceNumber": "INV-TEST-4001"
                    }
                    """.getBytes();
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(response);
            }
        });

        delayStubServer.start();
    }

    @AfterAll
    static void stopDelayStub() {
        if (delayStubServer != null) {
            delayStubServer.stop(0);
        }
    }

    @Test
    @DisplayName("VW-012 Proof 1: Outbound HTTP call against 10s delay fails at read timeout (5s)")
    void outboundCallTimesOutAtConfiguredReadTimeout() {
        RestTemplate restTemplate = HttpClientConfig.createTimeoutRestTemplate(
                Duration.ofSeconds(2),
                Duration.ofSeconds(5)
        );

        String url = "http://127.0.0.1:" + stubPort + "/api/delayed-endpoint";

        long startTime = System.currentTimeMillis();

        assertThatThrownBy(() -> restTemplate.getForObject(url, String.class))
                .isInstanceOf(ResourceAccessException.class)
                .hasCauseInstanceOf(SocketTimeoutException.class);

        long elapsedMs = System.currentTimeMillis() - startTime;
        System.out.println("MEASURED OUTBOUND READ TIMEOUT ELAPSED: " + elapsedMs + " ms");

        // Configured read timeout is 5,000 ms. Tight assertion window allows 4,950 ms to 5,600 ms (justified by OS socket timer resolution).
        assertThat(elapsedMs).isGreaterThanOrEqualTo(4950L);
        assertThat(elapsedMs).isLessThan(5600L);
    }

    @Test
    @DisplayName("VW-012 Amendment Proof 2: CRM sync succeeds with 8s delay under configured 15s timeout")
    void crmSyncCallSucceedsWith8sDelayUnder15sTimeout() {
        PaymentTransaction tx = PaymentTransaction.builder()
                .transactionId("FIC-TXN-DELAY-8S-001")
                .razorpayOrderId("order_delay_8s_001")
                .razorpayPaymentId("pay_delay_8s_001")
                .amount(new BigDecimal("1499.00"))
                .currency("INR")
                .customerName("Delay 8s Customer")
                .customerEmail("delay8s@example.com")
                .customerPhone("9876543210")
                .shippingAddress("8s Delay Lane")
                .deliveryCharge(BigDecimal.ZERO)
                .orderItemsJson("[{\"itemId\":101,\"size\":\"M\",\"quantity\":1,\"price\":1499.00}]")
                .paymentStatus("PROCESSING")
                .syncStatus("NOT_SYNCED")
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
        tx = transactionRepository.save(tx);

        String originalUrl = (String) ReflectionTestUtils.getField(syncService, "ficcadoDataUrl");
        // Point syncService to 8s delayed endpoint
        ReflectionTestUtils.setField(syncService, "ficcadoDataUrl", "http://127.0.0.1:" + stubPort + "/api/delayed-8s");

        try {
            long startTime = System.currentTimeMillis();
            SyncOutcome outcome = syncService.executeSyncSale(tx);
            long elapsedMs = System.currentTimeMillis() - startTime;
            System.out.println("MEASURED 8s DELAY SUCCESSFUL SYNC ELAPSED: " + elapsedMs + " ms");

            assertThat(outcome.type()).isEqualTo(SyncResultType.SUCCESS);
            assertThat(elapsedMs).isGreaterThanOrEqualTo(7900L).isLessThan(14000L);

            PaymentTransaction txCompleted = transactionRepository.findByTransactionId(tx.getTransactionId()).orElseThrow();
            assertThat(txCompleted.getPaymentStatus()).isEqualTo("COMPLETED");
            assertThat(txCompleted.getSyncStatus()).isEqualTo("SYNCED_TO_FICCADO_DATA");
            assertThat(txCompleted.getFiccadoInvoiceNumber()).isEqualTo("INV-TEST-4008");
            assertThat(txCompleted.getFiccadoSaleId()).isEqualTo(4008L);

        } finally {
            ReflectionTestUtils.setField(syncService, "ficcadoDataUrl", originalUrl);
            if (tx.getId() != null) {
                transactionRepository.deleteById(tx.getId());
            }
        }
    }

    @Test
    @DisplayName("VW-012 Amendment Proof 3: CRM sync times out at 15s on 20s delay, retries idempotently")
    void outboxSyncRetryAfterTimeoutDoesNotDuplicateSale() {
        requestCount.set(0); // reset attempt counter

        PaymentTransaction tx = PaymentTransaction.builder()
                .transactionId("FIC-TXN-TIMEOUT-RETRY-001")
                .razorpayOrderId("order_timeout_001")
                .razorpayPaymentId("pay_timeout_001")
                .amount(new BigDecimal("1499.00"))
                .currency("INR")
                .customerName("Timeout Retry Customer")
                .customerEmail("timeout@example.com")
                .customerPhone("9876543210")
                .shippingAddress("123 Timeout Lane")
                .deliveryCharge(BigDecimal.ZERO)
                .orderItemsJson("[{\"itemId\":101,\"size\":\"M\",\"quantity\":1,\"price\":1499.00}]")
                .paymentStatus("PROCESSING")
                .syncStatus("NOT_SYNCED")
                .createdAt(Instant.now())
                .updatedAt(Instant.now())
                .build();
        tx = transactionRepository.save(tx);

        // Point FiccadoDataSyncService temporarily to the stub server
        String originalUrl = (String) ReflectionTestUtils.getField(syncService, "ficcadoDataUrl");
        ReflectionTestUtils.setField(syncService, "ficcadoDataUrl", "http://127.0.0.1:" + stubPort);

        try {
            // Attempt 1: Encounters 20s delay on stub -> times out at 15s read timeout
            long attempt1Start = System.currentTimeMillis();
            SyncOutcome outcome1 = syncService.executeSyncSale(tx);
            long attempt1Elapsed = System.currentTimeMillis() - attempt1Start;
            System.out.println("MEASURED OUTBOX SYNC TIMEOUT (15s) ELAPSED: " + attempt1Elapsed + " ms");

            assertThat(outcome1.type()).isEqualTo(SyncResultType.TRANSIENT_FAILURE);
            assertThat(attempt1Elapsed).isGreaterThanOrEqualTo(14800L).isLessThan(17500L);

            PaymentTransaction txAfterTimeout = transactionRepository.findByTransactionId(tx.getTransactionId()).orElseThrow();
            assertThat(txAfterTimeout.getSyncStatus()).isEqualTo("RETRY_QUEUED");

            // Attempt 2: Outbox retry runs -> stub immediately returns HTTP 200 with sale details
            SyncOutcome outcome2 = syncService.executeSyncSale(txAfterTimeout);
            assertThat(outcome2.type()).isEqualTo(SyncResultType.SUCCESS);

            PaymentTransaction txCompleted = transactionRepository.findByTransactionId(tx.getTransactionId()).orElseThrow();
            assertThat(txCompleted.getPaymentStatus()).isEqualTo("COMPLETED");
            assertThat(txCompleted.getSyncStatus()).isEqualTo("SYNCED_TO_FICCADO_DATA");
            assertThat(txCompleted.getFiccadoInvoiceNumber()).isEqualTo("INV-TEST-4001");
            assertThat(txCompleted.getFiccadoSaleId()).isEqualTo(4001L);

            // Attempt 3 (Duplicate retry): Idempotent check ensures no reprocessing
            SyncOutcome outcome3 = syncService.executeSyncSale(txCompleted);
            assertThat(outcome3.type()).isEqualTo(SyncResultType.SUCCESS);
            assertThat(outcome3.message()).contains("Already synchronized");

        } finally {
            ReflectionTestUtils.setField(syncService, "ficcadoDataUrl", originalUrl);
            if (tx.getId() != null) {
                transactionRepository.deleteById(tx.getId());
            }
        }
    }
}
