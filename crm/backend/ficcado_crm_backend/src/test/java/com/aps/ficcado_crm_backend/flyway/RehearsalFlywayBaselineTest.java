package com.aps.ficcado_crm_backend.flyway;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class RehearsalFlywayBaselineTest {

    private static final String DB_URL = System.getenv("DB_URL") != null ? System.getenv("DB_URL") : "jdbc:postgresql://localhost:5433/ficcado_crm_rehearsal";
    private static final String DB_USER = System.getenv("DB_USERNAME") != null ? System.getenv("DB_USERNAME") : "postgres";
    private static final String DB_PASS = System.getenv("DB_PASSWORD") != null ? System.getenv("DB_PASSWORD") : "fic_data_aj";

    @Test
    @DisplayName("Build rehearsal DB to Flyway baseline V4 and insert representative rows")
    void buildRehearsalBaselineV1ToV4() throws Exception {
        System.out.println("--- Step 1: Running Flyway migrate to target version 4 ---");
        Flyway flyway = Flyway.configure()
                .dataSource(DB_URL, DB_USER, DB_PASS)
                .locations("classpath:db/migration")
                .placeholders(Map.of(
                        "seed-admin-email", "admin@ficcado.com",
                        "seed-admin-password-hash", "$2a$10$ecOmlKKAMHPmImwe/hl/YuTP4k..3jN2UW4Yp1RRItvHwVcw4odG2"
                ))
                .cleanDisabled(false)
                .target("4")
                .load();

        flyway.clean();
        MigrateResult result = flyway.migrate();
        System.out.println("Flyway migrations executed: " + result.migrationsExecuted);
        System.out.println("Flyway target schema version: " + result.targetSchemaVersion);

        String currentVersion = flyway.info().current() != null ? flyway.info().current().getVersion().getVersion() : result.targetSchemaVersion;
        assertThat(currentVersion).isEqualTo("4");

        System.out.println("--- Step 2: Seeding representative rows (77 customers, 2 items, 1 inventory row) ---");
        try (Connection conn = DriverManager.getConnection(DB_URL, DB_USER, DB_PASS)) {
            conn.setAutoCommit(false);

            // 1. Seed 77 customers
            String insertCustSql = "INSERT INTO customers (id, customer_name, phone_number, email_id, created_at, updated_at) " +
                    "VALUES (?, ?, ?, ?, NOW(), NOW()) ON CONFLICT (id) DO NOTHING";
            try (PreparedStatement ps = conn.prepareStatement(insertCustSql)) {
                for (int i = 1; i <= 77; i++) {
                    ps.setLong(1, i);
                    ps.setString(2, "Customer " + i);
                    ps.setString(3, "98765432" + String.format("%02d", i % 100));
                    ps.setString(4, "customer" + i + "@example.com");
                    ps.addBatch();
                }
                ps.executeBatch();
            }

            // 2. Seed 2 items with Base64 images (as existed prior to V6 image blob normalization)
            String insertItemSql = "INSERT INTO items (id, item_name, item_type, price_of_item, cost_price, current_status, description, created_by_admin_id, created_at, updated_at) " +
                    "VALUES (?, ?, 'T-Shirts', ?, ?, 'ACTIVE', ?, 1, NOW(), NOW()) ON CONFLICT (id) DO NOTHING";
            try (PreparedStatement ps = conn.prepareStatement(insertItemSql)) {
                ps.setLong(1, 1L);
                ps.setString(2, "Ficcado Heritage Black Tee");
                ps.setBigDecimal(3, new java.math.BigDecimal("1499.00"));
                ps.setBigDecimal(4, new java.math.BigDecimal("500.00"));
                ps.setString(5, "240 GSM organic combed cotton classic fit.");
                ps.addBatch();

                ps.setLong(1, 2L);
                ps.setString(2, "Ficcado Oversized Bone White");
                ps.setBigDecimal(3, new java.math.BigDecimal("1699.00"));
                ps.setBigDecimal(4, new java.math.BigDecimal("550.00"));
                ps.setString(5, "Heavyweight boxy cut oversized tee.");
                ps.addBatch();

                ps.executeBatch();
            }

            // 3. Seed 1 inventory row
            String insertInvSql = "INSERT INTO inventory (id, item_id, size, total_quantity, updated_at) " +
                    "VALUES (1, 1, 'M', 25, NOW()) ON CONFLICT (id) DO NOTHING";
            try (Statement stmt = conn.createStatement()) {
                stmt.executeUpdate(insertInvSql);
            }

            // 4. Seed 2 Base64 images into item_images table (V1-V4 structure)
            String sampleBase64 = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(
                    "FiccadoRehearsalImageRawData2026Base64StringForImageBlobMigrationVerification".getBytes());
            String insertImgSql = "INSERT INTO item_images (id, item_id, image_url, thumbnail_url, display_order) " +
                    "VALUES (?, ?, ?, ?, ?) ON CONFLICT (id) DO NOTHING";
            try (PreparedStatement ps = conn.prepareStatement(insertImgSql)) {
                ps.setLong(1, 1L);
                ps.setLong(2, 1L);
                ps.setString(3, sampleBase64);
                ps.setString(4, sampleBase64);
                ps.setInt(5, 1);
                ps.addBatch();

                ps.setLong(1, 2L);
                ps.setLong(2, 2L);
                ps.setString(3, sampleBase64);
                ps.setString(4, sampleBase64);
                ps.setInt(5, 1);
                ps.addBatch();

                ps.executeBatch();
            }

            // Update sequence generators
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("SELECT setval('customers_id_seq', 77, true);");
                stmt.execute("SELECT setval('items_id_seq', 2, true);");
                stmt.execute("SELECT setval('inventory_id_seq', 1, true);");
                stmt.execute("SELECT setval('item_images_id_seq', 2, true);");
            }

            conn.commit();
        }

        // Verify baseline state
        try (Connection conn = DriverManager.getConnection(DB_URL, DB_USER, DB_PASS);
             Statement stmt = conn.createStatement()) {

            ResultSet rsCust = stmt.executeQuery("SELECT count(*) FROM customers");
            rsCust.next();
            int custCount = rsCust.getInt(1);
            System.out.println("Customers seeded count: " + custCount);
            assertThat(custCount).isGreaterThanOrEqualTo(77);

            ResultSet rsItems = stmt.executeQuery("SELECT count(*) FROM items");
            rsItems.next();
            int itemCount = rsItems.getInt(1);
            System.out.println("Items seeded count: " + itemCount);
            assertThat(itemCount).isEqualTo(2);

            ResultSet rsInv = stmt.executeQuery("SELECT count(*) FROM inventory");
            rsInv.next();
            int invCount = rsInv.getInt(1);
            System.out.println("Inventory rows seeded count: " + invCount);
            assertThat(invCount).isEqualTo(1);

            ResultSet rsAdmin = stmt.executeQuery("SELECT count(*) FROM admins");
            rsAdmin.next();
            int adminCount = rsAdmin.getInt(1);
            System.out.println("Admins seeded count: " + adminCount);
            assertThat(adminCount).isEqualTo(1);

            ResultSet rsImages = stmt.executeQuery("SELECT count(*) FROM item_images");
            rsImages.next();
            int imgCount = rsImages.getInt(1);
            System.out.println("Item images seeded count: " + imgCount);
            assertThat(imgCount).isEqualTo(2);

            ResultSet rsFlyway = stmt.executeQuery("SELECT count(*) FROM flyway_schema_history");
            rsFlyway.next();
            int flywayRows = rsFlyway.getInt(1);
            System.out.println("Flyway schema history rows at baseline: " + flywayRows);
            assertThat(flywayRows).isEqualTo(4);
        }

        System.out.println("✓ Rehearsal DB at baseline V4 successfully built and representative rows seeded!");
    }
}
