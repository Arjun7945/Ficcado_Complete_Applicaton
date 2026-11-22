# Design Note: Images and Catalog Caching Architecture (VW-004, VW-024, VW-025, VW-026, VW-023)

**Document:** `docs/design/images-and-caching.md`  
**Date:** 2026-11-09  
**Target Wave:** Wave 3 (Speed)  
**Governing Documents:** `part5.md` Section Wave 3, `approvalOfExecution.md`  
**Decisions Enforced:** Decision Q4 (Images stay stored in the database for now; Cloudflare R2 interface provided for later pluggability without touching frontend API contracts; local-disk storage rejected).  

---

## 1. Executive Summary & Problem Statement

Currently, the Ficcado catalog API endpoints suffer from severe data bloat, excessive latency, lack of caching, and N+1 query overhead:
1. **Base64 Payload Bloat (VW-004):** When images are uploaded or seeded without Cloudflare R2 credentials, raw Base64 data URLs (`data:image/jpeg;base64,...`) are written directly to `item_images.image_url` and `item_images.thumbnail_url`. Because `Item.java` eagerly loads `images`, every request for the public catalog serializes all Base64 strings into the JSON body.
   - **Measured Baseline on Seeded Dataset (50 items):**
     - `GET /api/public/products` (Catalog list): **12.62 MB (13,231,513 bytes)**, **1,215.36 ms** latency!
     - `GET /api/public/products/1` (Product detail): **645.16 KB (660,647 bytes)**, **56.19 ms** latency.
2. **Missing HTTP & CDN Caching (VW-024):** Catalog endpoints return `Cache-Control: no-cache, no-store, max-age=0, must-revalidate` (Spring Security default), preventing browsers and reverse proxies from caching catalog responses. No `ETag` or `If-None-Match` validation exists.
3. **N+1 Database Query Overhead (VW-023):** During catalog list serialization in `PublicProductService.getAllPublicProducts()`, a loop invokes `inventoryRepository.findByItemId(item.getId())` for each item individually, issuing 50+ sequential database round-trips.
4. **Coarse-Grained Cache Eviction (VW-023 / VW-025):** Item updates trigger `@CacheEvict(allEntries = true)`, evicting the entire catalog cache across all categories rather than targeted keys.

---

## 2. Current Flow vs. Proposed Flow

### Current Architecture (Base64 Inlined in JSON)
```
[Browser / Client]
       │
       ▼
GET /api/public/products
       │
       ▼
[Nginx Gateway 8000]
       │
       ▼
[CRM Backend 8081 - PublicProductService]
       │
       ├── ItemRepository.findActiveItemsWithSizes() (Fetches all items + eager ItemImage)
       ├── Loop N items: InventoryRepository.findByItemId(item.getId())  <-- N+1 Queries!
       └── Serializes PublicProductResponse with embedded Base64 strings (12.62 MB JSON!)
       │
       ▼
[Response to Browser]: 12.62 MB JSON body, Cache-Control: no-store
```

### Proposed Architecture (Lightweight DTOs, Binary Endpoints & Conditional 304s)
```
[Browser / Storefront Client]
       │
       ├── 1. GET /api/public/products (If-None-Match: "etag_hash")
       │          │
       │          ▼
       │   [Nginx Gateway 8000] ── (Cached 304 Not Modified if valid)
       │          │ (cache miss / revalidation)
       │          ▼
       │   [CRM Backend 8081 - PublicProductService]
       │          ├── Single Batch Query: items + sizes + inventory availability in 1 query
       │          ├── Returns lightweight DTO: small thumbnail URLs only (e.g. /api/public/items/{id}/thumbnail)
       │          ├── Total JSON size: < 40 KB (99.7% reduction!)
       │          └── Headers: Cache-Control: public, max-age=60, stale-while-revalidate=300, ETag: W/"..."
       │
       └── 2. Browser renders product grid and lazily fetches binary images:
                  GET /api/public/items/{id}/thumbnail
                  GET /api/public/items/{id}/images/{imageId}/full
                  │
                  ▼
           [Binary Streaming Controller - ImageStorageService]
                  ├── Streams raw WebP/JPEG bytes directly from PostgreSQL bytea table
                  └── Headers: Cache-Control: public, max-age=86400, stale-while-revalidate=604800, ETag: W/"..."
```

---

## 3. Storage Interface Design (Pluggable for Cloudflare R2)

Per Owner Decision Q4, images will remain stored in PostgreSQL for now, but encapsulated behind a clean Java interface so Cloudflare R2 (or any object store) can replace it seamlessly in the future without changing public URLs or frontend components.

```java
package com.aps.ficcado_crm_backend.storage;

import java.io.InputStream;
import java.util.Optional;

public interface ImageStorageService {
    
    /**
     * Stores image binary data and returns a persistent storage reference identifier.
     */
    String storeImage(String contextPath, byte[] imageBytes, String contentType);

    /**
     * Retrieves stored image data by identifier.
     */
    Optional<StoredImageData> retrieveImage(String storageKey);

    /**
     * Deletes stored image by identifier.
     */
    void deleteImage(String storageKey);

    record StoredImageData(byte[] data, String contentType, String etag) {}
}
```

### Implementations:
1. **`DatabaseImageStorageService` (Active per Decision Q4):**
   - Stores raw image binary data in a dedicated table `item_image_blobs` in PostgreSQL (`item_image_id`, `blob_data bytea`, `content_type`, `etag`, `created_at`).
   - Keeps the main `item_images` metadata table slim (metadata only: ID, item_id, display_order, caption, width, height, storage_key).
2. **`CloudflareR2ImageStorageService` (Future):**
   - Uses S3Client to stream directly to/from Cloudflare R2 bucket.
   - Activates when `R2_ACCESS_KEY_ID` and `R2_SECRET_ACCESS_KEY` environment variables are supplied, requiring zero changes to controllers or frontend code.

---

## 4. Endpoints & API Contracts

### A. Catalog List Endpoint: `GET /api/public/products`
- **Request Parameters:** `category`, `includeOutOfStock`, `search`
- **Response DTO:** `PublicProductResponse`
  - `img`: URL string pointing to binary endpoint: `/api/public/items/{itemId}/thumbnail`
  - `flatImg`: URL string pointing to secondary image binary endpoint or fallback.
  - `images`: Omitted or contains lightweight URL references `/api/public/items/{itemId}/images/{imageId}/thumb`.
- **Response Headers:**
  - `Cache-Control: public, max-age=60, stale-while-revalidate=300`
  - `ETag: W/"<sha256-hash-of-content>"`
  - `Vary: Accept-Encoding`
- **Conditional Handling:** If client sends `If-None-Match` matching current catalog version, returns **HTTP 304 Not Modified** with empty body.

### B. Product Detail Endpoint: `GET /api/public/products/{id}` & `/api/public/products/by-slug/{slug}`
- **Response DTO:** Full product detail including list of image URLs:
  - `images: ["/api/public/items/{id}/images/1/full", "/api/public/items/{id}/images/2/full"]`
- **Response Headers:**
  - `Cache-Control: public, max-age=60, stale-while-revalidate=300`
  - `ETag: W/"<item-version-hash>"`

### C. Binary Image Streaming Endpoints (Unauthenticated / Public)
1. **`GET /api/public/items/{itemId}/thumbnail`**
   - Streams primary thumbnail (300×300 WebP/JPEG, ~15–25 KB).
   - Headers: `Content-Type: image/webp` (or `image/jpeg`), `Cache-Control: public, max-age=86400, stale-while-revalidate=604800`, `ETag: W/"<blob-etag>"`.
2. **`GET /api/public/items/{itemId}/images/{imageId}/full`**
   - Streams full-resolution display image.
   - Headers: `Cache-Control: public, max-age=86400, stale-while-revalidate=604800`, `ETag: W/"<blob-etag>"`.
3. **`GET /api/public/items/{itemId}/images/{imageId}/thumb`**
   - Streams thumbnail for gallery navigation.

### D. Private Endpoints Remaining `no-store`:
In strict accordance with `part5.md`:
- Cart endpoints (`/api/cart/**`): `Cache-Control: no-store`
- Customer sessions (`/api/customer/auth/**`, `/api/customer/session/**`): `Cache-Control: no-store`
- Customer profile & addresses (`/api/customer/profile/**`): `Cache-Control: no-store`
- Payments & orders (`/api/v1/payments/**`): `Cache-Control: no-store`

---

## 5. Migration Strategy for Existing Rows

### Current Database State:
- 50 rows in `item_images` with ~220 KB Base64 data strings stored in `image_url` and `thumbnail_url`.
- Table `item_images` belongs to the CRM database (`ficcado_data`).

### Migration Plan (Flyway `V6__create_image_blobs_and_normalize.sql`):
1. **Create Blobs Table:**
   ```sql
   CREATE TABLE IF NOT EXISTS item_image_blobs (
       id BIGSERIAL PRIMARY KEY,
       item_image_id BIGINT NOT NULL,
       image_type VARCHAR(20) NOT NULL, -- 'FULL' or 'THUMB'
       content_type VARCHAR(100) NOT NULL DEFAULT 'image/jpeg',
       data_bytes BYTEA NOT NULL,
       etag VARCHAR(64) NOT NULL,
       created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
       CONSTRAINT fk_image_blob_image FOREIGN KEY (item_image_id) REFERENCES item_images(id) ON DELETE CASCADE
   );
   CREATE INDEX IF NOT EXISTS idx_image_blobs_lookup ON item_image_blobs(item_image_id, image_type);
   ```
2. **Migrate Existing Base64 Rows into Binary `BYTEA`:**
   - Execute a data migration step (in Java or SQL) that reads existing Base64 strings, decodes them to binary `byte[]`, inserts into `item_image_blobs`, and updates `image_url` and `thumbnail_url` in `item_images` to relative API paths:
     - `image_url = '/api/public/items/' || item_id || '/images/' || id || '/full'`
     - `thumbnail_url = '/api/public/items/' || item_id || '/images/' || id || '/thumb'`
3. **Rollback Plan:**
   - If needed, the migration can be reversed: `item_image_blobs` dropped, and `image_url` reverted.
   - Zero destructive changes to foreign keys or parent tables.

---

## 6. Performance Benchmarks: Before vs. Projected After

| Metric | Before (Measured Baseline) | Projected After (Wave 3 Target) | Improvement |
| :--- | :--- | :--- | :--- |
| **Catalog List Payload Size** | **12.62 MB (13,231,513 B)** | **< 40 KB (~35,000 B)** | **> 99.7% reduction** |
| **Catalog List Response Latency** | **1,215.36 ms** | **< 35 ms (uncached), < 5 ms (cached)** | **> 97% faster** |
| **Product Detail Payload Size** | **645.16 KB (660,647 B)** | **< 8 KB JSON** | **> 98.7% reduction** |
| **Database Queries per Catalog List** | **51+ queries (N+1)** | **1 single batch query** | **98% query reduction** |
| **Browser / CDN Caching** | `no-store` (0% cache hits) | `public, max-age=60` + ETag (304) | Full HTTP/1.1 304 support |

---

## 7. Sequence of Implementation for Wave 3

In accordance with `part5.md` Section Wave 3:
1. **VW-004:** Bytea vs Base64 payload bloat (DatabaseImageStorageService, binary endpoints).
2. **VW-026:** Thumbnail generation (300×300 WebP/JPEG server-side resizing).
3. **VW-023:** N+1 query elimination (single batch query for item availability) + targeted Redis cache invalidation.
4. **VW-024:** HTTP Cache-Control headers (`public, max-age=60, stale-while-revalidate=300`) + ETag / 304 Not Modified.
5. **VW-025:** Redis catalog caching with fixed TTL.
6. **VW-018:** Static asset caching headers (Nginx configuration: `max-age=86400, stale-while-revalidate=604800` for unversioned assets).
7. **VW-022:** Connection pool sizing (HikariCP pool optimization for high concurrency).
8. **VW-015:** JVM heap & container memory limits.
9. **VW-017:** Nginx Gzip compression tuning.

