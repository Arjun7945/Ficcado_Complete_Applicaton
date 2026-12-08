package com.aps.ficcado_crm_backend;

import com.aps.ficcado_crm_backend.entity.Admin;
import com.aps.ficcado_crm_backend.entity.Item;
import com.aps.ficcado_crm_backend.entity.enums.AdminRole;
import com.aps.ficcado_crm_backend.entity.enums.ItemStatus;
import com.aps.ficcado_crm_backend.repository.AdminRepository;
import com.aps.ficcado_crm_backend.dto.PublicProductDto.PublicProductResponse;
import com.aps.ficcado_crm_backend.service.ItemService;
import com.aps.ficcado_crm_backend.service.PublicProductService;
import com.aps.ficcado_crm_backend.service.StorefrontChange;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Phase 2 W2: a committed catalog change asks the storefront to expire exactly the affected tags. */
@SpringBootTest
@ActiveProfiles("test")
class StorefrontRevalidationIntegrationTest {

    private static final String SECRET = "test-revalidate-secret-0123456789abcdef";
    private static final BlockingQueue<String[]> calls = new LinkedBlockingQueue<>();
    private static final HttpServer storefront = startStorefrontStub();

    @Autowired private ItemService itemService;
    @Autowired private PublicProductService publicProductService;
    @Autowired private AdminRepository adminRepository;
    @Autowired private ApplicationEventPublisher events;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private ObjectMapper objectMapper;

    @DynamicPropertySource
    static void storefrontProperties(DynamicPropertyRegistry registry) {
        registry.add("app.storefront.revalidate-url",
                () -> "http://127.0.0.1:" + storefront.getAddress().getPort() + "/api/revalidate");
        registry.add("app.storefront.revalidate-secret", () -> SECRET);
    }

    private static HttpServer startStorefrontStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/revalidate", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                calls.add(new String[] {exchange.getRequestHeaders().getFirst("X-Revalidate-Secret"), body});
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @AfterAll
    static void stopStub() {
        storefront.stop(0);
    }

    @BeforeEach
    void clearCalls() {
        calls.clear();
    }

    @Test
    @DisplayName("Phase2-W2: creating an item tells the storefront, with the secret, to expire listings, categories and the item")
    void itemChangeRevalidatesAfterCommit() throws Exception {
        Item item = createItem("REVAL-TEE-" + System.nanoTime());

        String[] call = calls.poll(5, TimeUnit.SECONDS);
        assertThat(call).as("storefront was called").isNotNull();
        assertThat(call[0]).isEqualTo(SECRET);
        assertThat(tags(call[1])).containsExactly("products", "categories", "product:" + item.getId());
    }

    @Test
    @DisplayName("Phase2-W2: a hidden item leaves listings, search and id/slug lookups, and the storefront is told")
    void hiddenItemLeavesThePublicCatalog() throws Exception {
        String name = "REVAL-HIDE-" + System.nanoTime();
        Item item = createItem(name);
        String slug = PublicProductService.toSlug(name);
        assertThat(publicProductService.getAllPublicProducts(null, true, null)).extracting(PublicProductResponse::id).contains(item.getId());
        assertThat(publicProductService.getAllPublicProducts(null, true, name)).extracting(PublicProductResponse::id).containsExactly(item.getId());
        assertThat(publicProductService.getPublicProductById(item.getId())).isPresent();
        assertThat(publicProductService.getPublicProductBySlug(slug)).isPresent();
        calls.clear();

        itemService.toggleStatus(item.getId(), ItemStatus.INACTIVE, admin());

        assertThat(tags(calls.poll(5, TimeUnit.SECONDS)[1])).containsExactly("products", "categories", "product:" + item.getId());
        assertThat(publicProductService.getAllPublicProducts(null, true, null)).extracting(PublicProductResponse::id).doesNotContain(item.getId());
        assertThat(publicProductService.getAllPublicProducts(null, true, name)).isEmpty();
        assertThat(publicProductService.getPublicProductById(item.getId())).isEmpty();
        assertThat(publicProductService.getPublicProductBySlug(slug)).isEmpty();
    }

    private Item createItem(String name) {
        return itemService.createItem(name, "T-Shirt", new BigDecimal("499.00"),
                new BigDecimal("100.00"), List.of("M"), ItemStatus.ACTIVE, admin());
    }

    private Admin admin() {
        return adminRepository.findByEmailId("admin@ficcado.com")
                .orElseGet(() -> adminRepository.save(Admin.builder()
                        .adminName("Test Superadmin").emailId("admin@ficcado.com")
                        .passwordHash("$2a$10$ecOmlKKAMHPmImwe/hl/YuTP4k..3jN2UW4Yp1RRItvHwVcw4odG2")
                        .role(AdminRole.SUPERADMIN).isActive(true).build()));
    }

    @Test
    @DisplayName("Phase2-W2: a change that rolls back never reaches the storefront")
    void rolledBackChangeIsNotSent() throws Exception {
        transactionTemplate.executeWithoutResult(status -> {
            events.publishEvent(StorefrontChange.item(42L));
            status.setRollbackOnly();
        });
        assertThat(calls.poll(1500, TimeUnit.MILLISECONDS)).isNull();
    }

    private List<String> tags(String body) throws IOException {
        JsonNode node = objectMapper.readTree(body).get("tags");
        List<String> tags = new ArrayList<>();
        node.forEach(t -> tags.add(t.asText()));
        return tags;
    }
}
