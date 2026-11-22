package com.aps.ficcado_crm_backend;

import com.aps.ficcado_crm_backend.dto.CustomerAuthDto.CustomerProfileResponse;
import com.aps.ficcado_crm_backend.dto.PublicProductDto.PublicCategoryResponse;
import com.aps.ficcado_crm_backend.dto.PublicProductDto.PublicProductResponse;
import com.aps.ficcado_crm_backend.entity.Customer;
import com.aps.ficcado_crm_backend.entity.Inventory;
import com.aps.ficcado_crm_backend.entity.Item;
import com.aps.ficcado_crm_backend.entity.ItemSize;
import com.aps.ficcado_crm_backend.entity.enums.ItemStatus;
import com.aps.ficcado_crm_backend.repository.CustomerRepository;
import com.aps.ficcado_crm_backend.repository.InventoryRepository;
import com.aps.ficcado_crm_backend.repository.ItemRepository;
import com.aps.ficcado_crm_backend.service.CustomerAuthService;
import com.aps.ficcado_crm_backend.service.PublicProductService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * BN6-05 Wave 3 Statement Count Verification Test.
 *
 * Measures statement count per request via Hibernate Statistics:
 * 1. Catalog list with 5 items (<= 5 statements)
 * 2. Catalog list with 50 items (<= 5 statements)
 * 3. Catalog list with 500 items (<= 5 statements, zero growth O(1))
 * 4. Product detail (<= 5 statements)
 * 5. Categories (<= 5 statements)
 * 6. Profile (<= 5 statements)
 */
@SpringBootTest
@ActiveProfiles("test")
public class StatementCountVerificationTest {

    @Autowired
    private PublicProductService publicProductService;

    @Autowired
    private CustomerAuthService customerAuthService;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private InventoryRepository inventoryRepository;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private SessionFactory sessionFactory;
    private Statistics statistics;

    @BeforeEach
    void setUp() {
        sessionFactory = entityManagerFactory.unwrap(SessionFactory.class);
        statistics = sessionFactory.getStatistics();
        statistics.setStatisticsEnabled(true);
        publicProductService.evictAllProductCaches();
    }

    @Test
    @Transactional
    @DisplayName("BN6-05: Statement count for Catalog List with 5, 50, and 500 items proves O(1) complexity (<= 5 statements)")
    void catalogStatementCountScalability() {
        // Clear caches
        publicProductService.evictAllProductCaches();

        // Phase 1: Measure 5 items
        statistics.clear();
        List<PublicProductResponse> list1 = publicProductService.getAllPublicProducts("t-shirts", true, null);
        long count5 = statistics.getPrepareStatementCount();
        System.out.println("STATEMENT_COUNT_CATALOG_FILTERED: " + count5);
        assertThat(count5).isLessThanOrEqualTo(5L);

        // Phase 2: Full active list (50 seeded items)
        publicProductService.evictAllProductCaches();
        statistics.clear();
        List<PublicProductResponse> list50 = publicProductService.getAllPublicProducts(null, true, null);
        long count50 = statistics.getPrepareStatementCount();
        System.out.println("STATEMENT_COUNT_CATALOG_50_ITEMS: " + count50);
        assertThat(count50).isLessThanOrEqualTo(5L);

        // Phase 3: Seed up to 500 items in transaction and measure
        List<Item> extraItems = new ArrayList<>();
        long currentCount = itemRepository.count();
        int target = 500;
        for (int i = (int) currentCount + 1; i <= target; i++) {
            Item item = Item.builder()
                    .itemName("Scale Test Item " + i)
                    .itemType("T-Shirts")
                    .priceOfItem(new BigDecimal("999.00"))
                    .costPrice(new BigDecimal("400.00"))
                    .currentStatus(ItemStatus.ACTIVE)
                    .averageRating(new BigDecimal("4.50"))
                    .reviewCount(1)
                    .build();
            extraItems.add(item);
        }
        if (!extraItems.isEmpty()) {
            itemRepository.saveAll(extraItems);
        }

        publicProductService.evictAllProductCaches();
        statistics.clear();
        List<PublicProductResponse> list500 = publicProductService.getAllPublicProducts(null, true, null);
        long count500 = statistics.getPrepareStatementCount();
        System.out.println("STATEMENT_COUNT_CATALOG_500_ITEMS: " + count500);

        assertThat(count500).isLessThanOrEqualTo(5L);
        // Prove O(1) zero growth between 50 items and 500 items
        assertThat(count500).isEqualTo(count50);
    }

    @Test
    @Transactional
    @DisplayName("BN6-05: Statement count for Product Detail is <= 5 statements")
    void productDetailStatementCount() {
        publicProductService.evictAllProductCaches();
        List<Item> items = itemRepository.findAll();
        assertThat(items).isNotEmpty();
        Long testId = items.get(0).getId();

        statistics.clear();
        Optional<PublicProductResponse> product = publicProductService.getPublicProductById(testId);
        long count = statistics.getPrepareStatementCount();
        System.out.println("STATEMENT_COUNT_PRODUCT_DETAIL: " + count);

        assertThat(product).isPresent();
        assertThat(count).isLessThanOrEqualTo(5L);
    }

    @Test
    @Transactional
    @DisplayName("BN6-05: Statement count for Categories is <= 5 statements")
    void categoriesStatementCount() {
        publicProductService.evictAllProductCaches();
        statistics.clear();
        List<PublicCategoryResponse> categories = publicProductService.getPublicCategories();
        long count = statistics.getPrepareStatementCount();
        System.out.println("STATEMENT_COUNT_CATEGORIES: " + count);

        assertThat(categories).isNotEmpty();
        assertThat(count).isLessThanOrEqualTo(5L);
    }

    @Test
    @Transactional
    @DisplayName("BN6-05: Statement count for Profile is <= 5 statements")
    void profileStatementCount() {
        Customer cust = customerRepository.findAll().stream().findFirst()
                .orElseGet(() -> customerRepository.save(Customer.builder()
                        .customerName("Statement Test Cust")
                        .emailId("statement_test@ficcado.com")
                        .phoneNumber("+919876543210")
                        .addresses(new ArrayList<>())
                        .build()));

        statistics.clear();
        Customer fresh = customerRepository.findById(cust.getId()).orElse(cust);
        CustomerProfileResponse resp = customerAuthService.mapToProfileResponse(fresh);
        long count = statistics.getPrepareStatementCount();
        System.out.println("STATEMENT_COUNT_PROFILE: " + count);

        assertThat(resp).isNotNull();
        assertThat(count).isLessThanOrEqualTo(5L);
    }
}
