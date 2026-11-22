package com.aps.ficcado_payment_gateway_data;

import com.aps.ficcado_payment_gateway_data.dto.PaymentDto.VerifyPaymentRequest;
import com.aps.ficcado_payment_gateway_data.entity.PaymentStatus;
import com.aps.ficcado_payment_gateway_data.entity.PaymentTransaction;
import com.aps.ficcado_payment_gateway_data.repository.PaymentTransactionRepository;
import com.aps.ficcado_payment_gateway_data.repository.WebhookLogRepository;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PaymentIdempotencyTest {

    private static final String GATEWAY_SECRET = "ficcado-gateway-internal-secret-2026";
    private static final String MOCK_SECRET = "rzp_test_mock_secret";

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

    @Autowired
    private WebhookLogRepository webhookLogRepository;

    private final AtomicInteger syncInvocationCount = new AtomicInteger(0);

    @BeforeEach
    void setUp() {
        webhookLogRepository.deleteAll();
        transactionRepository.deleteAll();
        syncInvocationCount.set(0);
        when(syncService.syncSaleToFiccadoData(any())).thenAnswer(invocation -> {
            PaymentTransaction arg = invocation.getArgument(0);
            PaymentTransaction fresh = transactionRepository.findById(arg.getId()).orElse(arg);
            fresh.setSyncStatus("SYNCED_TO_FICCADO_DATA");
            fresh.setFiccadoInvoiceNumber("INV-" + fresh.getTransactionId());
            fresh.setFiccadoSaleId(1000L + fresh.getId());
            fresh.transitionTo(PaymentStatus.COMPLETED, null);
            transactionRepository.saveAndFlush(fresh);
            syncInvocationCount.incrementAndGet();
            return true;
        });
    }

    @Test
    @DisplayName("VW-032: verifyPayment when transaction is already COMPLETED returns success without 500")
    void verifyWhenAlreadyCompletedReturnsSuccess() throws Exception {
        String orderId = "order_idem_comp_1";
        String paymentId = "pay_idem_comp_1";

        PaymentTransaction tx = PaymentTransaction.builder()
                .transactionId("FIC-TXN-IDEM-COMP-1")
                .razorpayOrderId(orderId)
                .amount(BigDecimal.valueOf(1499))
                .customerName("Idempotent User")
                .customerEmail("idem@ficcado.in")
                .customerPhone("9876543210")
                .shippingAddress("Aluva, Kerala")
                .orderItemsJson("[]")
                .paymentStatus("COMPLETED")
                .syncStatus("SYNCED_TO_FICCADO_DATA")
                .ficcadoInvoiceNumber("INV-2026-COMP-1")
                .ficcadoSaleId(101L)
                .build();
        transactionRepository.save(tx);

        String signature = razorpayService.calculateHmacSha256(orderId + "|" + paymentId, MOCK_SECRET);
        VerifyPaymentRequest req = new VerifyPaymentRequest(orderId, paymentId, signature);

        mockMvc.perform(post("/api/v1/payments/verify")
                        .header("X-Gateway-Secret", GATEWAY_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().is2xxSuccessful())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.verified").value(true))
                .andExpect(jsonPath("$.invoiceNumber").value("INV-2026-COMP-1"))
                .andExpect(jsonPath("$.saleId").value(101))
                .andExpect(jsonPath("$.status").value("COMPLETED"));

        assertEquals(0, syncInvocationCount.get(), "Sync must not be called when already completed");
    }

    @Test
    @DisplayName("VW-032: webhook payment.captured when transaction is already COMPLETED returns 200 without 500")
    void webhookWhenAlreadyCompletedReturns200WithoutReprocessing() throws Exception {
        String orderId = "order_idem_comp_2";
        String paymentId = "pay_idem_comp_2";
        String eventId = "evt_idem_comp_new_99";

        PaymentTransaction tx = PaymentTransaction.builder()
                .transactionId("FIC-TXN-IDEM-COMP-2")
                .razorpayOrderId(orderId)
                .amount(BigDecimal.valueOf(2499))
                .customerName("Idempotent User 2")
                .customerEmail("idem2@ficcado.in")
                .customerPhone("9876543210")
                .shippingAddress("Kochi, Kerala")
                .orderItemsJson("[]")
                .paymentStatus("COMPLETED")
                .syncStatus("SYNCED_TO_FICCADO_DATA")
                .ficcadoInvoiceNumber("INV-2026-COMP-2")
                .ficcadoSaleId(102L)
                .build();
        transactionRepository.save(tx);

        String payload = """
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

        String signature = razorpayService.calculateHmacSha256(payload, "rzp_test_webhook_secret");

        mockMvc.perform(post("/api/v1/webhooks/razorpay")
                        .header("X-Razorpay-Signature", signature)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("already_completed"));

        assertEquals(0, syncInvocationCount.get(), "Sync must not be called when already completed");
    }

    @Test
    @DisplayName("VW-032: Illegal transition from FAILED to verify returns 409 Conflict, never 500")
    void illegalTransitionReturns409Conflict() throws Exception {
        String orderId = "order_failed_test";
        String paymentId = "pay_failed_test";

        PaymentTransaction tx = PaymentTransaction.builder()
                .transactionId("FIC-TXN-FAILED-1")
                .razorpayOrderId(orderId)
                .amount(BigDecimal.valueOf(1499))
                .customerName("Failed User")
                .customerEmail("fail@ficcado.in")
                .customerPhone("9876543210")
                .shippingAddress("Calicut")
                .orderItemsJson("[]")
                .paymentStatus("FAILED")
                .failureReason("User bank declined")
                .build();
        transactionRepository.save(tx);

        String signature = razorpayService.calculateHmacSha256(orderId + "|" + paymentId, MOCK_SECRET);
        VerifyPaymentRequest req = new VerifyPaymentRequest(orderId, paymentId, signature);

        mockMvc.perform(post("/api/v1/payments/verify")
                        .header("X-Gateway-Secret", GATEWAY_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.verified").value(false));

        assertEquals(0, syncInvocationCount.get());
    }

    @Test
    @DisplayName("VW-032 Proof: 100 verify/webhook pairs in both orders + 10 duplicate webhooks -> 0 non-2xx, exactly 1 sale sync per tx")
    void test100PairsInBothOrdersPlusDuplicateWebhooks() throws Exception {
        // 50 pairs: verify first, then webhook second
        for (int i = 1; i <= 50; i++) {
            String orderId = "order_pair_vf_" + i;
            String paymentId = "pay_pair_vf_" + i;
            String eventId = "evt_pair_vf_" + i;

            PaymentTransaction tx = PaymentTransaction.builder()
                    .transactionId("FIC-TXN-VF-" + i)
                    .razorpayOrderId(orderId)
                    .amount(BigDecimal.valueOf(1000 + i))
                    .customerName("Buyer VF " + i)
                    .customerEmail("vf" + i + "@ficcado.in")
                    .customerPhone("9876543210")
                    .shippingAddress("Address VF " + i)
                    .orderItemsJson("[]")
                    .paymentStatus("CREATED")
                    .syncStatus("PENDING")
                    .build();
            transactionRepository.save(tx);

            // Step 1: Client calls /verify
            String verifySig = razorpayService.calculateHmacSha256(orderId + "|" + paymentId, MOCK_SECRET);
            VerifyPaymentRequest req = new VerifyPaymentRequest(orderId, paymentId, verifySig);

            mockMvc.perform(post("/api/v1/payments/verify")
                            .header("X-Gateway-Secret", GATEWAY_SECRET)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().is2xxSuccessful())
                    .andExpect(jsonPath("$.verified").value(true));

            // Step 2: Gateway webhook delivers payment.captured
            String payload = """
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
            String whSig = razorpayService.calculateHmacSha256(payload, "rzp_test_webhook_secret");

            mockMvc.perform(post("/api/v1/webhooks/razorpay")
                            .header("X-Razorpay-Signature", whSig)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isOk());
        }

        // 50 pairs: webhook first, then verify second
        for (int i = 1; i <= 50; i++) {
            String orderId = "order_pair_wf_" + i;
            String paymentId = "pay_pair_wf_" + i;
            String eventId = "evt_pair_wf_" + i;

            PaymentTransaction tx = PaymentTransaction.builder()
                    .transactionId("FIC-TXN-WF-" + i)
                    .razorpayOrderId(orderId)
                    .amount(BigDecimal.valueOf(2000 + i))
                    .customerName("Buyer WF " + i)
                    .customerEmail("wf" + i + "@ficcado.in")
                    .customerPhone("9876543210")
                    .shippingAddress("Address WF " + i)
                    .orderItemsJson("[]")
                    .paymentStatus("CREATED")
                    .syncStatus("PENDING")
                    .build();
            transactionRepository.save(tx);

            // Step 1: Webhook arrives first
            String payload = """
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
            String whSig = razorpayService.calculateHmacSha256(payload, "rzp_test_webhook_secret");

            mockMvc.perform(post("/api/v1/webhooks/razorpay")
                            .header("X-Razorpay-Signature", whSig)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isOk());

            // Step 2: Client calls /verify
            String verifySig = razorpayService.calculateHmacSha256(orderId + "|" + paymentId, MOCK_SECRET);
            VerifyPaymentRequest req = new VerifyPaymentRequest(orderId, paymentId, verifySig);

            mockMvc.perform(post("/api/v1/payments/verify")
                            .header("X-Gateway-Secret", GATEWAY_SECRET)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().is2xxSuccessful())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.verified").value(true))
                    .andExpect(jsonPath("$.status").value("COMPLETED"));
        }

        // 10 duplicate webhooks on transaction WF-1
        String dupOrderId = "order_pair_wf_1";
        String dupPaymentId = "pay_pair_wf_1";
        for (int d = 1; d <= 10; d++) {
            String dupPayload = """
                    {
                        "event_id": "evt_dup_%d",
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
                    """.formatted(d, dupPaymentId, dupOrderId);
            String dupSig = razorpayService.calculateHmacSha256(dupPayload, "rzp_test_webhook_secret");

            mockMvc.perform(post("/api/v1/webhooks/razorpay")
                            .header("X-Razorpay-Signature", dupSig)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(dupPayload))
                    .andExpect(status().isOk());
        }

        // Exact synchronization assertions:
        // Exactly 100 sales synchronized (50 from VF + 50 from WF); 0 duplicates from duplicate webhooks or verify
        assertEquals(100, syncInvocationCount.get(),
                "Exactly 100 sales must be synchronized for the 100 transactions; zero duplicates allowed");
    }
}
