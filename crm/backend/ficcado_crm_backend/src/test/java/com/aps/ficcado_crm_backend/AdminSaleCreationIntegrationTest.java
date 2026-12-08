package com.aps.ficcado_crm_backend;

import com.aps.ficcado_crm_backend.dto.SaleDto;
import com.aps.ficcado_crm_backend.entity.Admin;
import com.aps.ficcado_crm_backend.entity.Inventory;
import com.aps.ficcado_crm_backend.entity.Item;
import com.aps.ficcado_crm_backend.entity.Sale;
import com.aps.ficcado_crm_backend.entity.enums.AdminRole;
import com.aps.ficcado_crm_backend.entity.enums.ItemStatus;
import com.aps.ficcado_crm_backend.entity.enums.SaleSource;
import com.aps.ficcado_crm_backend.mapper.SaleMapper;
import com.aps.ficcado_crm_backend.repository.AdminRepository;
import com.aps.ficcado_crm_backend.repository.InventoryRepository;
import com.aps.ficcado_crm_backend.repository.ItemRepository;
import com.aps.ficcado_crm_backend.service.SaleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Admin "New Sale" path against the real database, so unique indexes and CHECK constraints apply. */
@SpringBootTest
@ActiveProfiles("test")
class AdminSaleCreationIntegrationTest {

    @Autowired private SaleService saleService;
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
                .itemName("ADMIN-SALE-TEE-" + System.nanoTime())
                .priceOfItem(new BigDecimal("500.00"))
                .currentStatus(ItemStatus.ACTIVE)
                .build());
        inventoryRepository.save(Inventory.builder().item(item).size("M").totalQuantity(10).build());
    }

    @Test
    @DisplayName("Phase2-F5: two admin sales without a transaction ID are both saved, with NULL instead of placeholders")
    void twoAdminSalesWithoutTransactionId_bothSaved() {
        Sale first = saleService.createSale(SaleMapper.toEntity(requestWithoutOptionalFields(), admin, itemRepository, adminRepository), admin);
        Sale second = saleService.createSale(SaleMapper.toEntity(requestWithoutOptionalFields(), admin, itemRepository, adminRepository), admin);

        assertThat(second.getId()).isNotEqualTo(first.getId());
        assertThat(second.getSaleSource()).isEqualTo(SaleSource.ADMIN);
        assertThat(second.getTransactionId()).isNull();
        assertThat(second.getCustomerEmail()).isNull();
        assertThat(second.getCustomerAddress()).isNull();
        assertThat(second.getReceivedBy()).isNull();
        assertThat(second.getModeOfPayment()).isNull();
    }


    @Test
    @DisplayName("Phase2-C1/D3: an admin records a custom order as CUSTOM, and its colour is kept on the line item")
    void adminCanRecordCustomOrder() {
        Sale sale = saleService.createSale(SaleMapper.toEntity(request("custom", "Maroon"), admin, itemRepository, adminRepository), admin);

        assertThat(sale.getSaleSource()).isEqualTo(SaleSource.CUSTOM);
        assertThat(sale.getLineItems().get(0).getColor()).isEqualTo("Maroon");
    }

    @Test
    @DisplayName("Phase2-C1: an admin cannot create a sale that claims to be a website order")
    void adminCannotCreateWebsiteSale() {
        assertThatThrownBy(() -> SaleMapper.toEntity(request("WEBSITE", null), admin, itemRepository, adminRepository))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SaleMapper.toEntity(request("INSTAGRAM", null), admin, itemRepository, adminRepository))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private SaleDto.SaleRequest requestWithoutOptionalFields() {
        return request(null, null);
    }

    private SaleDto.SaleRequest request(String saleSource, String color) {
        String phone = "9" + ThreadLocalRandom.current().nextLong(100_000_000L, 999_999_999L);
        return new SaleDto.SaleRequest(
                "FIC-TEST-" + System.nanoTime(), "Walk-in Tester", phone,
                null, null,
                "COMPLETED", "PAID", null, null, "DELIVERED",
                false, BigDecimal.ZERO, "TAKE_FROM_INVENTORY", null, null, null,
                BigDecimal.ZERO, new BigDecimal("500.00"), null, null,
                List.of(new SaleDto.LineItemRequest(item.getId(), item.getItemName(), "M", 1,
                        new BigDecimal("500.00"), new BigDecimal("500.00"), color)), saleSource);
    }
}
