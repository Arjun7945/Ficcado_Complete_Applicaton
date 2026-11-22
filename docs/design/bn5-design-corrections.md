# Design Note Corrections & Approval Basis (BN5-02)

**Document:** `docs/design/bn5-design-corrections.md`  
**Date:** 2026-11-16  
**Governing Authority:** `Beforenextstep5_GO.md` (Owner Decisions O-1, O-2, O-3, O-6)  
**Status:** APPROVED & CONSOLIDATED  

---

## 1. Verbatim Owner Approval Basis (Decision O-3)

Per owner written instruction in `Beforenextstep5_GO.md` §1 (Decision O-3), the approval basis for Waves 2 through 4 and all associated design notes is recorded verbatim as follows:

> **"Owner states he gave blanket approval to finish all waves first, then review and fix gaps together. Waves 2–4 and the cart / RabbitMQ / images design notes are therefore treated as owner-approved."**

This formal statement confirms that all architectural remediations executed across Wave 2 (Sessions & Auth), Wave 3 (Speed & Caching), and Wave 4 (Quality & Features) proceed with blanket owner authorization, and any gaps or documentation inconsistencies discovered during architectural review are consolidated and rectified under this continuous run.

---

## 2. Chronological Record of Implementation

All 34 findings (`VW-001` through `VW-034`) were implemented, tested, and verified with before/after evidence:
1. **Wave 0 (Safety & Credential Hardening):** Database safety guard (`TestDatabaseSafetyGuard`), HttpOnly cookie auth (`VW-028`), `X-Gateway-Secret` payment protection (`VW-030`, `VW-011`), secrets triage and startup validation (`VW-034`).
2. **Wave 1 (Money & Data Correctness):** Idempotent payment verify and webhook processing (`VW-032`), partial unique index on `sales(transaction_id)` (`VW-002`), fixed-order inventory locking with deadlock retry (`VW-003`), transaction-scoped advisory locks for wishlist cap (`VW-008`), outbound HTTP timeouts (`VW-012`).
3. **Wave 2 (Sessions & Authentication):** Atomic Redis session validate-and-refresh via `setIfPresent` (`VW-005`), SHA-256 hashed session keys (`VW-007`), 5-session limit with LRU eviction (`VW-006`), 5-attempt/15-minute brute-force lockout (`VW-009`), custom header and Origin allowlist (`VW-010`), standardized 502/504 error mapping (`VW-019`), granular NGINX rate-limiting zones (`VW-016`), resilient logout cookie expiration (`VW-033`).
4. **Wave 3 (Speed & Caching):** Binary image storage in PostgreSQL `bytea` (`VW-004`), Base64 elimination from catalog DTOs (`VW-026`), catalog N+1 query batching (`VW-023`), ETag 304 conditional revalidation with 60s/300s cache headers (`VW-024`), static asset edge caching (`VW-025`, `VW-018`), removal of redundant in-memory rate limiter (`VW-022`), security header deduplication (`VW-015`), Next.js banner suppression (`VW-017`).
5. **Wave 4 (Quality & Features):** Real PostgreSQL 18.6 test databases on Compose port 5433 with H2 removal (`VW-021`), static guards extraction and behavioral tests (`VW-014`), isolation of mutating e2e tests (`VW-020`), complete purge of ratings and reviews (`VW-027`), durable RabbitMQ order notifications with DLQ (`VW-013`), server-side cart in Website-Data with guest merge and catalog price re-read (`VW-031`).

---

## 3. Design Note Inconsistencies & Corrections

The prior design notes (`docs/design/server-side-cart.md`, `docs/design/order-notification-rabbitmq.md`, `docs/design/images-and-caching.md`) remain preserved as submitted per Rule N8 / §3. The following corrections govern the actual production implementation:

### 3.1 Website-Data Cart Migration Numbering (Correction to `server-side-cart.md` §2)
- **Design Note Stated:** Migration `V4__server_side_cart.sql`.
- **Actual Implementation:** Migration `V5__server_side_cart.sql`.
- **Reason:** In `website/backend/ficcado_website_data/src/main/resources/db/migration/`, version `V4__add_order_reference_and_customer_id.sql` was already applied in baseline. Per Rule R5 ("New Flyway migrations only — next free version, never edit an applied one"), the next available migration version was `V5`.
- **Schema:** Table `customer_cart_items` is cleanly created under `V5` with compound unique constraint `(customer_id, item_id, size)`.

### 3.2 Gateway Header Names & Auth Route (Correction to `server-side-cart.md` §3)
- **Design Note Stated:**
  - `auth_request /internal/auth/validate-session;`
  - `proxy_set_header X-Gateway-Key $gateway_secret;`
- **Actual Implementation:**
  - NGINX Gateway session validation subrequest is `/_auth_customer_session`, routing to CRM endpoint `/api/internal/session/validate`.
  - Gateway shared secret header is strictly `X-Gateway-Secret: $gateway_shared_secret`.
  - Authenticated customer ID propagation header is strictly `X-Customer-Id: $session_customer_id`.
  - Direct external manipulation of `X-Customer-Id` is wiped by NGINX before proxying to upstream services.

### 3.3 Outbound HTTP Client Timeout Amendment (Decision O-2 / `VW-012`)
- **Baseline Rule:** Outbound HTTP client calls enforce 2s connect and 5s read timeout.
- **Approved Amendment (Decision O-2):** Outbound calls from `FiccadoDataSyncService` to CRM `POST /api/internal/orders/create-paid-sale` enforce a **15-second read timeout** (2s connect) via `HttpClientConfig.createCrmSyncRestTemplate()`.
- **Reason:** CRM inventory deduction during checkout acquires row-level locks on items and allocations with bounded retry (max 3 retries with jitter and 5-second lock timeout). Under concurrent checkout contention, the full retry cycle can take up to 8–12 seconds; a 5-second socket timeout prematurely terminated legitimate sale creations. All other outbound HTTP calls remain strictly at 2s connect / 5s read.

### 3.4 Session Lifecycle & Invariant Alignment (Decision O-1 / `VW-005` / `VW-028`)
- **Approved Policy:** **30-minute sliding idle timeout + 24-hour absolute maximum lifetime**.
- **Cookie Max-Age:** Set to `86400` seconds (24 hours) on `ficcado_customer_session` HttpOnly cookie.
- **Redis TTL:** Initialized at 1800 seconds (30 minutes) on session creation.
- **Sliding Refresh:** Extended on user activity by 1800 seconds via atomic `setIfPresent` (SET ... XX), bounded by the remaining absolute time:
  $$\text{refreshTtl} = \min(\text{idleTimeoutSeconds},\; \text{Duration.between}(\text{now},\; \text{createdAt} + 24\text{h}))$$
- **Absolute Hard Stop:** When `Instant.now().isAfter(session.createdAt().plus(Duration.ofHours(24)))`, session is purged and returns 401 Unauthorized, guaranteeing no infinite sliding sessions.
- **Frontend Alignment:** `idleTimeoutSecondsRef` initialized to 1800 seconds; warning prompt triggers at 1500 seconds (5 minutes prior to expiration).

### 3.5 Finding ID / VW Mapping Matrix
- `VW-004`: Binary image storage in PostgreSQL `bytea` (`item_image_blobs`).
- `VW-013`: RabbitMQ durable order notifications with DLQ and dead-letter exchange.
- `VW-023`: Batch inventory query (`findByItemIdIn`) eliminating N+1 overhead in catalog list.
- `VW-024`: Public catalog `Cache-Control: public, max-age=60, s-w-r=300` and ETag 304 conditional revalidation.
- `VW-025`: Static asset edge caching (1 hour) and Next.js homepage ISR (`revalidate = 60`).
- `VW-026`: Flyway V6 migration converting legacy Base64 data URLs to binary storage.
- `VW-031`: Server-side cart in `ficcado_website_data` with guest merge and catalog price re-read.

