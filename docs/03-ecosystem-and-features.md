# 03 — Ecosystem & Features Guide

**Purpose**: Comprehensive catalog of all customer-facing and back-office administrative features in the Ficcado platform, detailing user flows, participating services, API endpoints, and affected database tables.  
**Audience**: Software engineers, QA testers, product managers, and systems architects.  
**Last-Reviewed**: 2026-11-22  

---

## 1. Feature Architecture Overview

Ficcado combines a customer-facing digital storefront with a unified enterprise back-office Customer Relationship Management (CRM) and Inventory Control system. All communications between frontends and backend services pass through an edge reverse proxy (NGINX Gateway) that handles SSL termination, security headers, rate limiting, and session verification.

```mermaid
graph TD
    subgraph Client Surfaces
        Storefront["Storefront Web App (:3000)<br/>Next.js 14 App Router"]
        CRMUI["CRM Admin Portal (:3001)<br/>Next.js 14"]
    end

    subgraph Edge Layer
        Gateway["NGINX Gateway (:8000)<br/>Rate Limiting, Routing, Auth Check"]
    end

    subgraph Core Services
        WebsiteData["Website-Data Backend (:8081)<br/>Spring Boot / Customer & Carts"]
        CRMBackend["CRM Backend (:8082)<br/>Spring Boot / Items, Stock, Orders"]
        PaymentGW["Payment Gateway (:8083)<br/>Spring Boot / Razorpay & Outbox"]
    end

    subgraph Data & Messaging
        Postgres[("PostgreSQL 18.6<br/>ficcado_data, website_data, payment")]
        RedisSession[("Redis Session (:6380)<br/>Sliding Tokens")]
        RedisCache[("Redis Cache (:6379)<br/>Catalog Cache")]
        RabbitMQ["RabbitMQ 4.0 (:5672)<br/>Event Exchanges"]
    end

    Storefront --> Gateway
    CRMUI --> Gateway
    Gateway --> WebsiteData
    Gateway --> CRMBackend
    Gateway --> PaymentGW
    WebsiteData --> Postgres
    WebsiteData --> RedisSession
    WebsiteData --> RabbitMQ
    CRMBackend --> Postgres
    CRMBackend --> RedisSession
    CRMBackend --> RedisCache
    PaymentGW --> Postgres
    PaymentGW --> RabbitMQ
    PaymentGW --> CRMBackend
```

---

## 2. Customer-Facing Storefront Features

### 2.1 Product Catalog & Category Browsing
- **User Flow**: Shopper opens homepage or category page (`/`, `/shop`, `/category/[slug]`). The frontend requests the product list with optional filtering by category, size, color, tags, and price range.
- **Services Involved**: Website Frontend, Gateway, CRM Backend (Catalog Provider), Redis Cache.
- **Endpoints Hit**:
  - `GET /api/v1/products` (supports `?page=`, `?size=`, `?category=`, `?sort=`, `?minPrice=`, `?maxPrice=`)
  - `GET /api/v1/products/categories`
- **Database Tables Affected**: Read-only queries against `items`, `categories`, `item_images` with Redis caching (`ficcado:catalog:*`).

### 2.2 Product Details & High-Resolution Imagery
- **User Flow**: Shopper selects an item card to view the product detail page (`/product/[id]`). High-resolution images load with ETag-based HTTP caching.
- **Services Involved**: Website Frontend, Gateway, CRM Backend.
- **Endpoints Hit**:
  - `GET /api/v1/products/{id}`
  - `GET /api/v1/products/images/{imageId}` (Serves binary WebP/JPEG from normalized BLOB storage)
- **Database Tables Affected**: Read-only on `items`, `item_images`, `image_blobs`.

### 2.3 Cart Management & Guest-to-Customer Merge
- **User Flow**:
  1. *Guest*: Items added to cart are stored in browser `localStorage`.
  2. *Authentication*: When the shopper logs in or registers, the frontend submits the guest cart contents to the server merge endpoint.
  3. *Authenticated*: Subsequent cart mutations sync directly to the database.
- **Services Involved**: Website Frontend, Gateway, Website-Data Backend.
- **Endpoints Hit**:
  - `GET /api/v1/cart` (Fetch server cart)
  - `POST /api/v1/cart/items` (Add SKU and quantity)
  - `PUT /api/v1/cart/items/{itemId}` (Update quantity)
  - `DELETE /api/v1/cart/items/{itemId}` (Remove SKU)
  - `POST /api/v1/cart/merge` (Merge local items into server cart on login)
- **Database Tables Affected**: `carts`, `cart_items`.

### 2.4 Customer Authentication & OTP Challenge
- **User Flow**: Customer registers with email, password, and phone number, or requests an OTP login code. Upon success, an ambient `FICCADOSESSID` cookie is issued.
- **Services Involved**: Website Frontend, Gateway, Website-Data Backend, Redis Session.
- **Endpoints Hit**:
  - `POST /api/v1/auth/register`
  - `POST /api/v1/auth/login`
  - `POST /api/v1/auth/logout`
  - `GET /api/v1/auth/session`
  - `POST /api/v1/auth/otp/send`
  - `POST /api/v1/auth/otp/verify`
  - `POST /api/v1/auth/password-reset/request`
  - `POST /api/v1/auth/password-reset/confirm`
- **Database Tables Affected**: `customer_accounts`, `customer_profiles`, `password_reset_tokens`, Redis session keys (`ficcado:session:*`).

### 2.5 Wishlist Synchronization
- **User Flow**: Authenticated customer clicks the heart icon on any product. The item is saved to their persistent wishlist and rendered on the `/wishlist` view.
- **Services Involved**: Website Frontend, Gateway, Website-Data Backend.
- **Endpoints Hit**:
  - `GET /api/v1/wishlist`
  - `POST /api/v1/wishlist/toggle` (Adds or removes item idempotently)
  - `DELETE /api/v1/wishlist/{itemId}`
- **Database Tables Affected**: `wishlists`, `wishlist_items`.

### 2.6 Razorpay Checkout & Order Placement
- **User Flow**:
  1. Shopper navigates to checkout (`/checkout`), enters shipping address, and selects Pay Now.
  2. Storefront requests a Razorpay order from the Payment Gateway.
  3. Razorpay modal opens in browser; shopper completes transaction.
  4. Razorpay returns `razorpay_payment_id`, `razorpay_order_id`, and `razorpay_signature`.
  5. Storefront submits signature verification to Payment Gateway.
  6. Payment Gateway verifies HMAC-SHA256 signature, commits transaction outbox entry, and calls CRM backend to create a paid sale and deduct stock.
- **Services Involved**: Website Frontend, Gateway, Payment Gateway Backend, CRM Backend, RabbitMQ.
- **Endpoints Hit**:
  - `POST /api/v1/payments/create-order`
  - `POST /api/v1/payments/verify`
  - `POST /api/v1/payments/webhook` (Asynchronous webhook confirmation)
- **Database Tables Affected**: `payment_orders`, `payment_transactions`, `payment_outbox`, `sales`, `sale_items`, `inventory`.

### 2.7 Customer Order Tracking & History
- **User Flow**: Authenticated customer visits `/account/orders` to view past orders, fulfillment status (`PENDING`, `PAID`, `PROCESSING`, `SHIPPED`, `DELIVERED`, `CANCELLED`), tracking numbers, and invoice downloads.
- **Services Involved**: Website Frontend, Gateway, CRM Backend / Website-Data Backend.
- **Endpoints Hit**:
  - `GET /api/v1/orders`
  - `GET /api/v1/orders/{orderId}`
  - `GET /api/v1/orders/{orderId}/tracking`
- **Database Tables Affected**: `sales`, `sale_items`, `order_notifications`.

### 2.8 Customer Reviews & Ratings
- **User Flow**: Shopper reads approved reviews on product pages. Authenticated customers who have purchased the item can submit a star rating (1–5) and written review.
- **Services Involved**: Website Frontend, Gateway, CRM Backend.
- **Endpoints Hit**:
  - `GET /api/v1/reviews/product/{itemId}` (Approved reviews only)
  - `POST /api/v1/reviews` (Requires authenticated customer session and verified purchase)
- **Database Tables Affected**: `reviews`, `sales`, `sale_items`.

---

## 3. Back-Office CRM Administrative Features

### 3.1 Administrative Access Control & Security Lockout
- **User Flow**: CRM administrator logs in via `/login`. After 5 consecutive failed attempts, the IP/account enters a 15-minute exponential cooldown lockout.
- **Services Involved**: CRM Frontend, Gateway, CRM Backend, Redis Session.
- **Endpoints Hit**:
  - `POST /api/v1/admin/auth/login`
  - `POST /api/v1/admin/auth/logout`
  - `GET /api/v1/admin/auth/session`
- **Database Tables Affected**: `admin_users`, `logs`, Redis session keys (`ficcado:crm:session:*`), Redis rate-limiting keys.

### 3.2 Item Catalog & SKU Variant Management
- **User Flow**: Inventory manager creates, edits, or deactivates products, specifying title, SKU, price, cost price, sizes, colors, tags, and description. Uses optimistic locking (`@Version`) to prevent concurrent overwrite collisions.
- **Services Involved**: CRM Frontend, Gateway, CRM Backend.
- **Endpoints Hit**:
  - `GET /api/v1/admin/items`
  - `POST /api/v1/admin/items`
  - `GET /api/v1/admin/items/{id}`
  - `PUT /api/v1/admin/items/{id}`
  - `DELETE /api/v1/admin/items/{id}` (Soft delete / status change)
- **Database Tables Affected**: `items`, `categories`, `logs`.

### 3.3 Deduplicated Image Upload & Normalized Storage
- **User Flow**: Administrator uploads product media. The backend hashes the file with SHA-256 to deduplicate against `image_blobs`, stores normalized BLOB bytes, and links metadata in `item_images`.
- **Services Involved**: CRM Frontend, Gateway, CRM Backend.
- **Endpoints Hit**:
  - `POST /api/v1/admin/images/upload`
  - `GET /api/v1/admin/images/{id}`
  - `DELETE /api/v1/admin/images/{id}`
- **Database Tables Affected**: `item_images`, `image_blobs`.

### 3.4 Multi-Warehouse Inventory Control & Stock Transfers
- **User Flow**: Staff tracks on-hand stock across multiple physical warehouses, records stock adjustments (received, damaged, reconciled), and executes inter-warehouse stock transfers.
- **Services Involved**: CRM Frontend, Gateway, CRM Backend.
- **Endpoints Hit**:
  - `GET /api/v1/admin/inventory`
  - `POST /api/v1/admin/inventory/adjust`
  - `POST /api/v1/admin/inventory/transfer`
  - `GET /api/v1/admin/warehouses`
  - `POST /api/v1/admin/warehouses`
- **Database Tables Affected**: `warehouses`, `inventory`, `logs`.

### 3.5 Sales Order Fulfillment & Invoice Generation
- **User Flow**: Customer orders arrive in `PAID` status. Staff updates status through `PROCESSING`, `SHIPPED` (attaching courier tracking number), and `DELIVERED`. Invoices are automatically numbered sequentially via PostgreSQL sequence (`V7__invoice_sequence.sql`).
- **Services Involved**: CRM Frontend, Gateway, CRM Backend.
- **Endpoints Hit**:
  - `GET /api/v1/admin/sales`
  - `GET /api/v1/admin/sales/{id}`
  - `PUT /api/v1/admin/sales/{id}/status`
  - `GET /api/v1/admin/sales/{id}/invoice`
- **Database Tables Affected**: `sales`, `sale_items`, `logs`.

### 3.6 Returns, Refunds & Replacements
- **User Flow**: Support staff initiates customer return requests, logs receiving inspection, triggers Razorpay refunds via Payment Gateway, or issues replacement orders.
- **Services Involved**: CRM Frontend, Gateway, CRM Backend, Payment Gateway Backend.
- **Endpoints Hit**:
  - `GET /api/v1/admin/returns`
  - `POST /api/v1/admin/returns`
  - `POST /api/v1/admin/refunds`
  - `POST /api/v1/admin/replacements`
- **Database Tables Affected**: `returns`, `refunds`, `replacements`, `inventory`, `logs`.

### 3.7 Damaged Products & Write-Offs
- **User Flow**: Staff identifies damaged or defective items in warehouse stock, documents the defect reason, and writes off inventory.
- **Services Involved**: CRM Frontend, Gateway, CRM Backend.
- **Endpoints Hit**:
  - `GET /api/v1/admin/damaged`
  - `POST /api/v1/admin/damaged`
- **Database Tables Affected**: `damaged_products`, `inventory`, `logs`.

### 3.8 Expense Tracking & Vendor Management
- **User Flow**: Operations team tracks operational expenses (packaging, marketing, warehouse rent) against vendors, enabling net profitability calculations.
- **Services Involved**: CRM Frontend, Gateway, CRM Backend.
- **Endpoints Hit**:
  - `GET /api/v1/admin/expenses`
  - `POST /api/v1/admin/expenses`
  - `GET /api/v1/admin/vendors`
  - `POST /api/v1/admin/vendors`
- **Database Tables Affected**: `expenses`, `vendors`, `logs`.

### 3.9 Reports & Analytics
- **User Flow**: Executive team accesses real-time financial dashboards, revenue breakdown by product line, inventory turnover metrics, and CSV export capabilities.
- **Services Involved**: CRM Frontend, Gateway, CRM Backend.
- **Endpoints Hit**:
  - `GET /api/v1/admin/reports/sales`
  - `GET /api/v1/admin/reports/inventory`
  - `GET /api/v1/admin/reports/export`
- **Database Tables Affected**: Aggregation queries across `sales`, `sale_items`, `items`, `expenses`.

### 3.10 Keep Notes & Audit Logs
- **User Flow**: Internal collaboration tool for administrators to pin shift notes, reminders, and inspect immutable system audit logs recording who changed what and when.
- **Services Involved**: CRM Frontend, Gateway, CRM Backend.
- **Endpoints Hit**:
  - `GET /api/v1/admin/notes`
  - `POST /api/v1/admin/notes`
  - `DELETE /api/v1/admin/notes/{id}`
  - `GET /api/v1/admin/logs`
- **Database Tables Affected**: `keep_notes`, `logs`.
