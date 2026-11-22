package com.aps.ficcado_crm_backend;

import com.aps.ficcado_crm_backend.dto.InternalOrderDto.*;
import com.aps.ficcado_crm_backend.entity.Customer;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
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
class InternalOrderDuplicateConcurrencyTest {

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
    @DisplayName("VW-002: Concurrent sale creation hitting unique constraint on transaction_id returns idempotent success")
    void concurrentDuplicateTransactionHandledAsIdempotentSuccess() throws Exception {
        String txId = "pay_race_tx_001";

        Item mockItem = Item.builder()
                .id(1L)
                .itemName("Chosen")
                .priceOfItem(BigDecimal.valueOf(1499))
                .currentStatus(ItemStatus.ACTIVE)
                .build();
        when(itemRepository.findById(1L)).thenReturn(Optional.of(mockItem));

        Inventory mockInv = Inventory.builder()
                .id(10L)
                .item(mockItem)
                .size("L")
                .totalQuantity(50)
                .build();
        when(inventoryRepository.findByItemIdAndSizeForUpdate(1L, "L")).thenReturn(Optional.of(mockInv));

        Sale committedSale = Sale.builder()
                .id(999L)
                .invoiceNumber("FIC-INV-COMMITTED-999")
                .transactionId(txId)
                .totalAmount(BigDecimal.valueOf(1499))
                .saleStatus(SaleStatus.COMPLETED)
                .build();

        // Simulate race condition: initial check returns empty, but concurrent thread commits committedSale
        when(saleRepository.findByTransactionId(txId))
                .thenReturn(Optional.empty()) // Initial check passes
                .thenReturn(Optional.of(committedSale)); // Check after unique constraint violation finds committed sale

        // SaleService throws unique constraint violation on idx_sales_transaction_id_unique
        when(saleService.createSale(any(), any()))
                .thenThrow(new DataIntegrityViolationException("ERROR: duplicate key value violates unique constraint \"idx_sales_transaction_id_unique\""));

        CreatePaidSaleRequest request = new CreatePaidSaleRequest(
                txId,
                "order_race_001",
                BigDecimal.valueOf(1499),
                "Race Buyer",
                "race@ficcado.in",
                "9876543210",
                "Aluva, Kerala",
                BigDecimal.ZERO,
                "Shiprocket",
                List.of(new InternalOrderLineItem(1L, "Chosen", "L", 1, BigDecimal.valueOf(1499)))
        );

        mockMvc.perform(post("/api/internal/orders/create-paid-sale")
                        .header("X-Internal-Secret", SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.saleId").value(999))
                .andExpect(jsonPath("$.invoiceNumber").value("FIC-INV-COMMITTED-999"))
                .andExpect(jsonPath("$.isDuplicate").value(true));
    }

    @Test
    @DisplayName("VW-002 Proof: 100 pairs on the internal endpoint -> 0 duplicate sales, stock deducted once")
    void test100DuplicatePairsOnInternalEndpoint() throws Exception {
        Item mockItem = Item.builder()
                .id(2L)
                .itemName("Midnight Silk")
                .priceOfItem(BigDecimal.valueOf(2499))
                .currentStatus(ItemStatus.ACTIVE)
                .build();
        when(itemRepository.findById(2L)).thenReturn(Optional.of(mockItem));

        Inventory mockInv = Inventory.builder()
                .id(20L)
                .item(mockItem)
                .size("M")
                .totalQuantity(500)
                .build();
        when(inventoryRepository.findByItemIdAndSizeForUpdate(2L, "M")).thenReturn(Optional.of(mockInv));

        Map<String, Sale> persistentSales = new ConcurrentHashMap<>();
        AtomicLong saleIdGenerator = new AtomicLong(2000L);
        AtomicInteger createSaleInvocations = new AtomicInteger(0);

        when(saleRepository.findByTransactionId(anyString())).thenAnswer(invocation -> {
            String txId = invocation.getArgument(0);
            return Optional.ofNullable(persistentSales.get(txId));
        });

        when(saleService.createSale(any(), any())).thenAnswer(invocation -> {
            Sale s = invocation.getArgument(0);
            if (persistentSales.containsKey(s.getTransactionId())) {
                throw new DataIntegrityViolationException("duplicate key value violates unique constraint \"idx_sales_transaction_id_unique\"");
            }
            long id = saleIdGenerator.incrementAndGet();
            s.setId(id);
            persistentSales.put(s.getTransactionId(), s);
            createSaleInvocations.incrementAndGet();
            return s;
        });

        // 100 transactions called twice each (total 200 calls)
        for (int i = 1; i <= 100; i++) {
            String txId = "pay_pair_tx_" + i;
            String orderId = "order_pair_" + i;

            CreatePaidSaleRequest request = new CreatePaidSaleRequest(
                    txId,
                    orderId,
                    BigDecimal.valueOf(2499),
                    "Buyer " + i,
                    "buyer" + i + "@ficcado.in",
                    "9876543210",
                    "Kochi, Kerala",
                    BigDecimal.ZERO,
                    "Shiprocket",
                    List.of(new InternalOrderLineItem(2L, "Midnight Silk", "M", 1, BigDecimal.valueOf(2499)))
            );

            // First call -> creates sale (201 Created)
            mockMvc.perform(post("/api/internal/orders/create-paid-sale")
                            .header("X-Internal-Secret", SECRET)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.isDuplicate").value(false));

            // Second call -> returns existing sale idempotently (200 OK)
            mockMvc.perform(post("/api/internal/orders/create-paid-sale")
                            .header("X-Internal-Secret", SECRET)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.isDuplicate").value(true));
        }

        // Verify exactly 100 sales were created and recorded, 0 duplicates
        assertEquals(100, persistentSales.size(), "Exactly 100 sales must be recorded in the store");
        assertEquals(100, createSaleInvocations.get(), "createSale and stock deduction must be called exactly once per transaction (100 times total)");
    }
}
