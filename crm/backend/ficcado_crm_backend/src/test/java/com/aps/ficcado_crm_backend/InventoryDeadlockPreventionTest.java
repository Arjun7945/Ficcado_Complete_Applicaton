package com.aps.ficcado_crm_backend;

import com.aps.ficcado_crm_backend.dto.InternalOrderDto.*;
import com.aps.ficcado_crm_backend.entity.Inventory;
import com.aps.ficcado_crm_backend.entity.Item;
import com.aps.ficcado_crm_backend.entity.Sale;
import com.aps.ficcado_crm_backend.entity.enums.ItemStatus;
import com.aps.ficcado_crm_backend.entity.enums.SaleStatus;
import com.aps.ficcado_crm_backend.repository.CustomerRepository;
import com.aps.ficcado_crm_backend.repository.InventoryRepository;
import com.aps.ficcado_crm_backend.repository.ItemRepository;
import com.aps.ficcado_crm_backend.repository.SaleRepository;
import com.aps.ficcado_crm_backend.service.SaleService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class InventoryDeadlockPreventionTest {

    private static final String SECRET = "ficcado-internal-service-secret-key-change-in-prod";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private SaleRepository saleRepository;

    @MockBean
    private ItemRepository itemRepository;

    @MockBean
    private InventoryRepository inventoryRepository;

    @MockBean
    private CustomerRepository customerRepository;

    @MockBean
    private SaleService saleService;

    @Test
    @DisplayName("VW-003 Proof: 200 mixed orders with opposite line item order are deterministically sorted to prevent deadlocks")
    void test200OppositeOrderCartsAreDeterministicallySorted() throws Exception {
        Item item2 = Item.builder().id(2L).itemName("Item Two").priceOfItem(BigDecimal.valueOf(1339)).currentStatus(ItemStatus.ACTIVE).build();
        Item item3 = Item.builder().id(3L).itemName("Item Three").priceOfItem(BigDecimal.valueOf(1359)).currentStatus(ItemStatus.ACTIVE).build();

        when(itemRepository.findById(2L)).thenReturn(Optional.of(item2));
        when(itemRepository.findById(3L)).thenReturn(Optional.of(item3));

        Inventory inv2 = Inventory.builder().id(20L).item(item2).size("L").totalQuantity(500).build();
        Inventory inv3 = Inventory.builder().id(30L).item(item3).size("L").totalQuantity(500).build();

        when(inventoryRepository.findByItemIdAndSizeForUpdate(2L, "L")).thenReturn(Optional.of(inv2));
        when(inventoryRepository.findByItemIdAndSizeForUpdate(3L, "L")).thenReturn(Optional.of(inv3));

        AtomicLong saleIdCounter = new AtomicLong(3000L);
        when(saleService.createSale(any(), any())).thenAnswer(inv -> {
            Sale s = inv.getArgument(0);
            s.setId(saleIdCounter.incrementAndGet());
            return s;
        });

        int numOrders = 200;
        List<String> lockSequencesCaptured = new ArrayList<>();

        for (int i = 1; i <= numOrders; i++) {
            boolean isCartA = (i % 2 == 0);
            // Cart A: [Item 2, Item 3]
            // Cart B: [Item 3, Item 2] (Opposite order from client)
            List<InternalOrderLineItem> lineItems = isCartA ? List.of(
                    new InternalOrderLineItem(2L, "Item Two", "L", 1, BigDecimal.valueOf(1339)),
                    new InternalOrderLineItem(3L, "Item Three", "L", 1, BigDecimal.valueOf(1359))
            ) : List.of(
                    new InternalOrderLineItem(3L, "Item Three", "L", 1, BigDecimal.valueOf(1359)),
                    new InternalOrderLineItem(2L, "Item Two", "L", 1, BigDecimal.valueOf(1339))
            );

            CreatePaidSaleRequest request = new CreatePaidSaleRequest(
                    "TX-DL-TEST-" + i,
                    "order_dl_" + i,
                    BigDecimal.valueOf(2698),
                    "Buyer " + i,
                    "buyer" + i + "@ficcado.in",
                    "9876543210",
                    "Kochi",
                    BigDecimal.ZERO,
                    "Shiprocket",
                    lineItems
            );

            mockMvc.perform(post("/api/internal/orders/create-paid-sale")
                            .header("X-Internal-Secret", SECRET)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.success").value(true));
        }

        // Verify that in all 200 orders, SaleService received the sale with line items strictly sorted: Item 2 BEFORE Item 3
        ArgumentCaptor<Sale> saleCaptor = ArgumentCaptor.forClass(Sale.class);
        verify(saleService, times(200)).createSale(saleCaptor.capture(), any());

        List<Sale> capturedSales = saleCaptor.getAllValues();
        assertEquals(200, capturedSales.size());

        for (Sale s : capturedSales) {
            assertEquals(2, s.getLineItems().size(), "Each sale must have 2 line items");
            assertEquals(2L, s.getLineItems().get(0).getItem().getId(), "Item 2 must ALWAYS be locked first");
            assertEquals(3L, s.getLineItems().get(1).getItem().getId(), "Item 3 must ALWAYS be locked second");
        }
    }

    @Test
    @DisplayName("VW-003: Bounded retry (max 3 with jitter) recovers from transient lock deadlock (SQLSTATE 40P01)")
    void boundedRetryRecoversFromDeadlock() throws Exception {
        Item item1 = Item.builder().id(1L).itemName("Item One").priceOfItem(BigDecimal.valueOf(1499)).currentStatus(ItemStatus.ACTIVE).build();
        when(itemRepository.findById(1L)).thenReturn(Optional.of(item1));
        Inventory inv1 = Inventory.builder().id(10L).item(item1).size("M").totalQuantity(50).build();
        when(inventoryRepository.findByItemIdAndSizeForUpdate(1L, "M")).thenReturn(Optional.of(inv1));

        AtomicInteger attemptCounter = new AtomicInteger(0);
        when(saleService.createSale(any(), any())).thenAnswer(inv -> {
            int attempt = attemptCounter.incrementAndGet();
            if (attempt < 3) {
                // Fail on attempt 1 and 2 with deadlock exception (SQLSTATE 40P01)
                throw new CannotAcquireLockException("JDBC exception executing SQL [ERROR: deadlock detected, SQLState: 40P01]");
            }
            Sale s = inv.getArgument(0);
            s.setId(5555L);
            return s;
        });

        CreatePaidSaleRequest request = new CreatePaidSaleRequest(
                "TX-RETRY-DEADLOCK-1",
                "order_retry_1",
                BigDecimal.valueOf(1499),
                "Retry Buyer",
                "retry@ficcado.in",
                "9876543210",
                "Calicut",
                BigDecimal.ZERO,
                "Shiprocket",
                List.of(new InternalOrderLineItem(1L, "Item One", "M", 1, BigDecimal.valueOf(1499)))
        );

        mockMvc.perform(post("/api/internal/orders/create-paid-sale")
                        .header("X-Internal-Secret", SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.saleId").value(5555));

        assertEquals(3, attemptCounter.get(), "createSale should have been retried exactly 3 times before succeeding");
    }
}

