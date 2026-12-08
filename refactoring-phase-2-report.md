# FICCADO Refactoring Phase 2: Report

Branch `fic/completeService`. Spec: `refactoringReq/refactoring-phase-2.md`. Plan: `refactoringReq/refactoring-phase-2-plan.md`. Approvals: `refactoringReq/phase-2-go-ahead-prompt.md` (D1–D9).

## Summary

| # | Issue | Status | One-line summary |
|---|-------|--------|------------------|
| C1 | Orders saved and shown completely | Done | Every source writes `sale_source`; paid orders store Razorpay order id, method, paid amount/time, colour; WhatsApp orders are saved in the CRM; placeholders replaced by NULL. |
| C2 | Invoice | Done | The invoice button opened a route that never existed; it now opens the printable page, which shows every key detail and the store's details. |
| C3 | Sales tabs | Done | Website / Admin / WhatsApp / Custom / All tabs with server-side counts. |
| C4 | Edit rights | Done | One source policy in `SaleSource`; customer orders allow delivery-only edits, enforced on the server (403), with a status history. |
| C5 | Columns, filters and search | Done | Server-side filters, search, sort and paging; the payment filter bug (API value vs label) and the UNPAID/NOT_PAID gap are fixed. |
| C6 | Duplicate key | Done | `sno` was `undefined` for every row (backend sends `id`); mapped, no real duplicates. |
| W1 | Dummy cart / wishlist items | Done | Guest bag is reconciled with the catalog and never receives a signed-out customer's items. |
| W2 | CRM changes on the storefront | Done | Tagged catalog cache + after-commit revalidation from the CRM; server reads skip the gateway cache; gateway catalog TTL 10 min → 30 s. |
| W3 | Order tracking | Done | Owner-only order detail API with a status/time timeline; `/account/orders/[id]` page with readable labels. |

Also on this branch: the Razorpay key/config commit the user asked to author themselves (`b01bfb5`) and Phase 1 Issue 2 option A (`18e6da3`, item image URLs and 10 MB uploads).

## Decisions applied

| # | Decision | How it was applied | Commit(s) |
|---|----------|--------------------|-----------|
| D1 | `sale_source` NOT NULL + CHECK + index, Java enum | V8: `sale_source VARCHAR(20) NOT NULL`, `CHECK IN ('ADMIN','WEBSITE','WHATSAPP','CUSTOM')`, `idx_sales_source_created_at`; `SaleSource` enum; remarks prefix removed. | `6be9054`, `42313a1` |
| D2 | WhatsApp orders in the CRM, idempotent `submission_id`, invoice number as reference | `POST /api/internal/orders/whatsapp-orders`, priced by the existing `WebsiteOrderService.calculateQuote`, unique `submission_id`, no stock taken until confirmed (V10 `stock_deducted_at`). The UI stays "temporarily unavailable" until `CRM_BACKEND_URL` / `INTERNAL_API_KEY` are set (user decision). | `35c2420`, `90fe726` |
| D3 | One source → edit policy | `SaleSource(fullEditAllowed, takesStockOnCreation)`; responses carry `fullEditAllowed` so the UI reads the policy. | `35c2420`, `01818fa` |
| D4 | Money NUMERIC(12,2) rupees, paise converted once; TIMESTAMPTZ; constrained payment method; NULL not placeholders | CRM V8 columns; payment V4 `payment_method` (CHECK pattern) + `paid_at TIMESTAMPTZ`; `dto/Paise` replaces five conversions; placeholders removed in CRM and payment service. | `6be9054`, `3a629b5`, `7654d44`, `5c6a29a` |
| D5 | `sale_status_history` + OUT_FOR_DELIVERY + CONFIRMED | V9 table (FK indexed) and delivery-status CHECK; written on every delivery change; customers see status + time only. | `6be9054`, `01818fa`, `bdd62fe` |
| D6 | `STOREFRONT_REVALIDATE_SECRET` ≥ 32 bytes, after commit, async, short timeout, never fails the save, allow-listed tags | `StorefrontRevalidationClient` (`@TransactionalEventListener(AFTER_COMMIT)`, `HttpClient.sendAsync`, 2 s timeout, logs only); `POST /api/revalidate` with constant-time secret check and zod allow-list. Env names added to `.env.example` files with no values. | `850331c`, `f6f1626` |
| D7 | Server catalog reads skip the gateway cache; gateway ~30 s with `proxy_cache_use_stale` | Server fetches use `CRM_BACKEND_URL` directly (gateway only as fallback); `proxy_cache_valid 200 30s`, `proxy_cache_use_stale` kept. Proven by `StorefrontRevalidationIntegrationTest.hiddenItemLeavesThePublicCatalog`. | `f6f1626` |
| D8 | One store-config module | `crm/ficcado_crm_app/lib/storeConfig.ts`: Ficcado Clothing, address/phone/email from the website; GSTIN blank (see questions). | `7e8e9e4` |
| D9 | One commit per issue; migrations in their own commits | Phase 1 committed first; V8/V10/V11 (CRM) and V4 (payment) are separate commits. | all |

### Deviations from the plan (with reasons)

- **C3:** no "Unknown" tab. `sale_source` is NOT NULL (D1) and the stack was recreated empty, so there is nothing unknown to show.
- **C5:** the list proxy is a separate route, `/api/sales/list`, instead of `view=page` on `/api/sales`. The old route has other callers.
- **C1:** the payment service stores Razorpay's raw method name. `PaymentMode.fromRazorpayMethod` in the CRM owns the mapping, so the fact lives in one place.
- **C4:** lifecycle actions ("mark completed") stay allowed for every source. `SaleServiceTest` now asserts IN_TRANSIT instead of DELIVERED, because a PUT no longer sets DELIVERED silently.
- **W2:**
  - There is no `couriers` tag. Couriers are a static list in `website/frontend/src/lib/api/couriers.ts`, not CRM data (see follow-ups).
  - No storefront product page was built, per the W2 instruction. The "deep link" is the anchor `/categories/<slug>#product-<id>`, built from the tagged listing, so a hidden product's anchor goes with it.
- **W2, test config:** the CRM test Hikari pool is capped at 5. The extra test context pushed the suite over Postgres `max_connections` (100): 9 cached contexts × 10 connections, plus the live backend.
- **W3:** customer order DTOs write dates as ISO strings with `@JsonFormat`, instead of fixing `JacksonConfig` globally (see follow-ups).
- **W2/D7:** the nginx write rate limit doesn't cover the storefront's own `/api/orders`, because the storefront isn't behind the gateway. That route keeps its in-app limit.

## CRM

### C1: Orders saved and shown completely

#### Order sources traced

| Source | Code path | Fields written | Gaps found (before) |
|--------|-----------|----------------|---------------------|
| Website (paid) | storefront checkout → payment `create-order` / `verify` / webhook → `FiccadoDataSyncService` → CRM `InternalOrderController` → `WebsiteOrderService` → `SaleService.createSale` | Source WEBSITE, Razorpay order id, method, paid amount/time, courier, line colour, transaction id | No source column (remarks prefix `WEBSITE SALE`); method stored as the literal `ONLINE_RAZORPAY`; no paid time, Razorpay order id or colour. |
| Admin | CRM `sales/new` → `api/sales` POST → `SaleController.create` | Source chosen by the admin (Admin / WhatsApp / Custom) | Placeholders such as `No_Email_Provided` copied onto the customer: the second walk-in sale without an email failed on `idx_customers_email_unique`. |
| WhatsApp | storefront `/api/orders` → `lib/api/whatsappOrders.ts` → `POST /api/internal/orders/whatsapp-orders` | Source WHATSAPP, unpaid, order-only, delivery PENDING, server-priced, `submission_id` | Nothing was saved before: the reference came from an in-memory counter that reset on restart. |
| Custom | Admin "New Sale" with source Custom | Source CUSTOM | The custom flow is "coming soon"; the admin records these orders. |

#### Paid-order fields

| Field | Saved in DB | Shown in CRM | Notes |
|-------|-------------|--------------|-------|
| Razorpay order id | `sales.razorpay_order_id` | Sale detail, invoice, searchable | V8 |
| Payment method | `sales.mode_of_payment` (CHECK) | Sale detail, invoice | Mapped from Razorpay's method; unknown → NULL so a captured payment never fails |
| Paid amount | `sales.paid_amount NUMERIC(12,2)` | Sale detail, invoice (paid / due) | |
| Paid at | `sales.paid_at TIMESTAMPTZ` | Sale detail, invoice (IST) | Set once in the payment service on the first move to PROCESSING |
| Transaction id | `sales.transaction_id` | Sale detail, invoice, searchable | NULL instead of a placeholder |
| Line colour | `sale_line_items.color` | Sale detail, invoice | Sent by checkout |
| Courier, tracking, link, expected date | `sales.courier_name`, `tracking_number`, `tracking_url`, `expected_delivery_date` | Sale detail (DeliveryUpdateForm), customer order page | |

#### Changes made

| File | Change | Reason |
|------|--------|--------|
| `V8__sale_source_payment_and_tracking.sql`, `V9__sale_status_history.sql`, `V10__sale_stock_deducted_at.sql` | New columns, constraints, history table | D1, D2, D4, D5 |
| `SaleMapper`, `SaleService` | NULL end to end; legacy placeholder strings read as "not provided" | Root cause of the failing repeat admin sale |
| `SaleService` (remarks), `WebsiteOrderService` | Removed the remarks source prefix | `sale_source` is the only record |
| `WebsiteOrderService`, `PaymentMode.fromRazorpayMethod` | Store payment fields | C1 completeness |
| `InternalOrderController` → `WebsiteOrderService` (WhatsApp path), storefront `lib/api/whatsappOrders.ts`, `/api/orders` | WhatsApp orders saved in the CRM; `orderGateway.ts` deleted | D2 |
| Payment `dto/Paise`, `PaymentTransaction`, `RazorpayService`, `FiccadoDataSyncService`, `PaymentDto`, `PaymentController`, checkout | Method + paid time + colour in the sync payload; one paise conversion; required customer fields | D4 |
| CRM app `lib/format.ts`, `lib/saleMapper.ts`, sale detail page | Shared `displayText` / `formatISTDateTime`; NULL shown as "—" | One formatter |

#### Existing data problems found (not changed)

The user recreated the stack (`docker compose down -v; up -d`) before C1, so there was no old data to inspect or fix. V8 adds `sale_source NOT NULL` without a default; that works only on an empty `sales` table, which is fine pre-production. A database with real sales would need a backfill.

### C2: Invoice

#### Root cause of 404
The sales list's invoice button opened `/api/invoice/{n}/pdf` (`sales/page.tsx:97`), a route that never existed. Separately, the invoice data route returned 404 for every error, including 401/403/5xx.

#### Changes made
- The button opens the existing printable page `/dashboard/sales/{n}/invoice`.
- The page shows:
  - the sale date (it used to show today), order id and source;
  - one row per line item with size and colour;
  - subtotal, discount, delivery and the stored grand total;
  - paid and amount due;
  - payment status and method, transaction and Razorpay ids;
  - the store details from `lib/storeConfig.ts`.
- The data route returns 404 only for an unknown invoice, and a 401 sends the user to sign in.
- Money uses the shared `formatINR`.

### C3: Sales tabs

#### Source values found and how unknown sources are handled
`ADMIN`, `WEBSITE`, `WHATSAPP` and `CUSTOM` are enforced by the CHECK constraint and the enum. There is no unknown value: the column is NOT NULL, `createSale` fails loudly without a source, and an admin may not create `WEBSITE` or unknown sources (400). Tabs: Website / Admin / WhatsApp / Custom / All. `GET /api/sales/counts` returns the counts with one `GROUP BY`.

### C4: Edit rights

#### Editable fields per source; status list

| Source | Full edit (PUT, add items) | Delivery edit (status, courier, tracking no./link, expected date, note) | Stock taken |
|--------|---------------------------|--------------------------------------------------------------------------|-------------|
| ADMIN | Yes | Yes | On creation |
| WEBSITE | No (403) | Yes | On creation |
| WHATSAPP | No (403) | Yes | When moved out of PENDING (except to CANCELLED) |
| CUSTOM | No (403) | Yes | On creation |

Final delivery status set (V9 CHECK):
- PENDING, CONFIRMED, PACKED_AND_READY_FOR_SHIPMENT, IN_TRANSIT, OUT_FOR_DELIVERY;
- DELIVERED, ORDER_DELIVERED_SUCCESSFULLY;
- ORDER_MISSING, ORDER_FAILED_TO_DELIVER_AND_RETURNING_BACK, SPECIFIC_ITEMS_RETURNING, ALL_ITEMS_RETURNING_BACK;
- FAILED, RETURNED, CANCELLED.

CANCELLED and RETURNED are final: moving out of them returns 422. Unknown statuses return 400. Every change writes `sale_status_history` and `sales_logs`.

### C5: Columns, filters and search

| Element | Tab(s) | Status | Notes |
|---------|--------|--------|-------|
| Source column | All | Fixed | New |
| Delivery column | All | Fixed | New |
| Payment status filter | All | Fixed | Compared API values with labels ("PAID" vs "Paid"); "Not Paid" now matches UNPAID and NOT_PAID |
| Sale status filter | All | Fixed | Server-side |
| Delivery status filter | All | Fixed | New, server-side |
| Date range | All | Fixed | IST day boundaries, server-side |
| Search | All | Fixed | Invoice no., transaction id, Razorpay order id, name, email, phone digits; server-side (it used to search only the loaded rows) |
| Sort | All | Fixed | Date or amount (`idx_sales_total_amount`, V11) |
| Paging | All | Fixed | 25 per page, max 100; tab, filters, sort and page in the URL |
| Search index | All | Not possible | `LIKE '%…%'` can't use a btree index; fine at current volume |

### C6: Duplicate key

#### Why sno repeats
It didn't repeat: it was missing. The backend's `SalesLogResponse` has `id`, not `sno`, and `/api/sales-log` passed it through unmapped, so `key={log.sno}` (`dashboard/page.tsx:385`) was `undefined` for every row. The route now maps `id → sno` like the other list routes.

## Website

### W1: Dummy cart / wishlist items

#### Source of dummy data
- **Stale lines:** `CartContext` loaded the guest bag from localStorage without checking it against the catalog, so deleted or hidden products showed with old names and prices.
- **Leaked customer items:** on the render in which sign-out happens, the persist effect wrote the signed-in customer's items to the guest key.

The fix is `lib/guestCart.ts`: every hydrate records the owner, only a guest's own items are persisted, and the bag is reconciled with `/api/public/products/by-ids`. Also deleted: the unused `lib/api/orders.ts`, which invented a fake order on failure (F14). The wishlist needed no change: it is server-only, and the gateway never caches cart or wishlist routes.

### W2: CRM changes on the storefront

#### Entity-to-page map

| CRM entity / action | Website pages and routes affected | Revalidation tag(s) |
|---------------------|-----------------------------------|---------------------|
| Item create / update / status change / delete (`ItemService`) | `/`, `/categories/[slug]`, `/search`, `/sitemap.xml`, `/llms-full.txt`, `/api/products`, `/api/orders` catalog check; category anchors `#product-<id>` | `products`, `categories`, `product:<id>` |
| Item images upload / delete / reorder (`ItemImageService` → `evictProductCache`) | Same | `products`, `categories`, `product:<id>` |
| Stock (`InventoryService` → `evictProductCache`) | Same (in-stock filter) | `products`, `categories`, `product:<id>` |
| Bulk cache eviction (`evictAllProductCaches`) | Same | `products`, `categories` |
| New review (`ReviewService.submitReview`) | Product rating in listings; per-item review fetch | `products`, `product:<id>`, `reviews:<id>` |
| Categories | Derived from item types, so they change only with items | `categories` (sent with every item change) |
| Couriers | Not CRM data (static list on the website) | none |

`getCategories` and `getItemReviews` are tagged but have no runtime callers today.

#### How revalidation works now
1. **Storefront cache.** Catalog fetches in `lib/api/products.ts` use `cache: 'force-cache'` with `next: { revalidate: 60, tags }`. The tags live in `lib/catalogTags.ts`. On the server they go straight to `CRM_BACKEND_URL`, so the gateway's shared cache is never involved.
2. **CRM publishes an event.** A CRM service publishes `StorefrontChange` inside its transaction. `StorefrontRevalidationClient` handles it only after commit (a rollback sends nothing), asynchronously, with a 2 s timeout, and it only logs failures.
3. **Storefront expires tags.** `POST /api/revalidate`:
   - is rate-limited;
   - returns 503 when no secret of at least 32 bytes is configured;
   - checks the secret in constant time (401 if wrong);
   - accepts only allow-listed tags (`products`, `categories`, `product:<n>`, `reviews:<n>`; 400 otherwise);
   - calls `revalidateTag(tag, { expire: 0 })`, so the very next request is fresh.
4. **Safety nets.** The storefront cache lives at most 60 s, and the gateway `/api/public/` cache (now browser reads only) 30 s with `proxy_cache_use_stale`.

### W3: Order tracking

#### Status label mapping (`website/frontend/src/lib/orderStatus.ts`)

| CRM delivery status | Customer label | Shown as |
|---------------------|----------------|----------|
| PENDING | Order placed | step 1 |
| CONFIRMED | Confirmed | step 2 |
| PACKED_AND_READY_FOR_SHIPMENT | Packed | step 3 |
| IN_TRANSIT | Shipped | step 4 |
| OUT_FOR_DELIVERY | Out for delivery | step 5 |
| DELIVERED, ORDER_DELIVERED_SUCCESSFULLY | Delivered | step 6 (success) |
| CANCELLED | Cancelled | problem |
| FAILED | Delivery failed | problem |
| ORDER_MISSING | Delivery issue, we're looking into it | problem |
| ORDER_FAILED_TO_DELIVER_AND_RETURNING_BACK | Delivery failed, returning to us | problem |
| SPECIFIC_ITEMS_RETURNING | Some items being returned | in progress |
| ALL_ITEMS_RETURNING_BACK | Return in progress | in progress |
| RETURNED | Returned | problem |
| (any future code) | The code as words, e.g. "Held at hub" | in progress |

Payment: PAID → Paid, PARTIALLY_PAID → Partly paid, CREDIT → Payment due, UNPAID / NOT_PAID → Not paid.

#### API: `GET /api/customer/orders/{id}`

| Case | Response |
|------|----------|
| The order belongs to the signed-in customer (`findByIdAndCustomerId`) | 200 |
| Another customer's order, or a missing order | 404 (the two look the same) |
| Signed out | 401 |

The response includes:
- the order summary;
- courier, tracking number, tracking URL and expected date;
- `updatedAt`;
- the timeline: status + time from `sale_status_history`, never the admin or the note.

Root causes fixed on the way:
- **Wrong tracking number.** The list endpoint filled `trackingNumber` with the payment transaction id and `courierPartner` with the literal "Standard Shipping".
- **1970 dates.** Dates went out as epoch seconds or arrays, because `JacksonConfig` replaces Boot's `ObjectMapper`, so the storefront showed January 1970.
- **Green "Not paid".** The account badge coloured NOT_PAID green.
- **Failures looked like "no orders".** A failed orders request showed "No orders placed yet".

WhatsApp orders appear in the profile only when their phone number matches the account, through the existing phone-based customer link.

## Tests added / updated (all issues)

| Suite | Added / updated |
|-------|-----------------|
| CRM backend (JUnit) | `AdminSaleCreationIntegrationTest` (repeat walk-in sale), `WhatsAppOrderIntegrationTest`, `SaleEditPolicyIntegrationTest` (403 per source, history, invalid transitions), `SaleListIntegrationTest` (filters, search, counts, `notPaidFilterCoversBothValues`), `MediaUrlsTest`, `StorefrontRevalidationIntegrationTest` (after-commit call with secret and tags, no call on rollback, hidden item leaves listings/search/id/slug), `CustomerOrderTrackingIntegrationTest` (owner sees status, tracking, ISO dates and timeline without admin/note; other customer 404; signed out 401); `SaleServiceTest` C4 assertion; publisher mocks in `ItemServiceTest`, `ItemValidationAndLockingTest`, `PublicProductServiceTest` |
| Payment (JUnit) | `PaiseTest`, `CrmSyncPayloadTest`, `PaymentControllerTest.missingCustomerPhoneReturns400` |
| CRM app (vitest) | `test/salesList.test.ts`, `test/invoice.test.ts`, `test/saleDisplay.test.ts`, `test/deliveryRoute.test.ts`, `test/salesLogRoute.test.ts` |
| Website unit (`node --test`) | `guest-cart.test.mjs` (9), `revalidation.test.mjs` (4), `order-status.test.mjs` (7) |
| Website e2e (Playwright) | `guest-cart-wishlist.spec.ts` (4), `order-tracking.spec.ts` (2); customer helpers moved unchanged into `tests/e2e/customerAuth.ts` |

## Verification steps and results (automated + manual)

| Suite | Command | Result |
|-------|---------|--------|
| CRM backend | `./mvnw -o -q test` | **264 / 264 pass** (baseline 242) |
| Payment service | `./mvnw -o -q test` | **100 / 100 pass** |
| CRM app | `npx vitest run`, `tsc --noEmit`, `npm run lint:ratchet` | **28 / 28 pass**; typecheck clean; **254 errors vs baseline 259**, so the baseline is lowered to 254 / 29 (`2758b85`) |
| Website unit | `npm test`, `tsc --noEmit`, `eslint .` | **78 / 78 pass** (baseline 56); typecheck and lint clean |
| Website Playwright (live stack, chromium) | `npx playwright test --project=chromium` | 4 pass (both W3 tests, W1 test 1, Phase 1 regression test 7); 1 skipped; **11 fail** (details below) |

Why the Playwright tests fail or skip:
- **10 fail on an empty catalog.** They stop at "catalog needs at least one in-stock product": W1 tests 2–4 and Phase 1 regression tests 1–6 and 8. The local catalog has no products, and these tests need one real in-stock item.
- **1 fails for a reason older than Phase 2:** `checkout-journey.spec.ts`. It seeds the bag under the key `ficcado-bag`, but the cart has read `ficcado-bag-v3` since before Phase 2. It also uses a made-up product and mocks a "Sheets" client that no longer exists. Left unchanged, not skipped.
- **1 skipped:** the Phase 1 admin-cookie root-cause test needs `E2E_ADMIN_EMAIL` / `E2E_ADMIN_PASSWORD`.

Manual and live checks:
- **Revalidation route on the running storefront.** `POST /api/revalidate` returns **503 REVALIDATION_DISABLED** because no secret is set locally, so it fails closed.
- **W3 endpoint on the live backend.** The new endpoint was live after the devtools reload. The W3 Playwright test exercised it in the browser: it returned 404 for an order the fresh customer doesn't own, and the page showed "Order not found".
- **Not done by hand:**
  - viewing a real order's timeline in the browser (no orders exist locally);
  - a live CRM → storefront revalidation round trip (needs the secret set on both sides).

  Both are covered by the integration tests above.

## Schema, config and environment changes

Schema (local development; applied on the fresh stack):
- **CRM V8:** `sales`:
  - `sale_source` (NOT NULL, CHECK, index);
  - `razorpay_order_id`, `paid_amount` NUMERIC(12,2), `paid_at` TIMESTAMPTZ;
  - `courier_name`, `tracking_number`, `tracking_url`, `expected_delivery_date`;
  - `submission_id` (unique when set);
  - CHECK on `mode_of_payment`.

  `sale_line_items.color`.
- **CRM V9:** `sale_status_history` (FK indexed), plus a CHECK on `delivery_status` that adds CONFIRMED, OUT_FOR_DELIVERY and CANCELLED.
- **CRM V10:** `sales.stock_deducted_at`.
- **CRM V11:** `idx_sales_total_amount`.
- **Payment V4:** `payment_method VARCHAR(30) CHECK (~ '^[a-z_]{2,30}$')`, `paid_at TIMESTAMPTZ`.

Config (approved):
- Gateway `/api/public/` cache 10 min → 30 s (D7).
- `spring.servlet.multipart` 10 MB / 12 MB (Phase 1 Issue 2).
- CRM test config: Hikari pool 5.

Environment (names added to the `.env.example` files, no values; the user sets the real values):

| Variable | Where | Purpose |
|----------|-------|---------|
| `STOREFRONT_REVALIDATE_SECRET` | CRM backend + storefront | Shared secret, ≥ 32 random bytes (`openssl rand -base64 48`). Unset → no revalidation call; changes appear within 60 s. |
| `STOREFRONT_REVALIDATE_URL` | CRM backend | e.g. `https://www.ficcado.com/api/revalidate`; required when the secret is set (startup fails otherwise). |
| `CRM_BACKEND_URL` | Storefront (server only) | Now also used for catalog reads that skip the gateway cache; WhatsApp orders. |
| `INTERNAL_API_KEY` | Storefront (server only) | WhatsApp orders (D2). |
| `MEDIA_PUBLIC_BASE_URL` | CRM backend | Public gateway origin for item image URLs; required in production. |

## Risks / follow-ups

1. **`JacksonConfig` replaces Spring Boot's `ObjectMapper`.** As a result, `spring.jackson.serialization.write-dates-as-timestamps: false` never applies, and every CRM endpoint sends `Instant` as epoch seconds and `LocalDate` as `[y,m,d]`. The CRM app compensates (`lib/dateUtils.ts:36`, `lib/saleMapper.ts:18`). The real fix is to customise Boot's mapper (`Jackson2ObjectMapperBuilderCustomizer`) and remove those workarounds in the same change. That needs its own issue; W3 only fixed the customer order DTOs.
2. `checkout-journey.spec.ts` is stale from before Phase 2 (old storage key, fake product, Sheets mock). Rewrite it against the real catalog or delete it, with the team's agreement.
3. Couriers are duplicated between the website (`lib/api/couriers.ts`, static) and the CRM. Make the CRM the owner, then add a `couriers` tag.
4. The payment sync payload sends `customerId` as `0L`. The CRM links customers by phone, but the field is misleading.
5. The payment test database `ficcado_payment_gateway_data_verify` was created by hand. No script creates it for a fresh machine.
6. `referenceId.ts` on the storefront may be unused since D2. Check, then delete.
7. Restart the payment backend so V4 applies to the running service's database.
8. If revalidation calls are lost (storefront down), changes still appear within 60 s, the storefront's cache lifetime. Nothing retries the call.

## Assumptions and questions for the team

- **GSTIN.** The website publishes GSTIN `32CVNPR0498H1Z5`, but the invoice leaves it blank until you confirm it should be printed (D8).
- **WhatsApp ordering.** It stays "temporarily unavailable", by your decision, until `CRM_BACKEND_URL` and `INTERNAL_API_KEY` are set.
- **E2E data.** Add one in-stock product in the CRM to run the 10 catalog-dependent Playwright tests. Set `E2E_ADMIN_EMAIL` / `E2E_ADMIN_PASSWORD` to run the admin-cookie regression test.
- **Revalidation secret.** Set `STOREFRONT_REVALIDATE_SECRET` (the same value on both sides) and `STOREFRONT_REVALIDATE_URL` to turn on instant storefront updates.
- **Uncommitted files.** `website/frontend/src/app/layout.tsx` (someone else's Script change) and `guide.md` are left out of every commit.
