# Design Note: Server-Side Cart Architecture in Website-Data (VW-031)

**Document:** `docs/design/server-side-cart.md`  
**Date:** 2026-11-10  
**Target Wave:** Wave 4 (Quality & Features)  
**Governing Documents:** `part5.md` Section Wave 4, `approvalOfExecution.md` (Decision Q6 & VW-031)  
**Status:** PROPOSED — PENDING OWNER APPROVAL  

---

## 1. Problem Statement & Architectural Context

Currently, the Ficcado storefront relies exclusively on client-side `localStorage` for cart state management:
1. **Device Fragmentation:** A shopper adding items on desktop loses their cart when accessing the website on mobile, even when logged in to their customer account.
2. **Missing Persistence:** Clearing browser cookies or cache wipes cart items.
3. **Cross-Tab Drift:** Multiple open browser tabs can get out of sync, leading to conflicting quantities or stale checkout payloads.
4. **Governing Constraint (Decision Q6):**
   - Cart must be stored on the server per logged-in customer in the **Website-Data database** (`ficcado_website_data`).
   - **Zero changes to CRM tables** (Host database `5432/ficcado_data` and CRM remain strictly untouched).
   - Customer ID must be derived **only from the gateway session header** (`X-Customer-Id`), never trusted from client request bodies or query parameters.
   - Guest shoppers continue using `localStorage`. Upon logging in, guest `localStorage` items merge seamlessly into their server cart (summing quantities and capping by catalog stock availability), after which `localStorage` is cleared.
   - Price and stock must never be trusted from client storage; they are re-read from the live catalog at display and checkout time.

---

## 2. Database Schema (Website-Data Flyway Migration `V4__server_side_cart.sql`)

The cart schema is placed strictly within the **Website-Data** service database (`ficcado_website_data`), preserving complete database isolation from the CRM.

```sql
-- V4__server_side_cart.sql
-- Server-side cart lines for authenticated customers in Ficcado Website-Data

CREATE TABLE IF NOT EXISTS customer_cart_items (
    id BIGSERIAL PRIMARY KEY,
    customer_id BIGINT NOT NULL,
    item_id BIGINT NOT NULL,
    size VARCHAR(32) NOT NULL,
    quantity INTEGER NOT NULL CHECK (quantity > 0),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_customer_cart_item UNIQUE (customer_id, item_id, size)
);

CREATE INDEX IF NOT EXISTS idx_cart_items_customer_id ON customer_cart_items(customer_id);
CREATE INDEX IF NOT EXISTS idx_cart_items_updated_at ON customer_cart_items(updated_at);
```

### Constraints & Invariants
1. **Unique Key `(customer_id, item_id, size)`:** Guarantees that a customer cannot have duplicate lines for the same item and size variant.
2. **Positive Quantity `CHECK (quantity > 0)`:** Prevents zero or negative item counts at the schema level.
3. **Foreign Key Decoupling:** `customer_id` and `item_id` refer to entities in `ficcado_data` across service boundaries. Per microservice best practices, referential integrity across databases is maintained logically, not via cross-database SQL foreign keys.

---

## 3. Gateway Routing & Authentication Boundary

All cart endpoints are placed behind NGINX Gateway session authentication on port 8000.

### Gateway NGINX Configuration
```nginx
# NGINX Gateway Session Enforcement for /api/cart
location /api/cart {
    auth_request /internal/auth/validate-session;
    auth_request_set $session_customer_id $upstream_http_x_customer_id;

    proxy_pass http://website_data_upstream;
    proxy_set_header X-Customer-Id $session_customer_id;
    proxy_set_header X-Gateway-Key $gateway_secret;
}
```

- When an authenticated customer calls `/api/cart`, NGINX validates the HttpOnly session cookie against Redis and sets `X-Customer-Id: <id>`.
- If an unauthenticated guest requests `/api/cart`, NGINX responds with `HTTP 401 Unauthorized`. The storefront detects this and falls back to `localStorage`.
- The Website-Data backend reads `X-Customer-Id` via `@RequestHeader("X-Customer-Id")`. Any direct attempt by clients to pass arbitrary IDs is overwritten or rejected by the gateway.

---

## 4. REST API Specification (`ficcado_website_data`)

Base Path: `/api/cart`

| Method | Endpoint | Description | Request Body | Response Body |
| :--- | :--- | :--- | :--- | :--- |
| `GET` | `/api/cart` | Get current customer's cart | None | `{ "items": [...], "itemCount": 3, "updatedAt": "..." }` |
| `POST` | `/api/cart/items` | Add item or increment quantity | `{ "itemId": 1, "size": "M", "quantity": 1 }` | Updated cart object |
| `PUT` | `/api/cart/items` | Update line quantity | `{ "itemId": 1, "size": "M", "quantity": 2 }` | Updated cart object |
| `DELETE` | `/api/cart/items` | Remove line | Query: `?itemId=1&size=M` | Updated cart object |
| `DELETE` | `/api/cart` | Clear entire cart | None | `{ "success": true, "itemCount": 0 }` |
| `POST` | `/api/cart/merge` | Merge guest cart on login | `{ "items": [ { "itemId": 1, "size": "M", "quantity": 2 } ] }` | Merged cart object |

### Response DTO Structure

```json
{
  "customerId": 77,
  "itemCount": 2,
  "items": [
    {
      "id": 142,
      "itemId": 1,
      "size": "M",
      "quantity": 2,
      "createdAt": "2026-11-10T12:15:00Z",
      "updatedAt": "2026-11-10T12:15:00Z"
    }
  ],
  "updatedAt": "2026-11-10T12:15:00Z"
}
```

Notice that **prices are intentionally omitted from `customer_cart_items`**. The storefront enriches cart lines by looking up the latest price and inventory from the public catalog (`/api/public/products/{id}`). Checkout directly re-verifies catalog price and stock in PostgreSQL before initiating payment, completely eliminating client-side price tampering.

---

## 5. Merge-on-Login & Conflict Resolution Rules

When an unauthenticated user with items in `localStorage` logs in:
1. Storefront authentication handler detects a successful login.
2. If `localStorage.getItem('ficcado_cart')` contains items:
   - Client sends `POST /api/cart/merge` with the guest items.
   - For each guest item:
     - If the `(customer_id, item_id, size)` already exists in `customer_cart_items`, sum the quantities:  
       `new_quantity = existing_quantity + incoming_quantity`.
     - Cap `new_quantity` at the maximum stock limit (e.g. 10 or catalog available inventory).
     - If the item does not exist, insert a new record with the guest quantity.
   - Website-Data returns the updated unified server cart.
   - Client overwrites local memory with the server cart response and executes `localStorage.removeItem('ficcado_cart')`.
3. If user logs out:
   - Cart in database is preserved.
   - Client clears memory state and initializes a clean, empty guest cart in `localStorage`.

### Database Upsert Strategy

To handle high concurrency and prevent race conditions during cart mutations or merge:
```sql
INSERT INTO customer_cart_items (customer_id, item_id, size, quantity, updated_at)
VALUES (:customerId, :itemId, :size, :quantity, NOW())
ON CONFLICT (customer_id, item_id, size)
DO UPDATE SET 
    quantity = customer_cart_items.quantity + EXCLUDED.quantity,
    updated_at = NOW();
```

---

## 6. Storefront Frontend Architecture (`useCart` Hook)

1. **State Hydration:**
   - On page mount, check `useAuth()` state.
   - If `isAuthenticated`: Fetch `GET /api/cart`.
   - If guest: Load from `localStorage.getItem('ficcado_cart')`.
2. **Cross-Tab Synchronization:**
   - Listen to `window.addEventListener('storage', ...)` and `window.addEventListener('focus', ...)`.
   - If authenticated, re-fetch `GET /api/cart` on window focus or storage broadcast to ensure cart changes in Tab A reflect immediately in Tab B.
3. **Optimistic Updates with Server Fallback:**
   - Cart UI displays immediately upon user click and synchronizes asynchronously with `/api/cart/items`. If server returns an error (e.g., out of stock), UI rolls back with a user-friendly toast.

---

## 7. Verification & Automated Test Strategy

To prove compliance with `part5.md` and `approvalOfExecution.md`, the following automated tests will be authored:

1. **Customer Isolation Test (`CartIsolationTest.java`):**
   - Two distinct customers (Customer A with ID 100, Customer B with ID 200).
   - Customer A adds items to their cart.
   - Verify Customer B querying `/api/cart` receives an empty list and cannot see Customer A's items under any circumstance.
   - Verify Customer B cannot modify or delete Customer A's cart items via forged headers.
2. **High-Concurrency Add Test (`CartConcurrencyTest.java`):**
   - 50 concurrent threads executing `POST /api/cart/items` for the same customer and item variant.
   - Verify total quantity matches exact expected summation with zero dropped lines, zero deadlock exceptions, and zero duplicate records.
3. **Merge-on-Login Verification Test:**
   - Seed server cart with item 1 (size M, qty 1).
   - Simulate login with guest cart containing item 1 (size M, qty 2) and item 2 (size L, qty 1).
   - Verify final cart contains item 1 (size M, qty 3) and item 2 (size L, qty 1).

