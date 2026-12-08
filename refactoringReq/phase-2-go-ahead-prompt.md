Thanks, the plan is approved with the decisions and changes below. Work as a senior engineer would: root cause first, reuse what already exists, keep each change small, and don't add code or abstractions we don't need yet.

## Environment and data

We are not in production, and every row in the databases is test data. So:

- **No backfills.** Wherever the plan says "backfill" or "report existing rows, don't change them", skip it.
- When the schema is ready, **wipe and recreate the local stack**: stop the project's containers, delete only this project's Docker volumes (`docker compose down -v` from the compose file that owns them), and bring it back up so every Flyway migration runs from scratch on empty databases. Don't touch containers or volumes that belong to anything else.
- **Add new Flyway migrations (V8 onwards). Don't edit V1–V7**, even though the data is disposable. Applied migrations stay immutable so checksums and history stay trustworthy for later environments.
- If you need sample data to test with, put it in a dev-only seed (a separate Flyway location or a script that only runs in the dev profile). Never put it in the main migrations.
- Running the backend tests restarts my local CRM backend, and that's fine. You don't need to warn me before each run. If the project already uses Testcontainers, or can use them with what's already installed, run the tests against those.

## Decisions

**D1, order source: approved, with changes.**
- Add `sales.sale_source` as `NOT NULL` with **no default** and a CHECK constraint for `ADMIN`, `WEBSITE`, `WHATSAPP` and `CUSTOM`. Add an index on it. Because the database starts empty, `UNKNOWN` isn't needed: any code path that creates a sale without setting the source should fail at once, not quietly store `UNKNOWN`.
- Use a Java enum mapped with `@Enumerated(EnumType.STRING)`.
- `sale_source` is the **only** place the source is stored. Remove the logic that reads or keeps the `CRM SALE` / `WEBSITE SALE` prefix in `remarks` (`formatSaleRemarksOnCreate`, `preserveSourceMark`, and `.remarks("WEBSITE SALE")`). Remarks go back to being free text.

**D2, WhatsApp orders: option (a), approved, with these conditions.**
- Reuse the `WebsiteOrderService` quote and line-item code. Don't write a second order builder.
- The website creates the idempotency key on the server (`submission_id`), and the unique constraint on it lives in the database, not only in code.
- The reference ID is the invoice number from the database. Delete the in-memory counter in `lib/orderGateway.ts`.
- This endpoint lets the public create database rows. Validate the payload strictly, limit order count and item quantities, and add a rate limit for it at the nginx gateway.
- Don't deduct stock until the admin confirms the order, as you proposed.

**D3, custom orders: approved.** The admin enters them through "New Sale" with source `CUSTOM`. Put the edit rule for each source in **one** policy (for example a map from `SaleSource` to the fields that can be edited), so we can change who may edit custom orders later by editing a single line.

**D4, payment and tracking columns: approved, in the same V8 migration as D1.**
- Money is `NUMERIC(12,2)` in rupees. Convert from Razorpay's paise in exactly one place, at the payment-service boundary.
- Timestamps are `TIMESTAMPTZ`, stored in UTC and shown in IST.
- `payment_method` uses a constrained set of values, not free text.
- **Stop writing placeholder strings.** New writes store `NULL`, not `No_transaction_id_Collected_Yet`, `No_Email_Provided`, `Address_Not_Provided_Yet` and the rest. The display layer, one shared formatter in the CRM app, shows "—". This also fixes F5. Write the failing test for F5 first, as you planned.

**D5, status history: use a new table. Don't reuse `sales_logs`.**
`sales_logs` is an internal audit log made of free text and admin names. W3 shows the timeline to customers, so it needs its own typed table: `sale_status_history` with `id`, `sale_id` (FK, indexed), `from_status`, `to_status`, `changed_by`, `changed_at` and an optional `note`. Expose only the status and time to customers. Keep writing the `sales_logs` audit entry as well. While the schema is open, add the statuses W3 needs that are missing (for example `OUT_FOR_DELIVERY`, and a confirmed state if one doesn't exist), and list the final status set in the report.

**D6, revalidation secret: approved.**
- Call it `STOREFRONT_REVALIDATE_SECRET`: at least 32 random bytes, set on both the website and the CRM backend. Add it to the `.env.example` files with no real value. I'll set the real value myself.
- Fire the call after the transaction commits, asynchronously, with a short timeout. If it fails, log it, and never fail the save.
- Only accept tags from an allow-list, as you planned.

**D7, gateway cache: approved, plus one more fix.**
Revalidation alone isn't enough. When the Next.js server refetches catalog data after a revalidation, it goes through the gateway cache and gets the old data again. So:
- The website's **server-side** catalog fetches must go straight to the backend over the internal Docker network, or through a gateway location that isn't cached. They must not go through the cached `/api/public/` location.
- Keep the gateway cache only for browser requests, with `proxy_cache_valid` at about 30 seconds and `proxy_cache_use_stale` kept.
- Then prove it with the W2 test: a CRM edit shows on the storefront within a few seconds.

**D8, store details for invoices: approved.** Put them in one typed config module in the CRM app:

```
Store legal name:  <<FILL IN>>
Address:           <<FILL IN>>
Phone:             <<FILL IN>>
Email:             <<FILL IN>>
GSTIN:             <<FILL IN, or leave blank if not registered>>
```

If GSTIN is blank, the invoice leaves that line out entirely.

**D9: yes.** Commit the Phase 1 changes first, using the messages from the Phase 1 report. After that, make **one commit per issue** for Phase 2. The V8 migration gets its own commit, ahead of the code that uses it.

**W2 image question: yes.** Implement Phase 1 Issue 2 option A as its own commit, before the W2 work, so W2 test 2 (updating an image) can pass.

## Changes to the plan

1. **C4: add a narrow endpoint. Don't diff whole objects.** Add `PATCH /api/sales/{id}/delivery`, which accepts only the delivery fields (status, courier, tracking number, tracking URL, expected date). It validates the status change, writes `sale_status_history` and `sales_logs`, and works for every source. The existing full `updateSale` (and `addItemsToSale`, and any other mutating endpoint) returns **403** for any sale whose policy (D3) doesn't allow a full edit. For non-admin sales, the UI only calls the delivery endpoint. This is easier to reason about and test than comparing the incoming values against the stored ones.
2. **C3/C5:** your paged endpoint with a JPA `Specification` and a single `GROUP BY` counts query is approved. Make sure the indexes match the filters and the default sort: `created_at`, `sale_source`, and the status columns you filter on.
3. **W1:** removing the F14 fake-order stub is approved. A failed order must show a real error.
4. **W2:** F12 is right that there are no product detail pages. For W2 test 3, check that a deleted or hidden product disappears from listings, search and any modal deep link. Don't build a product page.
5. **W3:** approved as planned, plus the new statuses and history table from D5.

## How to work

- **Before you add a service, helper, DTO, endpoint, hook or util, search the codebase for one that already does the job, and extend it.** If you do create something new, say in the commit why the existing code didn't fit.
- For bugs, write the failing test first, then fix the bug.
- Stay in scope. Don't reformat or rename code you aren't changing for these issues.
- Check the Next.js 16.4.6 docs in `node_modules/next/dist/docs` before writing any caching code, as you planned.
- After each issue, run the affected test suites. Before the final report, run every suite: CRM backend, payment backend, CRM app and website (unit and Playwright). The Phase 1 baseline (CRM 242/242, website unit 56/56) has to stay green, with the new tests added on top.
- When everything is done, write `refactoring-phase-2-report.md` in the format from section 5 of the spec. Add a "Decisions applied" section that lists D1–D9, and anything you did differently from this message, with the reason.

Go ahead and start with D9 (commit Phase 1), then V8 and the fresh stack, then C1.
