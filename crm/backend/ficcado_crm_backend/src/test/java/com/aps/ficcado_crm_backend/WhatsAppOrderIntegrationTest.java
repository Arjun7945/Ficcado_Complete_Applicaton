package com.aps.ficcado_crm_backend;

import com.aps.ficcado_crm_backend.dto.InternalOrderDto.CreateWhatsAppOrderRequest;
import com.aps.ficcado_crm_backend.dto.InternalOrderDto.WhatsAppOrderLineItem;
import com.aps.ficcado_crm_backend.entity.Inventory;
import com.aps.ficcado_crm_backend.entity.Item;
import com.aps.ficcado_crm_backend.entity.Sale;
import com.aps.ficcado_crm_backend.entity.enums.DeliveryStatus;
import com.aps.ficcado_crm_backend.entity.enums.ItemStatus;
import com.aps.ficcado_crm_backend.entity.enums.PaymentStatus;
import com.aps.ficcado_crm_backend.entity.enums.SaleSource;
import com.aps.ficcado_crm_backend.entity.enums.SaleStatus;
import com.aps.ficcado_crm_backend.repository.InventoryRepository;
import com.aps.ficcado_crm_backend.repository.ItemRepository;
import com.aps.ficcado_crm_backend.repository.SaleRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 2 D2: WhatsApp orders from the website are saved as WHATSAPP sales, idempotently, without taking stock. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class WhatsAppOrderIntegrationTest {

    private static final String SECRET = "ficcado-internal-service-secret-key-change-in-prod";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private ItemRepository itemRepository;
    @Autowired private InventoryRepository inventoryRepository;
    @Autowired private SaleRepository saleRepository;

    private Item item;

    @BeforeEach
    void setUp() {
        item = itemRepository.save(Item.builder()
                .itemName("WA-TEE-" + System.nanoTime())
                .priceOfItem(new BigDecimal("650.00"))
                .currentStatus(ItemStatus.ACTIVE)
                .build());
        inventoryRepository.save(Inventory.builder().item(item).size("L").totalQuantity(5).build());
    }

    @Test
    @DisplayName("Phase2-C1 test 5: a WhatsApp order is saved as WHATSAPP, unpaid, priced on the server, with no stock taken")
    void whatsAppOrder_savedAsUnpaidWhatsAppSale() throws Exception {
        CreateWhatsAppOrderRequest request = request(UUID.randomUUID().toString(), 2);

        send(request)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.invoiceNumber").isString())
                .andExpect(jsonPath("$.isDuplicate").value(false))
                .andExpect(jsonPath("$.subtotal").value(1300.00))
                .andExpect(jsonPath("$.deliveryCharge").value(99))
                .andExpect(jsonPath("$.totalAmount").value(1399.00))
                .andExpect(jsonPath("$.lineItems[0].color").value("Olive"));

        Sale sale = saleRepository.findBySubmissionId(request.submissionId()).orElseThrow();
        assertThat(sale.getSaleSource()).isEqualTo(SaleSource.WHATSAPP);
        assertThat(sale.getSaleStatus()).isEqualTo(SaleStatus.NOT_PROVIDED_OR_ORDER_ONLY_PLACED);
        assertThat(sale.getPaymentStatus()).isEqualTo(PaymentStatus.NOT_PAID);
        assertThat(sale.getDeliveryStatus()).isEqualTo(DeliveryStatus.PENDING);
        assertThat(sale.getCourierName()).isEqualTo("Priority Air Courier");
        assertThat(sale.getStockDeductedAt()).isNull();
        assertThat(inventoryRepository.findByItemIdAndSize(item.getId(), "L").orElseThrow().getTotalQuantity()).isEqualTo(5);
    }

    @Test
    @DisplayName("Phase2-D2: the same submissionId twice gives one sale and the same invoice number")
    void sameSubmissionTwice_oneSale() throws Exception {
        CreateWhatsAppOrderRequest request = request(UUID.randomUUID().toString(), 1);

        String first = send(request).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String second = send(request).andExpect(status().isOk())
                .andExpect(jsonPath("$.isDuplicate").value(true))
                .andReturn().getResponse().getContentAsString();

        assertThat(objectMapper.readTree(second).get("invoiceNumber"))
                .isEqualTo(objectMapper.readTree(first).get("invoiceNumber"));
        assertThat(saleRepository.findAll().stream()
                .filter(s -> request.submissionId().equals(s.getSubmissionId())).count()).isEqualTo(1);
    }

    @Test
    @DisplayName("Phase2-D2: requests over the limits, or without the internal secret, are rejected")
    void limitsAndSecretEnforced() throws Exception {
        send(request(UUID.randomUUID().toString(), 11)).andExpect(status().isBadRequest());
        send(request("short", 1)).andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/internal/orders/whatsapp-orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request(UUID.randomUUID().toString(), 1))))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Phase2-D2: an order for more than the stock is refused and nothing is saved")
    void moreThanStock_refused() throws Exception {
        CreateWhatsAppOrderRequest request = request(UUID.randomUUID().toString(), 6);

        send(request).andExpect(status().isUnprocessableEntity());

        assertThat(saleRepository.findBySubmissionId(request.submissionId())).isEmpty();
    }

    private ResultActions send(CreateWhatsAppOrderRequest request) throws Exception {
        return mockMvc.perform(post("/api/internal/orders/whatsapp-orders")
                .header("X-Internal-Secret", SECRET)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)));
    }

    private CreateWhatsAppOrderRequest request(String submissionId, int quantity) {
        String phone = "9" + ThreadLocalRandom.current().nextLong(100_000_000L, 999_999_999L);
        return new CreateWhatsAppOrderRequest(submissionId, "WhatsApp Tester", phone, null,
                "12 Test Street, Kochi, Kerala 682001", "del-priority",
                List.of(new WhatsAppOrderLineItem(item.getId(), "L", "Olive", quantity)));
    }
}
