# FICCADO Refactoring Phase 2: Implementation Plan

**Date:** 2026-12-08 · **Branch:** `fic/completeService` · **Spec:** `refactoringReq/refactoring-phase-2.md`
**Status:** Draft for review. No code has been changed yet.

---

## 0. What the survey found (before any code change)

The plan below is based on reading the code paths, not assumptions. These findings change the shape of the work, so they come first.

| # | Finding | Evidence | Affects |
|---|---------|----------|---------|
| F1 | **There is no order-source field.** The only "source logic" is a text prefix in `sales.remarks`: `CRM SALE` (admin) or `WEBSITE SALE` (website). There is no WhatsApp or custom-order source anywhere in the CRM. | `SaleService.formatSaleRemarksOnCreate` / `preserveSourceMark` (`SaleService.java:570-615`); `WebsiteOrderService.java` sets `.remarks("WEBSITE SALE")` | C1, C3, C4 |
| F2 | **WhatsApp orders are never saved.** The website's `/api/orders` builds a WhatsApp message and a reference ID from an **in-memory counter** (`lib/orderGateway.ts`), then returns. Nothing reaches the CRM database; the counter resets on every restart (reference IDs can repeat). | `website/frontend/src/app/api/orders/route.ts:236`, `lib/orderGateway.ts:72-110` | C1, C3 |
| F3 | **Custom orders don't exist yet.** `/custom-tshirt` is a "coming soon" page with a WhatsApp button. | `website/frontend/src/app/custom-tshirt/page.tsx` | C1, C3 |
| F4 | Website paid flow is solid: Razorpay signature verified server-side, idempotent on `transaction_id` (unique index V5 + `findByTransactionId`), outbox + reconciliation scheduler, server-side quote and amount check. | `PaymentController.verifyPayment`, `RazorpayWebhookController`, `WebsiteOrderService.createPaidWebsiteSale` | C1 |
| F5 | **Suspected P0 bug:** admin sales without a transaction ID get the placeholder `No_transaction_id_Collected_Yet` (`SaleService.java:149`, CRM `api/sales/route.ts`). The V5 unique index only excludes `NULL`, so the **second** such sale should fail with a unique violation ("Couldn't create sale record"). Local DB has only 1 sale, so it is unconfirmed; I will prove it with a test first. | `V5__sales_transaction_id_partial_unique.sql`, `Sale.java:68` | C1 |
| F6 | Paid-order fields **not stored on the sale**: Razorpay order ID, payment method (stored as literal `ONLINE_RAZORPAY`), payment date/time, line-item colour, courier name, tracking number, expected delivery date. Razorpay IDs/times live only in the payment service DB. | `Sale.java`, `SaleLineItem` (size only), `PaymentTransaction.java` | C1, C2, C4, W3 |
| F7 | **C2 root cause:** the sales list's invoice button opens `/api/invoice/{n}/pdf`, a route that **does not exist** (only `/api/invoice/[invoiceNumber]` exists). The printable page `/dashboard/sales/[id]/invoice` exists but is never linked, shows today's date instead of the sale date, collapses all items into one row, and has no store details. | `sales/page.tsx:97`, `app/api/invoice/[invoiceNumber]/route.ts` | C2 |
| F8 | Sales list loads **every sale** (`GET /api/sales` → `saleService.getAll()`), plus all items/inventory/warehouse, then filters in the browser. Backend search covers invoice/name/phone only. | `crm/ficcado_crm_app/app/api/sales/route.ts`, `SaleController.getAll` | C3, C5 |
| F9 | `updateSale` accepts every field from any caller with ADMIN role; nothing checks the source. | `SaleService.updateSale` (`:189-280`) | C4 |
| F10 | **C6 root cause:** the backend's `SalesLogResponse` has `id`, not `sno`. `/api/sales-log` passes it through unmapped, so `log.sno` is `undefined` for **every** row (all keys = `undefined`). Not a data duplicate. | `LogsDto.java:22`, `app/api/sales-log/route.ts`, `dashboard/page.tsx:43,385` | C6 |
| F11 | **W2 main cause:** the gateway caches `/api/public/*` (catalog) for **10 minutes** and ignores the backend's `Cache-Control` (`proxy_cache_valid 200 10m; proxy_ignore_headers …`). On top of that, home/category/search pages use ISR `revalidate = 60` and `/api/products` sends `s-maxage=60`. Nothing tells the website about CRM writes. | `infra/gateway/nginx.conf.template:589-610`, `app/page.tsx`, `categories/[slug]/page.tsx`, `search/page.tsx` | W2 |
| F12 | There are no product detail **pages** in the storefront (products render in listings/modals), so "product page returns 404" needs confirming against the actual UI. | `find app -path '*product*'` → only `api/products` | W2 |
| F13 | Customer orders API has a list endpoint only, no single-order endpoint. Orders are linked to customers by **phone upsert** in `SaleService.createSale`. No status-history table, but `sales_logs` already records operations per invoice with admin name and time. | `CustomerOrderController.java`, `SaleService.java:122-131`, `V1` `sales_logs` | W3, C4 |
| F14 | `lib/api/orders.ts` `createOrder()` returns a **fake stub order** (`FIC-…`, total 0, hard-coded WhatsApp number) if the API call fails. Not cart/wishlist, but it is dummy data at runtime. | `website/frontend/src/lib/api/orders.ts:55-68` | W1 (adjacent) |

---

## 1. Decisions needed before building

These are approval items under the spec's rule 4 (schema, env, config). The plan assumes the **recommended** option; each alternative is noted.

| # | Decision | Recommended | Alternative |
|---|----------|-------------|-------------|
| D1 | **How to store the order source** | New column `sales.sale_source` (`ADMIN`/`WEBSITE`/`WHATSAPP`/`CUSTOM`/`UNKNOWN`) + index, Flyway `V8`. Backfill: `WEBSITE SALE…` → `WEBSITE`, `CRM SALE…` → `ADMIN`, everything else → `UNKNOWN` (reported, not guessed). Keep the remarks prefix as-is. | Derive source from the remarks prefix at query time (no schema change, but `LIKE` queries, fragile, can't express WhatsApp/custom). |
| D2 | **How WhatsApp orders reach the CRM** | (a) The website's `/api/orders` creates a CRM sale through a new internal endpoint (same `X-Internal-Secret` pattern as website orders): source `WHATSAPP`, sale status `NOT_PROVIDED_OR_ORDER_ONLY_PLACED`, payment `NOT_PAID`, delivery `PENDING`, server-computed amounts, idempotent on `submission_id`. Stock is **not** deducted until the admin confirms. Replaces the in-memory reference counter. | (b) No automation: admin records WhatsApp orders manually via "New Sale" and picks source = WhatsApp. Simpler, but then C4's "status-only edit for WhatsApp" conflicts with the admin having typed the data. |
| D3 | **Custom orders** (feature is "coming soon") | Admin records them via "New Sale" with source = Custom. C4 rule: customer-supplied fields locked after creation; status editable. | Defer the Custom tab until the custom-order flow exists (tab shows 0). |
| D4 | **New sale columns for paid-order completeness and tracking** (one migration with D1) | `sales`: `razorpay_order_id`, `payment_method` (UPI/card/netbanking from Razorpay), `paid_amount`, `paid_at`, `courier_name`, `tracking_number`, `tracking_url`, `expected_delivery_date`. `sale_line_items`: `color`. Existing rows left `NULL` (shown as "—"). | Fetch payment details from the payment service at read time (no CRM schema change, but a cross-service call per invoice and nothing for courier/tracking). |
| D5 | **Status history for the W3 timeline** | Reuse `sales_logs` (already stores invoice, operation, admin name, time). Write a structured `DELIVERY_STATUS_CHANGED` entry on each change. No schema change. | New `sale_status_history` table. |
| D6 | **Cross-app revalidation** | New website route `POST /api/revalidate` protected by a new shared secret `STOREFRONT_REVALIDATE_SECRET` (website + CRM backend env). CRM backend calls it **after commit** for item / category / image / stock / courier writes. Failures are logged, never fail the CRM save. | Shorter TTLs only (no push). Simpler, but changes take up to a minute+ to show. |
| D7 | **Gateway catalog cache** (10 min, ignores Cache-Control) | Lower `proxy_cache_valid` for `/api/public/` to ~30 s and keep `proxy_cache_use_stale`, so worst case is ~30 s even if a revalidation call is missed. | Add an nginx purge endpoint (needs the `ngx_cache_purge` module) or remove the catalog cache. |
| D8 | **Invoice store details** | Values for store legal name, address, phone, email and GSTIN (if any). I'll put them in one config file in the CRM app (not env). Please provide the text. | Leave GSTIN out until the business has one. |
| D9 | **Phase 1 changes** are still uncommitted on this branch | Commit Phase 1 first (suggested messages are in the Phase 1 report), then do Phase 2 as one commit per issue. | Keep everything uncommitted as in Phase 1. |

---

## 2. Work plan per issue

Order follows the spec: C1 → C2 → C3 → C4 → C5 (C6 anytime) → W1 → W2 → W3.

### C1: Orders saved and shown completely (P0)

**Investigate (read-only, documented in report)**
- Trace each source with file:line: website paid (`checkout` → payment service `create-order`/`verify`/webhook → `FiccadoDataSyncService` → `InternalOrderController` → `WebsiteOrderService` → `SaleService.createSale`); admin (`sales/new/page.tsx` → CRM `api/sales` POST → `SaleController.create`); WhatsApp (`/api/orders`, F2); custom (F3).
- Check the payment-failure path (`payment.failed` webhook → status), browser-closed-after-payment (webhook + reconciliation scheduler), sync failure (outbox), amount units (BigDecimal rupees in CRM vs paise in Razorpay; confirm conversion in `RazorpayService`).
- Read-only check of recent orders across `ficcado_data` and `ficcado_payment_gateway_data` for missing fields / sync status ≠ `SYNCED`.

**Fix**
1. Write a failing test for F5 (two admin sales without transaction ID), then fix: store `NULL` instead of the placeholder for "no transaction ID" on **new** sales and display "—". Existing placeholder rows are reported, not changed.
2. After D1/D4 approval: migration `V8__sale_source_and_payment_fields.sql`; set `saleSource` in the one place each path creates a sale (`WebsiteOrderService`, `SaleController.create`, new WhatsApp endpoint per D2). Add `saleSource` to `SaleDto`/`SaleMapper`.
3. Pass `razorpayOrderId`, payment method, paid amount and `paid_at` from the payment service sync payload (`FiccadoDataSyncService.executeSyncSale` already sends `razorpayOrderId`; `CreatePaidSaleRequest` already has the field) and save them. Store line-item colour.
4. Show new fields in the sale detail page (`sales/[id]/page.tsx`) with labels, INR formatting and IST dates (`lib/dateUtils.ts`).
5. D2 (a): internal endpoint `POST /api/internal/orders/whatsapp-orders` reusing the `WebsiteOrderService` quote/line-item code (no parallel builder); website `/api/orders` calls it through the gateway; invoice number becomes the reference ID.

**Tests**: JUnit for each spec test 1–6 (paid website order fields; duplicate verify/webhook → one sale; failed payment never PAID; admin sale source; WhatsApp/custom source; tampered total rejected by `AMOUNT_MISMATCH`). Existing `InternalOrderControllerTest`, `InternalOrderDuplicateConcurrencyTest`, payment tests must stay green.

### C2: Invoice (P0)

- Root cause = F7. Fix the button to open the existing printable page `/dashboard/sales/{invoiceNumber}/invoice` (the route is under `/dashboard`, so `proxy.ts` already redirects logged-out users to `/login`; the data route `/api/invoice/[invoiceNumber]` is protected by the backend cookie check, which I'll confirm returns 401 → access denied, not 404).
- Rebuild the invoice body: store block (D8), invoice no. + **sale** date, order ID, transaction ID, Razorpay order ref, customer name/phone/email/address, one row per line item (product, size/colour, qty, unit price, line total), subtotal, discount, delivery, grand total, paid amount, amount due, payment method/status. A small `fmt()` helper turns `null`/`undefined`/placeholders (`No_Email_Provided`, `Address_Not_Provided_Yet`, …) into "—".
- The data route maps 404 → "Invoice not found" and other errors → their real status (today every error becomes 404).
- Tests (vitest + one Playwright): one invoice per source returns 200 with required fields; no-discount/no-shipping shows no `NaN`; unknown invoice → "not found"; logged-out → redirect to login.

### C3: Five sales tabs (P1)

- Backend: new paged endpoint `GET /api/sales/page?source=&q=&paymentStatus=&saleStatus=&deliveryStatus=&from=&to=&page=&size=&sort=` using a JPA `Specification`, returning `Page` (content + total). Plus `GET /api/sales/counts?…filters` → `{ALL, ADMIN, WEBSITE, WHATSAPP, CUSTOM, UNKNOWN}` in one `GROUP BY` query. The existing `GET /api/sales` stays unchanged for other callers (dashboard etc.).
- CRM route `api/sales` gains a `view=page` mode that proxies these; the heavy inventory/warehouse fetch stays only where the "New Sale" modal needs it.
- UI: tabs Website / Admin / WhatsApp / Custom / All, count badges, `?source=` in the URL (`useSearchParams` + `router.replace`), default tab **All**, sort **newest first**, pagination 25/page. "Source" column on All; `UNKNOWN` shown with a grey "Unknown" badge.
- Tests: one order per source appears only in its tab + All; counts match DB; refresh keeps tab; pagination per tab.

### C4: Edit rights by source (P1)

- Server (`SaleService.updateSale`, `addItemsToSale`, and any other mutating endpoint): if `saleSource != ADMIN`, compare incoming vs stored values and reject any change outside the delivery section with a new `SaleFieldLockedException` → **403** `"Only delivery status can be changed for website sales"`. Allowed fields: `deliveryStatus`, `courierName`, `trackingNumber`, `trackingUrl`, `expectedDeliveryDate` (D4), plus remarks (append-only, keeps source mark). Comparing values (not "field present") keeps the existing UI, which sends the whole object, working.
- Status transitions: validate against the `DeliveryStatus` enum (list in report) and reject unknown values instead of the current fuzzy `fromString` fallback **only on this endpoint**.
- Each delivery-status change writes a `sales_logs` entry (D5) with admin, old → new, time.
- UI (`sales/[id]/page.tsx`): non-admin sales render customer/items/payment as read-only fields with a note; the delivery section stays editable.
- Tests: spec 1–4, including a direct API call changing amount on a website sale → 403 and DB unchanged.

### C5: Columns, filters, search (P1)

- Search (server, all pages): invoice no., transaction ID, Razorpay order ID, customer name, phone, email; trimmed, case-insensitive (`lower(...) like lower(:q)`); phone matched on digits.
- Filters: source (tab), payment status, sale status, delivery status, date range (IST day boundaries → UTC). All combine with the tab and can be cleared. Fix the existing bug where the payment filter compares raw enum values against display labels if it does.
- Sorting: created date, total amount (numeric, server-side).
- Every column audited for `undefined`/`NaN`/placeholder strings; "No sales found" empty state.
- Report table: every column/filter/search field → OK / Fixed / Not possible. Each fix gets a vitest or JUnit case.

### C6: Duplicate key (P2)

- Root cause = F10. Map `id` → `sno` in `app/api/sales-log/route.ts` (matches the convention of every other CRM route: `sno: String(x.id)`), so both the dashboard and `sales-log` page get a real unique key. Not the array index.
- Verify the warning is gone in the browser console; report that there are no duplicate rows.

### W1: No dummy cart/wishlist for guests (P0)

- Search runtime code for mock/seed/initial arrays used by cart/wishlist (first pass found none in the contexts; F14 is the only runtime stub found so far).
- Reproduce in a fresh Playwright profile: guest cart/wishlist empty; check `ficcado-bag-v3`, legacy keys migrated in `CartContext` (`:195-200`), `ficcado_pending_wishlist` (sessionStorage), and what logout does to localStorage (the logout effect re-reads localStorage, so a user's items written there before login could reappear for the next guest).
- Check server responses for shared caching: `/api/cart` and `/api/wishlist` go through the gateway; confirm they are not under the cached `/api/public/` location and send `no-store`.
- Fix only what is found; remove the F14 stub so a failed order shows an error instead of a fake order (I'll confirm the stub isn't relied on by tests first).
- Tests: Playwright spec 1–4 (fresh guest empty; only own items; logout leaves nothing; merge on login adds no extras).

### W2: CRM changes on the storefront (P0)

- Confirm data source: CRM and website both read the CRM backend DB (`ficcado_data`) — website via gateway `/api/public/items`. Report only, no secrets.
- **Read the Next.js 16.4.6 docs in `node_modules/next/dist/docs`** for the installed caching model (whether `cacheComponents` is on; `fetch` `next.tags` vs `'use cache'` + `cacheTag`; `revalidateTag` signature) before writing code.
- Tag catalog fetches in `lib/api/products.ts`/`couriers.ts`: `products`, `product:<id>`, `categories`, `couriers`, `reviews:<itemId>`. Keep ISR as the safety net.
- Add `POST /api/revalidate` (D6): constant-time secret check, zod-validated `{tags: string[]}` limited to known tag patterns, returns 401 on bad secret.
- CRM backend: a small `StorefrontRevalidationClient` fired from `@TransactionalEventListener(AFTER_COMMIT)` on item create/update/delete, image upload/delete, inventory changes (stock), category and courier changes. Async, 2 s timeout, logs failures, never throws into the save.
- D7 gateway TTL change.
- Expected delay after the change: **~1–2 s** (revalidation call + next request), worst case ~30 s if the call is lost.
- Image display depends on Phase 1 Issue 2 (relative media URLs); linked in the report, not repeated. **Q:** should Phase 1 Issue 2 option A be implemented as part of W2? Without it, "update image" (W2 test 2) can't pass.
- Tests: create/update/hide product appears/disappears; one other entity (courier rates or categories); wrong secret → 401. Entity-to-page map in the report.

### W3: Order tracking in the profile (P1)

- Backend: `GET /api/customer/orders/{id}` scoped by `customer.getId()` (query `findByIdAndCustomerId`), 404 for someone else's order. Response adds delivery status, courier/tracking (D4), `updatedAt`, and the status timeline from `sales_logs` (D5).
- Website: one mapping module `src/lib/orderStatus.ts` (internal `DeliveryStatus`/`SaleStatus` → Order placed / Confirmed / Packed / Shipped / Out for delivery / Delivered / Cancelled / Returned). Note: the CRM has no "Out for delivery" or "Confirmed" status today; I'll map what exists and list the gap.
- Order detail view in `app/account` (status, timeline, courier + tracking link). All calls `cache: 'no-store'`; gateway already sends `no-store` on customer routes.
- WhatsApp orders appear in the profile only if their phone matches the account (existing phone-based customer linking); stated in the report.
- Tests: CRM status change → visible after refresh; label mapping unit test; customer A → B's order denied; logged-out → sign-in.

---

## 3. Testing and verification

| Layer | Tool | Note |
|-------|------|------|
| CRM backend | JUnit (`./mvnw test`) | **Running `mvnw` hot-reloads your live CRM backend (devtools).** I'll tell you before each run. |
| Payment backend | JUnit | Only if C1 touches the sync payload. |
| CRM app | vitest | Mappers, invoice formatter, tabs URL state. |
| Website | vitest + Playwright (local stack) | W1/W2/W3 end-to-end. |
| Manual | Your browser | Invoice print, tabs, edit lock, storefront refresh. |

Every existing suite must stay green (Phase 1 baseline: CRM 242/242, website unit 56/56).

## 4. Deliverables

- Code changes, one commit per issue (if D9 = commit), messages like `fix(crm-invoice): open existing invoice page instead of missing /pdf route (Phase2-C2)`.
- `refactoring-phase-2-report.md` at the repo root in the spec's §5 format.
- No env, gateway, schema or data change is applied until you approve D1–D7.

## 5. Rough effort

| Item | Estimate |
|------|----------|
| C1 (incl. migration, WhatsApp persistence) | 1.5–2 days |
| C2 | 0.5 day |
| C3 + C5 (shared paged/filter endpoint) | 1.5 days |
| C4 | 1 day |
| C6 | < 1 hour |
| W1 | 0.5 day |
| W2 (+ Phase 1 image fix if included) | 1–1.5 days |
| W3 | 1 day |
