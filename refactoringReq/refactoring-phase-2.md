# FICCADO Refactoring: Phase 2

**Scope:** FICCADO CRM and FICCADO website (storefront), both Next.js 16
**Status:** Must be completed before production release
**Audience:** The coding agent working on the FICCADO codebase
**Depends on:** Phase 1 (session fix and CRM image root-cause report). Read `refactoring-phase-1-report.md` first if it exists, because Phase 1 Issue 2 (images) overlaps with Issue W2 below.

---

## 1. Purpose

Phase 2 makes the CRM's sales area reliable and easy to manage, and makes sure the website always shows correct, live data coming from the CRM.

Phase 2 covers nine items across the two apps:

| # | App | Issue | Type | Priority |
|---|-----|-------|------|----------|
| C1 | CRM | New orders and paid orders are not guaranteed to be saved and shown completely | **Verify + Fix + Test** | P0 |
| C2 | CRM | Invoice returns 404 and is missing key details | **Investigate + Fix + Test** | P0 |
| C3 | CRM | Sales must be split into five tabs by source | **Build + Test** | P1 |
| C4 | CRM | Edit rights depend on sale source (full edit for admin sales only) | **Build + Test** | P1 |
| C5 | CRM | Sales columns, filters and search must all be verified | **Verify + Fix + Test** | P1 |
| C6 | CRM | Duplicate React `key` warning in `DashboardPage` | **Fix** | P2 |
| W1 | Website | Guests must never see dummy cart or wishlist items | **Investigate + Fix + Test** | P0 |
| W2 | Website | CRM create / update / delete changes do not show on the storefront | **Investigate + Fix + Test** | P0 |
| W3 | Website | Customers must be able to track their order status in their profile | **Build + Test** | P1 |

### Recommended order of work

1. **C1** first. Everything else (tabs, invoices, tracking) relies on orders being saved correctly.
2. **C2** (invoice), then **C3** (tabs), then **C4** (edit rights), then **C5** (columns, filters, search). C6 can be done at any time; it is small.
3. **W1**, then **W2**, then **W3**. W3 depends on status changes from the CRM reaching the website, which overlaps with W2.

---

## 2. Rules of engagement

1. **Stay in scope.** Only change code needed for the issues in this brief. Do not refactor, reformat, rename or "clean up" unrelated code.
2. **Find the root cause first.** For every bug, explain *why* it happens before changing anything. Do not hide errors, silence warnings, or patch symptoms (for example, using the array index as a React key or disabling caching everywhere).
3. **Reuse what exists.** The owner says the order-source logic (website / admin / WhatsApp / custom order) and the order-saving logic already exist. Find and reuse them. Do not build a second, parallel version.
4. **Ask before risky changes.** Stop and ask before changing any of the following:
   - Environment variables, secrets or `.env` files (including adding a new revalidation secret)
   - Production or staging configuration (domains, CORS, hosting, CDN, cron)
   - Database schema or migrations, and any data backfill or bulk update on existing records
   - Payment gateway settings or webhooks
   - Dependency upgrades or new packages
5. **Enforce rules on the server.** Anything that restricts what a user can do (edit rights in C4, seeing only your own orders in W3) must be checked in the API / server action, not only hidden in the UI.
6. **Do not log or expose secrets or personal data** (tokens, keys, full card or payment details, customer phone numbers and addresses in logs).
7. **Keep changes small and reviewable.** One issue per commit or PR where possible, with clear messages that reference the issue (e.g. `fix(crm-invoice): resolve 404 on invoice route (Phase2-C2)`).
8. **Do not break other flows.** Login, cart, checkout, payment, order placement, CRM login, CRM product management and the CRM dashboard must all still work.
9. **If something is unclear, document your assumption** in the report rather than guessing silently.
10. **Check the Next.js 16 docs that match the installed version** before changing caching or routing code. Caching APIs changed in recent Next.js versions, so do not rely on older patterns from memory.

---

## 3. CRM issues

### 3.1 Issue C1: New and paid orders saved and shown completely (P0)

#### Problem description

The order-saving logic was built earlier, but nobody has confirmed end to end that every new order, and especially every paid order, has all of its details saved in the database and shown in the CRM. As a precaution, this must be verified and any gaps fixed.

#### Expected behaviour

For **every** new order, from **every** source (website, admin, WhatsApp, custom order):

- A complete record is saved in the database, with no missing or wrong fields.
- The CRM shows those details clearly, so the client can understand the order without opening the database.

For **paid** orders, at least the following must be saved and visible in the CRM:

| Field | Notes |
|-------|-------|
| Order ID | Unique, human-readable, shown in the sales list and order detail |
| Transaction / payment ID | From the payment gateway |
| Payment gateway order reference | If the gateway issues one separately from the transaction ID |
| Order amount | Total the customer was charged for, including tax, shipping and discounts |
| Paid amount | The amount actually received |
| Payment status | e.g. pending / paid / failed / refunded |
| Payment method | e.g. UPI / card / net banking / COD, if available |
| Payment date and time | |
| Order source | website / admin / whatsapp / custom (needed for C3) |
| Customer details | Name, phone, email, delivery address |
| Line items | Product, variant (size/colour if any), quantity, unit price, line total |
| Discounts, coupon, tax, shipping | If the store uses them |
| Order status and delivery status | Initial values set correctly |
| Created / updated timestamps | |

If the database has no field for something in this list, **do not add it without asking**. List it in the report as a proposed schema change.

#### What to investigate

- Trace an order from each source: website checkout, admin "create sale", WhatsApp, custom order. Record which code path creates the record and which fields it writes.
- **Payment flow:** where is the order created (before payment, after payment, or both)? Is it updated when the payment succeeds? Is the payment confirmed on the server (gateway signature verification or webhook), not just trusted from the browser?
- **Duplicates and lost orders:** what happens if the payment callback or webhook runs twice, or the customer refreshes the success page? What happens if the browser closes after payment but before the redirect? Orders must not be duplicated or lost.
- **Amounts:** are amounts stored in one consistent unit (rupees vs paise, number vs string)? Is the order amount calculated on the server, not trusted from the client?
- **Failure handling:** if saving the order fails after a successful payment, what happens? It must be logged and recoverable, not silently lost.
- **CRM display:** for each field above, check that the CRM sales list or order detail actually shows it, with a clear label and correct formatting (currency, dates in the store's time zone).
- Check a sample of recent real orders in the database (read-only) and report any with missing or inconsistent fields.

#### Implementation requirements

- Fix any field that is not saved, saved wrongly, or not shown.
- Payment confirmation must be verified on the server and must be idempotent (running it twice does not create two orders or double-update).
- Use one shared function or module for building/saving an order where practical, so all sources save the same shape of record. Only consolidate where it is part of fixing a gap.
- Do not change existing records. If old records have gaps, report them and propose a backfill for approval.

#### Tests

1. Website order paid online → DB record has every field in the table above; CRM shows them.
2. Payment callback/webhook delivered twice → exactly one order, one payment record.
3. Payment fails → order is marked failed (or not created, per the existing design), never shown as paid.
4. Admin-created sale → saved with source `admin` and all fields.
5. WhatsApp and custom orders → saved with the right source and all fields.
6. Order total tampered with on the client → server uses its own calculated amount.

#### Acceptance criteria

- [ ] Every order source traced and documented with file paths.
- [ ] All required fields are saved and visible in the CRM, or listed as a proposed schema change.
- [ ] Payment verification is server-side and idempotent.
- [ ] Tests above pass; existing tests still pass.
- [ ] Any problems found in existing data are reported (not changed).

---

### 3.2 Issue C2: Invoice returns 404 and is missing details (P0)

#### Problem description

In the CRM sales tab, each order has an option to generate an invoice. Right now it returns **404**, and the invoice does not contain the important details. Invoices are needed for **all five** sale categories (website, admin, WhatsApp, custom order, and from the All tab).

#### What to investigate

- What URL or API does the invoice button call? Does that route exist in the App Router (correct folder, `page.tsx` / `route.ts`, correct dynamic segment name such as `[id]` vs `[orderId]`)?
- Is the button passing the right identifier (database ID vs display order ID vs `sno`)?
- Is the route inside a route group or layout that changes its path (e.g. `app/(app)/...`)?
- Does the route return 404 because the order lookup fails (wrong ID type, wrong collection/table, missing `await` on `params` in Next.js 16) and calls `notFound()`?
- Does it work for some sources and not others?
- How is the invoice produced (HTML page to print, PDF library, server route)? Does it run in the right runtime?

#### Expected behaviour

- The invoice opens or downloads for any order in any of the five tabs.
- It contains at least: store name, address and contact details (and tax/GST number if the business has one); invoice number and date; order ID; transaction/payment ID; customer name, phone, email, billing and delivery address; line items with product, variant, quantity, unit price and line total; subtotal, discounts, tax, shipping and grand total; paid amount, amount due (if any), payment method and payment status.
- Currency and dates are formatted consistently.
- Missing optional data is shown as "—" or left out cleanly, never as `undefined`, `null` or `NaN`.
- Only logged-in CRM users can open invoices.

#### Tests

1. Generate an invoice for one order from each source → page/file opens with status 200 and all required fields.
2. Invoice for an order with no discount/shipping → no broken values.
3. Invoice for a non-existent order ID → clear "not found" message, not a crash.
4. Invoice URL opened while logged out of the CRM → access denied / redirect to login.

#### Acceptance criteria

- [ ] Root cause of the 404 explained.
- [ ] Invoice works from all five tabs.
- [ ] All required details present and correctly formatted.
- [ ] Invoice route is protected.

---

### 3.3 Issue C3: Split sales into five tabs by source (P1)

#### Problem description

The Sales section shows all sales in one list. The client needs them grouped by where the sale came from. The source logic already exists in the codebase; it now needs to be shown in the UI.

#### Expected behaviour

When the Sales section opens, it shows five tabs instead of one combined list:

| Tab | Shows |
|-----|-------|
| Website sales | Orders placed by customers on the website |
| Admin sales | Sales created manually by the admin in the CRM |
| WhatsApp sales | Orders that came in via WhatsApp |
| Custom order sales | Custom orders |
| All sales | Every sale, with a visible "Source" column |

- Each tab shows a count of its orders.
- The default tab and sort order should make sense for daily use (suggest: newest first; state your choice in the report).
- The selected tab is kept in the URL (e.g. `?source=website`) so a refresh or shared link opens the same tab.
- Filtering by source happens in the database query / API, not by loading every order and filtering in the browser. Lists are paginated.
- Each tab has columns suited to that source where it helps (e.g. transaction ID for website sales), but keep a consistent layout so the client is not confused.
- Orders with a missing or unknown source still appear in **All sales**, are marked clearly, and are counted in the report.

#### What to investigate

- Where is the order source stored and what are its exact values? Are they consistent across old and new orders (e.g. `whatsapp` vs `WhatsApp` vs `wa`)?
- Is there a database index on the source field? If adding one is needed, ask first.

#### Tests

1. Create one order per source → each appears in its own tab and in All, and nowhere else.
2. Tab counts match the database.
3. Refresh on a tab → same tab stays open.
4. Pagination works in every tab.

#### Acceptance criteria

- [ ] Five tabs present and correct.
- [ ] Filtering done on the server, with pagination.
- [ ] Unknown-source orders handled and reported.

---

### 3.4 Issue C4: Edit rights depend on sale source (P1)

#### Problem description

Customers who order via the website, WhatsApp or custom order have already given their details, so the client should only update the order's progress. Sales created by the admin are fully owned by the admin, so they need full edit rights.

#### Expected behaviour

| Sale source | What can be edited in the CRM |
|-------------|-------------------------------|
| Admin sale | All fields (full edit) |
| Website, WhatsApp, Custom order | **Only** the delivery / order status section (e.g. order status, package status, courier name, tracking number, expected delivery date, if those fields exist). All other fields are read-only. |

- In the UI, non-editable fields are shown as read-only (not hidden), so the client can still see them.
- The API / server action **rejects** edits to locked fields for non-admin sales (for example, returns 403 with a clear message), even if someone calls it directly.
- Every status change saves who changed it and when, if the data model supports it (needed for W3's tracking timeline). If it does not, propose the change and ask.
- Status changes only move through valid values (the existing list of statuses); state the list in the report.

#### Tests

1. Admin sale → every field can be edited and saved.
2. Website sale → only delivery status fields are editable in the UI.
3. Direct API call trying to change the amount or customer on a website sale → rejected, data unchanged.
4. Status update on WhatsApp and custom sales → saved and shown.

#### Acceptance criteria

- [ ] Rules in the table above are applied in both UI and server.
- [ ] Tests above pass.

---

### 3.5 Issue C5: Verify columns, filters and search (P1)

#### Your task

For the sales list (all five tabs), check every column, filter and search box and fix anything broken.

- **Columns:** every column shows the right field from the database, with correct formatting (currency, dates, status labels). No empty columns that should have data, no `undefined` / `NaN` / `[object Object]`.
- **Filters:** every filter (e.g. status, date range, payment status, source) returns the right results, works together with the other filters and with the current tab, and can be cleared.
- **Search:** search works on at least order ID, transaction ID, customer name, phone and email; is case-insensitive; trims spaces; and runs on the server across all pages, not just the rows on screen.
- **Sorting:** if columns are sortable, sorting is correct for numbers and dates.
- Empty results show a clear "No sales found" message.

Make a table in the report listing every column, filter and search field with its status (OK / Fixed / Not possible) and notes.

#### Acceptance criteria

- [ ] Every column, filter and search checked and recorded.
- [ ] Broken ones fixed and covered by a test.

---

### 3.6 Issue C6: Duplicate React key warning in DashboardPage (P2)

#### Problem description

The CRM dashboard logs this console error (Next.js 16.4.6, Webpack):

```
Each child in a list should have a unique "key" prop.
Check the render method of `DashboardPage`.
  at app\(app)\dashboard\page.tsx:384:15

  383 |   {salesLogs.slice(0, 10).map((log) => (
> 384 |     <div
  385 |       key={log.sno}
```

`log.sno` is not unique across the sales logs.

#### Your task

- Find out **why** `sno` repeats. It may be a per-table or per-page serial number, it may be missing on some records, or the logs may contain real duplicate rows (which would also be a data bug, related to C1).
- Use a value that is truly unique per log entry, such as the database ID. Do **not** use the array index as the key.
- If duplicate rows exist in the data, report them and how they were created.

#### Acceptance criteria

- [ ] Warning no longer appears.
- [ ] Cause of the duplicate `sno` explained.

---

## 4. Website issues

### 4.1 Issue W1: No dummy cart or wishlist items for guests (P0)

#### Problem description

When no user is logged in, the cart or wishlist may contain dummy items. Guests must never see placeholder or seed data.

#### What to investigate

- Search for hard-coded sample products, mock data, seed or "initial state" arrays used by the cart, wishlist or their stores/contexts (e.g. `initialState`, `mock`, `dummy`, `sample`, `placeholder`, fixtures used outside tests).
- Check localStorage / sessionStorage / cookies: is stale data from a previous user or from development being loaded for a guest?
- Check logout: are the cart and wishlist cleared (or detached from the user) on logout, so the next guest on the same browser does not see them?
- Check server-rendered cart/wishlist responses: is a cached response for one user being served to others? (This would be a privacy bug; report it at once if found.)

#### Expected behaviour

- A new guest sees an empty cart and wishlist.
- A guest only ever sees items they added themselves in this browser.
- After logout, the user's items are not visible to the next visitor.
- If guest-cart merging on login exists, it still works and does not bring in dummy data.

#### Tests

1. Fresh browser, not logged in → cart and wishlist empty.
2. Guest adds one item → only that item shows.
3. User logs in, adds items, logs out → guest view shows none of that user's items.
4. Guest cart merges into account on login (if supported) with no extra items.

#### Acceptance criteria

- [ ] Source of dummy items found and removed from runtime code (mocks only in tests).
- [ ] Tests above pass.

---

### 4.2 Issue W2: CRM changes must show on the storefront (P0)

#### Problem description

When an item is created, updated or deleted in the CRM, the change does not appear on the website. This applies to any CRM create / update / delete whose data the website displays, not only products.

#### What to investigate

- **Data source:** do the CRM and website use the same database? Same environment / connection string per environment? (Report only; do not print secrets.)
- **Caching on the website:** how does the website fetch data (Server Components, `fetch`, ORM calls, `'use cache'`, `unstable_cache`, route segment config like `revalidate` or `dynamic`)? Which pages are statically generated at build time and never refreshed?
- **Revalidation:** after a CRM write, is anything telling the website to refresh? Note that the CRM and website are **separate Next.js apps**, so calling `revalidatePath` / `revalidateTag` inside the CRM only clears the CRM's own cache. The website needs its own way to be told (for example, a protected revalidation API route on the website that the CRM calls after each write).
- **Client caches:** client-side caches (React Query / SWR / Zustand / localStorage) that keep old product data.
- **CDN / hosting cache** in front of the website.
- **Images:** product image changes may fail for the reason found in Phase 1 Issue 2. Link to that finding rather than repeating it.

Make a list of every CRM entity that the website shows (e.g. products, categories, collections, banners, prices, stock, discounts/coupons, shipping settings, content pages) and the website pages that use each.

#### Implementation requirements

- Use the caching and revalidation approach recommended by the Next.js 16 docs for the installed version (tag-based revalidation is preferred, so one change refreshes every page that uses that data).
- Tag website data fetches by entity (e.g. `products`, `product:<id>`, `categories`), and revalidate the right tags after each CRM create, update and delete.
- If a cross-app revalidation endpoint is added, protect it with a shared secret, validate the payload, and make failures visible in CRM logs. A failed revalidation must not fail the CRM save. Ask before adding the new environment variable.
- Deleted or hidden items disappear from listing pages and their product pages return a proper 404.
- Do not fix this by turning off caching for the whole site. State the expected delay (should be seconds) in the report.

#### Tests

1. Create a product in the CRM → appears on the website listing and product page.
2. Update price, name, stock and image → website shows the new values.
3. Delete or hide a product → it disappears from listings; its page returns 404.
4. Repeat for at least one other entity (e.g. category or banner).
5. Revalidation endpoint called with a wrong secret → rejected.

#### Acceptance criteria

- [ ] Entity-to-page list completed.
- [ ] Every listed CRM write refreshes the website.
- [ ] Tests above pass; site is not made fully uncached.

---

### 4.3 Issue W3: Order tracking in the customer profile (P1)

#### Problem description

A customer's orders already show in their profile. They now need to see the current status of each order, which the admin updates in the CRM (see C4).

#### Expected behaviour

- Each order in the profile shows its current status with a simple, customer-friendly label (e.g. Order placed → Confirmed → Packed → Shipped → Out for delivery → Delivered, plus Cancelled / Returned if used). Map the CRM's internal status values to these labels in one place.
- An order detail view shows a simple timeline with the date and time of each status change, if status history is stored (see C4). If not stored yet, show the current status and its last-updated time, and list status history as a follow-up.
- Courier name and tracking number/link are shown if the CRM stores them.
- When the admin changes a status in the CRM, the customer sees it on their next page load or refresh. Order data must never be served from a cache shared between users.
- A customer can only see their own orders. Requesting another customer's order ID returns 404 or 403.
- Works for orders that came from the website. If WhatsApp or custom orders are linked to a website account, they can show too; state the behaviour in the report.

#### Tests

1. Admin updates status in the CRM → customer profile shows the new status after refresh.
2. Each status maps to the right label.
3. Customer A tries to open customer B's order → denied.
4. Logged-out user opening an order page → sent to login.

#### Acceptance criteria

- [ ] Status and (if available) timeline shown in the profile.
- [ ] CRM status changes appear on the website.
- [ ] Order access is limited to the owner.

---

## 5. Final report (required format)

When finished, produce a report named `refactoring-phase-2-report.md` with this structure:

```markdown
# FICCADO Refactoring Phase 2: Report

## Summary
| # | Issue | Status (Done / Partly done / Blocked) | One-line summary |

## CRM
### C1: Orders saved and shown completely
#### Order sources traced
| Source | Code path (file:line) | Fields written | Gaps found |
#### Paid-order fields
| Field | Saved in DB | Shown in CRM | Notes |
#### Changes made
| File | Change | Reason |
#### Existing data problems found (not changed)
### C2: Invoice
#### Root cause of 404
#### Changes made
### C3: Sales tabs
#### Source values found and how unknown sources are handled
### C4: Edit rights
#### Editable fields per source; status list
### C5: Columns, filters and search
| Element | Tab(s) | Status (OK / Fixed / Not possible) | Notes |
### C6: Duplicate key
#### Why sno repeats

## Website
### W1: Dummy cart / wishlist items
#### Source of dummy data
### W2: CRM changes on the storefront
#### Entity-to-page map
| CRM entity | Website pages | Revalidation tag(s) |
#### How revalidation works now
### W3: Order tracking
#### Status label mapping

## Tests added / updated (all issues)
## Verification steps and results (automated + manual)
## Schema, config and environment changes needed (not applied, need approval)
## Risks / follow-ups
## Assumptions and questions for the team
```

---

## 6. Definition of done for Phase 2

- Every new and paid order is saved completely and shown clearly in the CRM.
- Invoices work for all five sale categories with all key details.
- Sales are split into five working tabs; columns, filters and search are verified.
- Edit rights follow the sale source and are enforced on the server.
- The dashboard key warning is gone.
- Guests never see dummy cart or wishlist items.
- CRM changes show on the website, and customers can track their order status.
- No unrelated code was changed; every change needing approval is listed, not applied.
- The report in section 5 is complete.
