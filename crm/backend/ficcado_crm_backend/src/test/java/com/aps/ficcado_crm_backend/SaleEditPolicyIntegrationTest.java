package com.aps.ficcado_crm_backend;

import com.aps.ficcado_crm_backend.entity.Admin;
import com.aps.ficcado_crm_backend.entity.Inventory;
import com.aps.ficcado_crm_backend.entity.Item;
import com.aps.ficcado_crm_backend.entity.Sale;
import com.aps.ficcado_crm_backend.entity.SaleLineItem;
import com.aps.ficcado_crm_backend.entity.SaleStatusHistory;
import com.aps.ficcado_crm_backend.entity.enums.AdminRole;
import com.aps.ficcado_crm_backend.entity.enums.DeliveryStatus;
import com.aps.ficcado_crm_backend.entity.enums.FulfilmentSource;
import com.aps.ficcado_crm_backend.entity.enums.ItemStatus;
import com.aps.ficcado_crm_backend.entity.enums.PaymentStatus;
import com.aps.ficcado_crm_backend.entity.enums.SaleSource;
import com.aps.ficcado_crm_backend.entity.enums.SaleStatus;
import com.aps.ficcado_crm_backend.repository.AdminRepository;
import com.aps.ficcado_crm_backend.repository.InventoryRepository;
import com.aps.ficcado_crm_backend.repository.ItemRepository;
import com.aps.ficcado_crm_backend.repository.SaleRepository;
import com.aps.ficcado_crm_backend.repository.SaleStatusHistoryRepository;
import com.aps.ficcado_crm_backend.service.SaleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 2 C4: per-source edit rights, the delivery endpoint, and the status history. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SaleEditPolicyIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private SaleService saleService;
    @Autowired private SaleRepository saleRepository;
    @Autowired private SaleStatusHistoryRepository historyRepository;
    @Autowired private ItemRepository itemRepository;
    @Autowired private InventoryRepository inventoryRepository;
    @Autowired private AdminRepository adminRepository;

    private Admin admin;
    private Item item;

    @BeforeEach
    void setUp() {
        admin = adminRepository.findByEmailId("admin@ficcado.com")
                .orElseGet(() -> adminRepository.save(Admin.builder()
                        .adminName("Test Superadmin")
                        .emailId("admin@ficcado.com")
                        .passwordHash("$2a$10$ecOmlKKAMHPmImwe/hl/YuTP4k..3jN2UW4Yp1RRItvHwVcw4odG2")
                        .role(AdminRole.SUPERADMIN)
                        .isActive(true)
                        .build()));
        item = itemRepository.save(Item.builder()
                .itemName("POLICY-TEE-" + System.nanoTime())
                .priceOfItem(new BigDecimal("400.00"))
                .currentStatus(ItemStatus.ACTIVE)
                .build());
        inventoryRepository.save(Inventory.builder().item(item).size("M").totalQuantity(10).build());
    }

    @Test
    @DisplayName("Phase2-C4: a direct PUT changing the amount of a website sale gets 403 and the database is unchanged")
    void fullEditOfWebsiteSale_forbidden() throws Exception {
        Sale sale = saveSale(SaleSource.WEBSITE);

        mockMvc.perform(put("/api/sales/" + sale.getId()).with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(saleJson(sale.getInvoiceNumber(), "99.00")))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/sales/" + sale.getId() + "/add-items").with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"items\":[{\"itemId\":" + item.getId() + ",\"itemName\":\"x\",\"size\":\"M\",\"quantity\":1,\"priceEach\":400,\"totalPrice\":400}]}"))
                .andExpect(status().isForbidden());

        Sale reloaded = saleRepository.findById(sale.getId()).orElseThrow();
        assertThat(reloaded.getTotalAmount()).isEqualByComparingTo("400.00");
    }

    @Test
    @DisplayName("Phase2-C4: WhatsApp and custom sales are delivery-only too; admin sales still allow a full edit")
    void policyPerSource() throws Exception {
        for (SaleSource source : List.of(SaleSource.WHATSAPP, SaleSource.CUSTOM)) {
            Sale sale = saveSale(source);
            mockMvc.perform(put("/api/sales/" + sale.getId()).with(asAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(saleJson(sale.getInvoiceNumber(), "99.00")))
                    .andExpect(status().isForbidden());
        }

        Sale adminSale = saveSale(SaleSource.ADMIN);
        mockMvc.perform(put("/api/sales/" + adminSale.getId()).with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(saleJson(adminSale.getInvoiceNumber(), "350.00")))
                .andExpect(status().isOk());
        assertThat(saleRepository.findById(adminSale.getId()).orElseThrow().getTotalAmount()).isEqualByComparingTo("350.00");
    }

    @Test
    @DisplayName("Phase2-C4: the delivery endpoint updates a website sale and writes one history row per change")
    void deliveryUpdate_writesHistory() throws Exception {
        Sale sale = saveSale(SaleSource.WEBSITE);

        mockMvc.perform(patch("/api/sales/" + sale.getId() + "/delivery").with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"deliveryStatus":"IN_TRANSIT","courierName":"Delhivery","trackingNumber":"DL123",
                                 "trackingUrl":"https://track.example/DL123","expectedDeliveryDate":"2026-12-12"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.deliveryStatus").value("IN_TRANSIT"))
                .andExpect(jsonPath("$.trackingNumber").value("DL123"));

        // Same status again only edits tracking: no second history row.
        mockMvc.perform(patch("/api/sales/" + sale.getId() + "/delivery").with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveryStatus\":\"IN_TRANSIT\",\"trackingNumber\":\"DL124\"}"))
                .andExpect(status().isOk());

        List<SaleStatusHistory> history = historyRepository.findBySaleIdOrderByChangedAtAscIdAsc(sale.getId());
        assertThat(history).hasSize(1);
        assertThat(history.get(0).getFromStatus()).isEqualTo(DeliveryStatus.PENDING);
        assertThat(history.get(0).getToStatus()).isEqualTo(DeliveryStatus.IN_TRANSIT);
        assertThat(history.get(0).getChangedAt()).isNotNull();
    }

    @Test
    @DisplayName("Phase2-C4: unknown statuses are rejected, and a cancelled order cannot move again")
    void invalidTransitionsRejected() throws Exception {
        Sale sale = saveSale(SaleSource.WEBSITE);

        mockMvc.perform(patch("/api/sales/" + sale.getId() + "/delivery").with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveryStatus\":\"teleported\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch("/api/sales/" + sale.getId() + "/delivery").with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveryStatus\":\"CANCELLED\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/sales/" + sale.getId() + "/delivery").with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveryStatus\":\"IN_TRANSIT\"}"))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    @DisplayName("Phase2-D2: confirming a WhatsApp order takes its stock once; cancelling an unconfirmed one takes none")
    void confirmingWhatsAppOrder_takesStockOnce() throws Exception {
        Sale order = saveSale(SaleSource.WHATSAPP);
        assertThat(stockOfM()).isEqualTo(10);

        mockMvc.perform(patch("/api/sales/" + order.getId() + "/delivery").with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveryStatus\":\"CONFIRMED\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/sales/" + order.getId() + "/delivery").with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveryStatus\":\"PACKED_AND_READY_FOR_SHIPMENT\"}"))
                .andExpect(status().isOk());
        assertThat(stockOfM()).isEqualTo(9);
        assertThat(saleRepository.findById(order.getId()).orElseThrow().getStockDeductedAt()).isNotNull();

        Sale cancelled = saveSale(SaleSource.WHATSAPP);
        mockMvc.perform(patch("/api/sales/" + cancelled.getId() + "/delivery").with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveryStatus\":\"CANCELLED\"}"))
                .andExpect(status().isOk());
        assertThat(stockOfM()).isEqualTo(9);
    }

    private int stockOfM() {
        return inventoryRepository.findByItemIdAndSize(item.getId(), "M").orElseThrow().getTotalQuantity();
    }

    private RequestPostProcessor asAdmin() {
        return authentication(new UsernamePasswordAuthenticationToken(admin, null,
                List.of(new SimpleGrantedAuthority("ROLE_SUPERADMIN"))));
    }

    private Sale saveSale(SaleSource source) {
        Sale sale = Sale.builder()
                .invoiceNumber("FIC-POLICY-" + System.nanoTime())
                .saleSource(source)
                .saleStatus(SaleStatus.NOT_PROVIDED_OR_ORDER_ONLY_PLACED)
                .paymentStatus(PaymentStatus.NOT_PAID)
                .deliveryStatus(DeliveryStatus.PENDING)
                .customerName("Policy Tester")
                .customerPhoneNumber("9" + ThreadLocalRandom.current().nextLong(100_000_000L, 999_999_999L))
                .totalAmount(new BigDecimal("400.00"))
                .fulfilmentSource(FulfilmentSource.TAKE_FROM_INVENTORY)
                .lineItems(new ArrayList<>())
                .build();
        sale.getLineItems().add(SaleLineItem.builder().sale(sale).item(item).itemName(item.getItemName())
                .size("M").quantity(1).priceEach(new BigDecimal("400.00")).totalPrice(new BigDecimal("400.00")).build());
        return saleService.createSale(sale, admin);
    }

    private String saleJson(String invoiceNumber, String totalAmount) {
        return """
                {"invoiceNumber":"%s","customerName":"Policy Tester","customerPhoneNumber":"9000000000",
                 "saleStatus":"NOT_PROVIDED_OR_ORDER_ONLY_PLACED","paymentStatus":"NOT_PAID","deliveryStatus":"PENDING",
                 "deliveryChargeEnabled":false,"deliveryChargeAmount":0,"fulfilmentSource":"TAKE_FROM_INVENTORY",
                 "discount":0,"totalAmount":%s,
                 "lineItems":[{"itemId":%d,"itemName":"%s","size":"M","quantity":1,"priceEach":400,"totalPrice":400}]}
                """.formatted(invoiceNumber, totalAmount, item.getId(), item.getItemName());
    }
}
