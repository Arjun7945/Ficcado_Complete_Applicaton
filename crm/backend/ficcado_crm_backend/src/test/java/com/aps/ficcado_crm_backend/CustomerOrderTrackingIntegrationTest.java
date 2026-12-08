package com.aps.ficcado_crm_backend;

import com.aps.ficcado_crm_backend.entity.Admin;
import com.aps.ficcado_crm_backend.entity.Customer;
import com.aps.ficcado_crm_backend.entity.Item;
import com.aps.ficcado_crm_backend.entity.Inventory;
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
import com.aps.ficcado_crm_backend.repository.CustomerRepository;
import com.aps.ficcado_crm_backend.repository.InventoryRepository;
import com.aps.ficcado_crm_backend.repository.ItemRepository;
import com.aps.ficcado_crm_backend.service.CustomerAuthService;
import com.aps.ficcado_crm_backend.service.SaleService;
import jakarta.servlet.http.Cookie;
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

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Phase 2 W3: a customer tracks their own order, and only their own. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CustomerOrderTrackingIntegrationTest {

    private static final String CUSTOMER_COOKIE = "ficcado_customer_session";
    private static final String ISO_INSTANT = "^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z$";

    @Autowired private MockMvc mockMvc;
    @Autowired private SaleService saleService;
    @Autowired private CustomerAuthService customerAuthService;
    @Autowired private CustomerRepository customerRepository;
    @Autowired private AdminRepository adminRepository;
    @Autowired private ItemRepository itemRepository;
    @Autowired private InventoryRepository inventoryRepository;

    private Admin admin;
    private Item item;

    @BeforeEach
    void setUp() {
        admin = adminRepository.findByEmailId("admin@ficcado.com")
                .orElseGet(() -> adminRepository.save(Admin.builder()
                        .adminName("Test Superadmin").emailId("admin@ficcado.com")
                        .passwordHash("$2a$10$ecOmlKKAMHPmImwe/hl/YuTP4k..3jN2UW4Yp1RRItvHwVcw4odG2")
                        .role(AdminRole.SUPERADMIN).isActive(true).build()));
        item = itemRepository.save(Item.builder()
                .itemName("TRACK-TEE-" + System.nanoTime())
                .priceOfItem(new BigDecimal("400.00"))
                .currentStatus(ItemStatus.ACTIVE)
                .build());
        inventoryRepository.save(Inventory.builder().item(item).size("M").totalQuantity(10).build());
    }

    @Test
    @DisplayName("Phase2-W3: a CRM status change shows on the owner's order with courier, tracking and a status/time timeline")
    void ownerSeesStatusTrackingAndTimeline() throws Exception {
        Sale sale = saveWebsiteSale();
        Cookie owner = cookieFor(sale.getCustomer());

        mockMvc.perform(patch("/api/sales/" + sale.getId() + "/delivery").with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"deliveryStatus":"IN_TRANSIT","courierName":"Delhivery","trackingNumber":"DL123",
                                 "trackingUrl":"https://track.example/DL123","expectedDeliveryDate":"2026-12-12",
                                 "note":"internal: packed by Ravi"}"""))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/sales/" + sale.getId() + "/delivery").with(asAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        // The CRM form always sends every field, pre-filled with the current values.
                        .content("""
                                {"deliveryStatus":"OUT_FOR_DELIVERY","courierName":"Delhivery","trackingNumber":"DL123",
                                 "trackingUrl":"https://track.example/DL123","expectedDeliveryDate":"2026-12-12"}"""))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/customer/orders/" + sale.getId()).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.order.invoiceNumber").value(sale.getInvoiceNumber()))
                .andExpect(jsonPath("$.data.order.deliveryStatus").value("OUT_FOR_DELIVERY"))
                .andExpect(jsonPath("$.data.order.courierPartner").value("Delhivery"))
                .andExpect(jsonPath("$.data.order.trackingNumber").value("DL123"))
                .andExpect(jsonPath("$.data.trackingUrl").value("https://track.example/DL123"))
                .andExpect(jsonPath("$.data.expectedDeliveryDate").value("2026-12-12"))
                // ISO-8601 strings: the storefront parses these with new Date(...).
                .andExpect(jsonPath("$.data.order.createdAt").value(matchesPattern(ISO_INSTANT)))
                .andExpect(jsonPath("$.data.updatedAt").value(matchesPattern(ISO_INSTANT)))
                .andExpect(jsonPath("$.data.timeline", hasSize(2)))
                .andExpect(jsonPath("$.data.timeline[0].status").value("IN_TRANSIT"))
                .andExpect(jsonPath("$.data.timeline[0].changedAt").value(matchesPattern(ISO_INSTANT)))
                .andExpect(jsonPath("$.data.timeline[1].status").value("OUT_FOR_DELIVERY"))
                // Customers see status and time only: never the admin or the internal note.
                .andExpect(content().string(not(containsString("Ravi"))))
                .andExpect(content().string(not(containsString("Test Superadmin"))));

        mockMvc.perform(get("/api/customer/orders").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].trackingNumber").value("DL123"))
                .andExpect(jsonPath("$.data[0].courierPartner").value("Delhivery"));
    }

    @Test
    @DisplayName("Phase2-W3: another customer gets 404 for an order that isn't theirs, and a signed-out caller gets 401")
    void otherCustomerAndAnonymousAreDenied() throws Exception {
        Sale sale = saveWebsiteSale();
        Customer stranger = customerRepository.save(Customer.builder()
                .phoneNumber(randomPhone()).customerName("Someone Else").build());

        mockMvc.perform(get("/api/customer/orders/" + sale.getId()).cookie(cookieFor(stranger)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/customer/orders").cookie(cookieFor(stranger)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));
        mockMvc.perform(get("/api/customer/orders/" + sale.getId()))
                .andExpect(status().isUnauthorized());
    }

    private Cookie cookieFor(Customer customer) {
        return new Cookie(CUSTOMER_COOKIE, customerAuthService.generateCustomerToken(customer));
    }

    private RequestPostProcessor asAdmin() {
        return authentication(new UsernamePasswordAuthenticationToken(admin, null,
                List.of(new SimpleGrantedAuthority("ROLE_SUPERADMIN"))));
    }

    private static String randomPhone() {
        return "9" + ThreadLocalRandom.current().nextLong(100_000_000L, 999_999_999L);
    }

    private Sale saveWebsiteSale() {
        Sale sale = Sale.builder()
                .invoiceNumber("FIC-TRACK-" + System.nanoTime())
                .saleSource(SaleSource.WEBSITE)
                .saleStatus(SaleStatus.NOT_PROVIDED_OR_ORDER_ONLY_PLACED)
                .paymentStatus(PaymentStatus.NOT_PAID)
                .deliveryStatus(DeliveryStatus.PENDING)
                .customerName("Track Tester")
                .customerPhoneNumber(randomPhone())
                .totalAmount(new BigDecimal("400.00"))
                .fulfilmentSource(FulfilmentSource.TAKE_FROM_INVENTORY)
                .lineItems(new ArrayList<>())
                .build();
        sale.getLineItems().add(SaleLineItem.builder().sale(sale).item(item).itemName(item.getItemName())
                .size("M").quantity(1).priceEach(new BigDecimal("400.00")).totalPrice(new BigDecimal("400.00")).build());
        return saleService.createSale(sale, admin);
    }
}
