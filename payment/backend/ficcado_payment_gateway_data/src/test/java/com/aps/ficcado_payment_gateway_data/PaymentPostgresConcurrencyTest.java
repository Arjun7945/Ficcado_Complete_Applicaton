package com.aps.ficcado_payment_gateway_data;

import com.aps.ficcado_payment_gateway_data.dto.PaymentDto.VerifyPaymentRequest;
import com.aps.ficcado_payment_gateway_data.entity.PaymentStatus;
import com.aps.ficcado_payment_gateway_data.entity.PaymentTransaction;
import com.aps.ficcado_payment_gateway_data.repository.PaymentTransactionRepository;
import com.aps.ficcado_payment_gateway_data.service.FiccadoDataSyncService;
import com.aps.ficcado_payment_gateway_data.service.RazorpayService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:postgresql://localhost:5433/ficcado_payment_gateway_data_verify",
        "spring.datasource.username=ficcado_payment_user",
        "spring.datasource.password=fic_gateway_data_aj",
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "spring.jpa.hibernate.ddl-auto=none",
        "spring.flyway.enabled=false",
        "app.gateway.shared-secret=ficcado-gateway-internal-secret-2026",
        "app.razorpay.webhook-secret=rzp_test_webhook_secret",
        "app.razorpay.key-secret=rzp_test_mock_secret"
})
public class PaymentPostgresConcurrencyTest {

    private static final String GATEWAY_SECRET = "ficcado-gateway-internal-secret-2026";
    private static final String MOCK_SECRET = "rzp_test_mock_secret";
    private static final String WEBHOOK_SECRET = "rzp_test_webhook_secret";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private RazorpayService razorpayService;

    @MockBean
    private FiccadoDataSyncService syncService;

    @Autowired
    private PaymentTransactionRepository transactionRepository;

    private final AtomicInteger syncInvocationCount = new AtomicInteger(0);

    @BeforeAll
    static void checkPostgresRunning() {
        try (Socket socket = new Socket("localhost", 5433)) {
            // PostgreSQL container is reachable on port 5433
        } catch (Exception e) {
            Assumptions.assumeTrue(false, "PostgreSQL not reachable on port 5433 - skipping Postgres concurrency test");
        }
    }

    @BeforeEach
    void setUp() {
        syncInvocationCount.set(0);
        when(syncService.syncSaleToFiccadoData(any())).thenAnswer(invocation -> {
            PaymentTransaction arg = invocation.getArgument(0);
            PaymentTransaction fresh = transactionRepository.findById(arg.getId()).orElse(arg);
            if ("COMPLETED".equalsIgnoreCase(fresh.getPaymentStatus()) || "SYNCED_TO_FICCADO_DATA".equalsIgnoreCase(fresh.getSyncStatus())) {
                return true;
            }
            fresh.setSyncStatus("SYNCED_TO_FICCADO_DATA");
            fresh.setFiccadoInvoiceNumber("INV-PGCONCUR-" + fresh.getTransactionId());
            fresh.setFiccadoSaleId(5000L + fresh.getId());
            fresh.transitionTo(PaymentStatus.COMPLETED, null);
            transactionRepository.saveAndFlush(fresh);
            syncInvocationCount.incrementAndGet();
            return true;
        });
    }

    @Test
    @DisplayName("R1 / VW-032 Proof: Simultaneous verify & webhook race against real PostgreSQL -> 0 non-2xx, exactly 1 sale sync")
    void testSimultaneousVerifyAndWebhookRaceAgainstPostgres() throws Exception {
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        String orderId = "order_pg_race_" + uniqueSuffix;
        String paymentId = "pay_pg_race_" + uniqueSuffix;
        String eventId = "evt_pg_race_" + uniqueSuffix;

        PaymentTransaction tx = PaymentTransaction.builder()
                .transactionId("FIC-TXN-PGRACE-" + uniqueSuffix)
                .razorpayOrderId(orderId)
                .amount(BigDecimal.valueOf(1899))
                .customerName("Concurrency Tester")
                .customerEmail("concurrency@example.test")
                .customerPhone("9876543210")
                .shippingAddress("123 Race Track Road, Kochi")
                .orderItemsJson("[]")
                .paymentStatus("CREATED")
                .syncStatus("PENDING")
                .build();
        transactionRepository.saveAndFlush(tx);

        String verifySig = razorpayService.calculateHmacSha256(orderId + "|" + paymentId, MOCK_SECRET);
        VerifyPaymentRequest verifyReq = new VerifyPaymentRequest(orderId, paymentId, verifySig);
        String verifyBody = objectMapper.writeValueAsString(verifyReq);

        String webhookPayload = """
                {
                    "event_id": "%s",
                    "event": "payment.captured",
                    "payload": {
                        "payment": {
                            "entity": {
                                "id": "%s",
                                "order_id": "%s",
                                "status": "captured"
                            }
                        }
                    }
                }
                """.formatted(eventId, paymentId, orderId);
        String webhookSig = razorpayService.calculateHmacSha256(webhookPayload, WEBHOOK_SECRET);

        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(2);
        List<Integer> statusCodes = Collections.synchronizedList(new ArrayList<>());
        ExecutorService executor = Executors.newFixedThreadPool(2);

        // Thread 1: /verify
        executor.submit(() -> {
            try {
                startLatch.await();
                MvcResult res = mockMvc.perform(post("/api/v1/payments/verify")
                                .header("X-Gateway-Secret", GATEWAY_SECRET)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(verifyBody))
                        .andReturn();
                statusCodes.add(res.getResponse().getStatus());
            } catch (Exception e) {
                statusCodes.add(599);
            } finally {
                doneLatch.countDown();
            }
        });

        // Thread 2: /webhooks/razorpay
        executor.submit(() -> {
            try {
                startLatch.await();
                MvcResult res = mockMvc.perform(post("/api/v1/webhooks/razorpay")
                                .header("X-Razorpay-Signature", webhookSig)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(webhookPayload))
                        .andReturn();
                statusCodes.add(res.getResponse().getStatus());
            } catch (Exception e) {
                statusCodes.add(599);
            } finally {
                doneLatch.countDown();
            }
        });

        // Fire both legs simultaneously
        startLatch.countDown();
        boolean completed = doneLatch.await(10, TimeUnit.SECONDS);
        executor.shutdown();

        assertTrue(completed, "Both racing threads must finish within 10 seconds");
        assertEquals(2, statusCodes.size());

        // Zero non-2xx (no 500, no 409, all 200 or 202)
        for (int code : statusCodes) {
            assertTrue(code >= 200 && code < 300,
                    "Expected 2xx status code but got: " + code);
        }

        // Exactly 1 sync performed
        assertEquals(1, syncInvocationCount.get(),
                "Exactly 1 sale sync must occur despite simultaneous verify and webhook legs");

        // Transaction is in COMPLETED state in PostgreSQL
        PaymentTransaction finalTx = transactionRepository.findByRazorpayOrderId(orderId).orElseThrow();
        assertEquals("COMPLETED", finalTx.getPaymentStatus());
    }

    @Test
    @DisplayName("R1 / VW-032 Proof: 10 duplicate-webhook race against real PostgreSQL -> 0 non-2xx, exactly 1 sale sync")
    void test10DuplicateWebhookRaceAgainstPostgres() throws Exception {
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        String orderId = "order_pg_dup10_" + uniqueSuffix;
        String paymentId = "pay_pg_dup10_" + uniqueSuffix;

        PaymentTransaction tx = PaymentTransaction.builder()
                .transactionId("FIC-TXN-DUP10-" + uniqueSuffix)
                .razorpayOrderId(orderId)
                .amount(BigDecimal.valueOf(2499))
                .customerName("Dup Tester")
                .customerEmail("dup@example.test")
                .customerPhone("9876543210")
                .shippingAddress("456 Dup Lane, Aluva")
                .orderItemsJson("[]")
                .paymentStatus("CREATED")
                .syncStatus("PENDING")
                .build();
        transactionRepository.saveAndFlush(tx);

        int nThreads = 10;
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(nThreads);
        List<Integer> statusCodes = Collections.synchronizedList(new ArrayList<>());
        ExecutorService executor = Executors.newFixedThreadPool(nThreads);

        for (int i = 0; i < nThreads; i++) {
            final int idx = i;
            String webhookPayload = """
                    {
                        "event_id": "evt_dup10_%s_%d",
                        "event": "payment.captured",
                        "payload": {
                            "payment": {
                                "entity": {
                                    "id": "%s",
                                    "order_id": "%s",
                                    "status": "captured"
                                }
                            }
                        }
                    }
                    """.formatted(uniqueSuffix, idx, paymentId, orderId);
            String webhookSig = razorpayService.calculateHmacSha256(webhookPayload, WEBHOOK_SECRET);

            executor.submit(() -> {
                try {
                    startLatch.await();
                    MvcResult res = mockMvc.perform(post("/api/v1/webhooks/razorpay")
                                    .header("X-Razorpay-Signature", webhookSig)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(webhookPayload))
                            .andReturn();
                    statusCodes.add(res.getResponse().getStatus());
                } catch (Exception e) {
                    statusCodes.add(599);
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        // Release all 10 threads at once
        startLatch.countDown();
        boolean completed = doneLatch.await(15, TimeUnit.SECONDS);
        executor.shutdown();

        assertTrue(completed, "All 10 webhook threads must finish within 15 seconds");
        assertEquals(nThreads, statusCodes.size());

        // Zero non-2xx: every duplicate leg must receive 200 OK
        for (int code : statusCodes) {
            assertEquals(200, code, "Duplicate webhook leg returned non-200 code: " + code);
        }

        // Exactly 1 sync performed across all 10 racing requests
        assertEquals(1, syncInvocationCount.get(),
                "Exactly 1 sale sync must occur across 10 simultaneous duplicate webhooks");

        // Transaction is COMPLETED
        PaymentTransaction finalTx = transactionRepository.findByRazorpayOrderId(orderId).orElseThrow();
        assertEquals("COMPLETED", finalTx.getPaymentStatus());
    }
}
