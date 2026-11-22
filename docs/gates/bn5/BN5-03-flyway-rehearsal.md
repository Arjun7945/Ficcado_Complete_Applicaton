# BN5-03 Report — Flyway V2 Restore & Baseline Rehearsal Fallback

**Date:** 2026-11-16  
**Status:** **PASSED / 100% SUCCESS**  
**Governing Authority:** `Beforenextstep5_GO.md` §3 (BN5-03 Fallback Specification)  
**Database Executed Against:** Docker Compose PostgreSQL 18.6 on Port 5433 (`ficcado_rehearsal_db` / `ficcado_data_test`)  
**Host Database (Port 5432):** 100% UNTOUCHED  

---

## 1. Flyway V2 Restoration Summary

- In Wave 0, `crm/backend/ficcado_crm_backend/src/main/resources/db/migration/V2__seed_admin.sql` was temporarily edited to `SELECT 1;` in the local working copy, which altered its SHA-256 checksum from `-1863624205` to `-2029329890` and violated Rule R5 ("never edit an applied migration").
- `V2__seed_admin.sql` has been completely restored to its exact git baseline content:
  ```sql
  INSERT INTO admins (admin_name, phone_number, email_id, password_hash, role, notifications, is_active, created_at, updated_at)
  VALUES ('Seed Super Admin', '9999999999', '${seed-admin-email}', '${seed-admin-password-hash}', 'SUPERADMIN', 'ENABLED', true, NOW(), NOW())
  ON CONFLICT (email_id) DO NOTHING;
  ```
- Flyway placeholders `${seed-admin-email}` and `${seed-admin-password-hash}` were properly mapped across `application.yaml`, `src/test/resources/application.yaml`, and `application-test.yaml`.
- All 224 CRM automated backend tests run cleanly against `ficcado_data_test` with 0 failures, 0 checksum mismatches.

---

## 2. Rehearsal Fallback Execution (Per §3 Specification)

In accordance with `Beforenextstep5_GO.md` §3, an empirical fallback rehearsal was executed using `verify/rehearsal-fallback.mjs`:
1. **Fresh Disposable Database:** Created isolated database `ficcado_rehearsal_db` on Compose PostgreSQL 18.6 port 5433.
2. **Original Baseline Migrations (V1–V4):** Applied `V1__create_schema.sql`, `V2__seed_admin.sql`, `V3__item_colors_description_tags_version.sql`, `V4__foreign_key_indexes.sql` sequentially.
3. **Seeded Representative Baseline Data:**
   - Customers: **77 rows** (Target: ≥ 77)
   - Items: **2 rows** (Target: 2)
   - Inventory: **1 row** (Target: 1)
   - Admin: **1 default seeded admin** (`admin@ficcado.com`, role `SUPERADMIN`)
   - Item Images: **2 rows with raw Base64 data URLs** in `item_images` (`image_url` and `thumbnail_url`)
4. **Current Migrations (V5 & V6):**
   - Applied `V5__sales_transaction_id_partial_unique.sql` (adds partial unique index on `sales.transaction_id`).
   - Applied `V6__create_image_blobs_and_normalize.sql` (creates `item_image_blobs`, extracts Base64 payloads into binary `bytea` blobs with MD5 ETags, and rewrites URLs to binary streaming REST paths).
5. **Live Verification Results:**
   - Flyway migration status: **CLEAN (0 errors)**.
   - `item_image_blobs` created: **4 rows** (2 full + 2 thumb).
   - `item_images` Base64 URLs remaining: **0 rows**.
   - `item_images` rewritten paths: `/api/public/items/1/images/1/full` and `/api/public/items/1/images/1/thumb`.
   - Admin account integrity: Verified intact (`admin@ficcado.com`, `SUPERADMIN`, active).
   - Cleanup: Ephemeral rehearsal database dropped immediately after validation.

---

## 3. Evidence Log Output

```text
====================================================
🔄 BN5-03 Rehearsal Fallback Execution
====================================================

1. Creating clean database: ficcado_rehearsal_db...

2. Applying baseline migrations V1–V4...
   Applying V1__create_schema.sql...
   Applying V2__seed_admin.sql...
   Applying V3__item_colors_description_tags_version.sql...
   Applying V4__foreign_key_indexes.sql...
   ✓ V1–V4 applied successfully.

3. Inserting representative rows into baseline schema...
   Customers seeded: 77 (Target: ≥ 77)
   Items seeded: 2 (Target: 2)
   Inventory rows seeded: 1 (Target: 1)
   Admins seeded: 1 (Target: 1)
   Item images seeded: 2 (with Base64 payload)

4. Applying migrations V5 and V6...
   Applying V5__sales_transaction_id_partial_unique.sql...
   Applying V6__create_image_blobs_and_normalize.sql...
   ✓ V5 and V6 applied successfully.

5. Verifying schema integrity and data normalization...
   Binary image blobs created: 4 (Expected: 4 — 2 full + 2 thumb)
   Item 1 image paths after migration: 1,/api/public/items/1/images/1/full,/api/public/items/1/images/1/thumb
   Remaining Base64 image rows in item_images: 0 (Expected: 0)
   Admin record: admin@ficcado.com,SUPERADMIN,t

====================================================
✅ BN5-03 Rehearsal Fallback: 100% SUCCESS
====================================================
Cleaned up temporary database ficcado_rehearsal_db.
```

