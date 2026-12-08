package com.aps.ficcado_crm_backend;

import com.aps.ficcado_crm_backend.entity.Admin;
import com.aps.ficcado_crm_backend.entity.Inventory;
import com.aps.ficcado_crm_backend.entity.Item;
import com.aps.ficcado_crm_backend.entity.Sale;
import com.aps.ficcado_crm_backend.entity.SaleLineItem;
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
import com.aps.ficcado_crm_backend.service.SaleService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 2 C3/C5: the paged sales list and per-tab counts. Every sale here shares one random marker in its customer
 * name, and every request searches for it, so rows left by other tests never affect the numbers.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SaleListIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private SaleService saleService;
    @Autowired private ItemRepository itemRepository;
    @Autowired private InventoryRepository inventoryRepository;
    @Autowired private AdminRepository adminRepository;

    private Admin admin;
    private Item item;
    private String marker;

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
                .itemName("LIST-TEE-" + System.nanoTime())
                .priceOfItem(new BigDecimal("100.00"))
                .currentStatus(ItemStatus.ACTIVE)
                .build());
        inventoryRepository.save(Inventory.builder().item(item).size("M").totalQuantity(100).build());
        // Letters only: digits in the marker would also match phone numbers.
        marker = "zq" + ThreadLocalRandom.current().ints(10, 0, 26).mapToObj(i -> String.valueOf((char) ('a' + i))).collect(Collectors.joining());
    }

    @Test
    @DisplayName("Phase2-C3: each source's sale appears only in its own tab and in All; counts match")
    void tabsAndCounts() throws Exception {
        for (SaleSource source : SaleSource.values()) {
            saveSale(source, "100.00", PaymentStatus.PAID, "98" + (10000000 + source.ordinal()));
        }

        for (SaleSource source : SaleSource.values()) {
            JsonNode page = json(list().param("source", source.name()));
            assertThat(page.get("totalElements").asLong()).isEqualTo(1);
            assertThat(page.get("content").get(0).get("saleSource").asText()).isEqualTo(source.name());
        }
        assertThat(json(list()).get("totalElements").asLong()).isEqualTo(4);

        JsonNode counts = json(get("/api/sales/counts").param("q", marker).with(asAdmin()));
        assertThat(counts.get("ALL").asLong()).isEqualTo(4);
        assertThat(counts.get("WEBSITE").asLong()).isEqualTo(1);
        assertThat(counts.get("WHATSAPP").asLong()).isEqualTo(1);
    }

    @Test
    @DisplayName("Phase2-C5: search covers invoice, transaction, Razorpay order, email and phone digits; filters combine")
    void searchAndFilters() throws Exception {
        String phone = "9" + ThreadLocalRandom.current().nextLong(100_000_000L, 999_999_999L);
        Sale target = saveSale(SaleSource.WEBSITE, "250.00", PaymentStatus.PAID, phone);
        saveSale(SaleSource.WEBSITE, "100.00", PaymentStatus.NOT_PAID, "9123456780");

        assertThat(json(search(marker.toUpperCase() + "  ")).get("totalElements").asLong()).isEqualTo(2);
        assertThat(only(json(search(target.getInvoiceNumber()))).get("id").asLong()).isEqualTo(target.getId());
        assertThat(only(json(search(target.getTransactionId()))).get("id").asLong()).isEqualTo(target.getId());
        assertThat(only(json(search(target.getRazorpayOrderId()))).get("id").asLong()).isEqualTo(target.getId());
        assertThat(only(json(search("+91 " + phone.substring(0, 5) + "-" + phone.substring(5)))).get("id").asLong()).isEqualTo(target.getId());

        JsonNode paidWebsite = json(list().param("source", "WEBSITE").param("paymentStatus", "PAID"));
        assertThat(only(paidWebsite).get("id").asLong()).isEqualTo(target.getId());

        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        assertThat(json(list().param("from", today.toString()).param("to", today.toString())).get("totalElements").asLong()).isEqualTo(2);
        assertThat(json(list().param("to", today.minusDays(1).toString())).get("totalElements").asLong()).isZero();
    }

    @Test
    @DisplayName("Phase2-C5: the 'Not Paid' filter finds both UNPAID and NOT_PAID sales; both are shown as 'Not Paid'")
    void notPaidFilterCoversBothValues() throws Exception {
        Sale unpaid = saveSale(SaleSource.ADMIN, "100.00", PaymentStatus.UNPAID, "9000000011");
        Sale notPaid = saveSale(SaleSource.ADMIN, "100.00", PaymentStatus.NOT_PAID, "9000000012");
        saveSale(SaleSource.ADMIN, "100.00", PaymentStatus.PAID, "9000000013");

        for (String value : List.of("UNPAID", "NOT_PAID")) {
            assertThat(ids(json(list().param("paymentStatus", value))))
                    .containsExactlyInAnyOrder(unpaid.getId(), notPaid.getId());
        }
    }

    @Test
    @DisplayName("Phase2-C5: newest first by default, numeric sort by amount, and pagination per tab")
    void sortAndPaging() throws Exception {
        Sale small = saveSale(SaleSource.ADMIN, "90.00", PaymentStatus.PAID, "9000000001");
        Sale large = saveSale(SaleSource.ADMIN, "1000.00", PaymentStatus.PAID, "9000000002");
        Sale middle = saveSale(SaleSource.ADMIN, "200.00", PaymentStatus.PAID, "9000000003");

        assertThat(ids(json(list()))).containsExactly(middle.getId(), large.getId(), small.getId());
        assertThat(ids(json(list().param("sort", "totalAmount").param("direction", "asc"))))
                .containsExactly(small.getId(), middle.getId(), large.getId());

        JsonNode secondPage = json(list().param("size", "2").param("page", "1"));
        assertThat(secondPage.get("totalPages").asInt()).isEqualTo(2);
        assertThat(ids(secondPage)).containsExactly(small.getId());

        mockMvc.perform(list().param("sort", "customerAddress")).andExpect(status().isBadRequest());
        mockMvc.perform(list().param("paymentStatus", "MAYBE")).andExpect(status().isBadRequest());
    }

    private MockHttpServletRequestBuilder search(String q) {
        return get("/api/sales/page").param("q", q).with(asAdmin());
    }

    private MockHttpServletRequestBuilder list() {
        return get("/api/sales/page").param("q", marker).with(asAdmin());
    }

    private JsonNode json(MockHttpServletRequestBuilder request) throws Exception {
        String body = mockMvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private static JsonNode only(JsonNode page) {
        assertThat(page.get("totalElements").asLong()).isEqualTo(1);
        return page.get("content").get(0);
    }

    private static List<Long> ids(JsonNode page) {
        List<Long> ids = new ArrayList<>();
        page.get("content").forEach(row -> ids.add(row.get("id").asLong()));
        return ids;
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor asAdmin() {
        return authentication(new UsernamePasswordAuthenticationToken(admin, null,
                List.of(new SimpleGrantedAuthority("ROLE_SUPERADMIN"))));
    }

    private Sale saveSale(SaleSource source, String amount, PaymentStatus paymentStatus, String phone) throws InterruptedException {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        Sale sale = Sale.builder()
                .invoiceNumber("FIC-LIST-" + unique)
                .saleSource(source)
                .saleStatus(SaleStatus.NOT_PROVIDED_OR_ORDER_ONLY_PLACED)
                .paymentStatus(paymentStatus)
                .deliveryStatus(DeliveryStatus.PENDING)
                .customerName("List Tester " + marker)
                .customerPhoneNumber(phone)
                .customerEmail(unique + "@list.test")
                .transactionId("pay_" + unique)
                .razorpayOrderId("order_" + unique)
                .totalAmount(new BigDecimal(amount))
                .fulfilmentSource(FulfilmentSource.TAKE_FROM_INVENTORY)
                .lineItems(new ArrayList<>())
                .build();
        sale.getLineItems().add(SaleLineItem.builder().sale(sale).item(item).itemName(item.getItemName())
                .size("M").quantity(1).priceEach(new BigDecimal(amount)).totalPrice(new BigDecimal(amount)).build());
        Sale saved = saleService.createSale(sale, admin);
        Thread.sleep(5); // distinct created_at values so "newest first" is deterministic
        return saved;
    }
}
