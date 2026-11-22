# 04 — Data Model & Schema Architecture

**Purpose**: Complete architectural documentation of the PostgreSQL database schemas across all three backend services, entity-relationship structures, Flyway migration rules, data integrity constraints, and indexing strategies.  
**Audience**: Database administrators, backend engineers, and data engineers.  
**Last-Reviewed**: 2026-11-22  

---

## 1. Multi-Schema Topology Overview

Ficcado isolates concerns by maintaining dedicated schemas within PostgreSQL 18:
1. **`ficcado_data` (CRM Backend)**: Core product master, categories, normalized image BLOBs, warehouses, inventory, sales orders, invoices, returns, refunds, vendors, expenses, reviews, and immutable audit logs.
2. **`ficcado_website_data` (Website-Data Backend)**: Customer accounts, hashed credentials, profiles, saved addresses, persistent wishlists, server-side carts, notifications, and password reset tokens.
3. **`ficcado_payment` (Payment Gateway Backend)**: Razorpay payment orders, payment transaction attempts, transactional outbox events, and ShedLock distributed scheduler locks.

```mermaid
erDiagram
    %% CRM Schema (ficcado_data)
    CATEGORIES ||--o{ ITEMS : "contains"
    ITEMS ||--o{ ITEM_IMAGES : "has"
    ITEM_IMAGES }o--|| IMAGE_BLOBS : "references"
    ITEMS ||--o{ INVENTORY : "stocked in"
    WAREHOUSES ||--o{ INVENTORY : "holds"
    ITEMS ||--o{ SALE_ITEMS : "ordered as"
    SALES ||--|{ SALE_ITEMS : "contains"
    SALES ||--o| RETURNS : "generates"
    RETURNS ||--o| REFUNDS : "triggers"
    SALES ||--o{ REVIEWS : "reviewed via"

    %% Website Data Schema (ficcado_website_data)
    CUSTOMER_ACCOUNTS ||--|| CUSTOMER_PROFILES : "has"
    CUSTOMER_ACCOUNTS ||--o{ ADDRESSES : "owns"
    CUSTOMER_ACCOUNTS ||--o| WISHLISTS : "maintains"
    WISHLISTS ||--o{ WISHLIST_ITEMS : "contains"
    CUSTOMER_ACCOUNTS ||--o| CARTS : "active cart"
    CARTS ||--o{ CART_ITEMS : "contains"
    CUSTOMER_ACCOUNTS ||--o{ NOTIFICATIONS : "receives"
    CUSTOMER_ACCOUNTS ||--o{ PASSWORD_RESET_TOKENS : "requests"

    %% Payment Gateway Schema (ficcado_payment)
    PAYMENT_ORDERS ||--o{ PAYMENT_TRANSACTIONS : "attempts"
    PAYMENT_ORDERS ||--o{ PAYMENT_OUTBOX : "publishes"
```

---

## 2. CRM Backend Schema (`ficcado_data`)

### 2.1 Core Entities & Tables

#### `categories`
Stores product taxonomies and display order.
- `id` (BIGSERIAL PRIMARY KEY)
- `name` (VARCHAR(100) NOT NULL UNIQUE)
- `slug` (VARCHAR(100) NOT NULL UNIQUE)
- `description` (TEXT)
- `created_at` (TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP)

#### `items`
Master product catalog records.
- `id` (BIGSERIAL PRIMARY KEY)
- `sku` (VARCHAR(64) NOT NULL UNIQUE)
- `title` (VARCHAR(255) NOT NULL)
- `slug` (VARCHAR(255) NOT NULL UNIQUE)
- `category_id` (BIGINT REFERENCES categories(id))
- `price` (NUMERIC(12, 2) NOT NULL CHECK (price >= 0))
- `cost_price` (NUMERIC(12, 2) NOT NULL DEFAULT 0.00 CHECK (cost_price >= 0))
- `colors` (VARCHAR(255))
- `sizes` (VARCHAR(255))
- `tags` (VARCHAR(500))
- `description` (TEXT)
- `active` (BOOLEAN NOT NULL DEFAULT TRUE)
- `version` (BIGINT NOT NULL DEFAULT 0) — *Optimistic locking token (`@Version`)*
- `created_at`, `updated_at` (TIMESTAMP WITH TIME ZONE)

#### `image_blobs` & `item_images`
Normalized, deduplicated media storage.
- `image_blobs`:
  - `id` (BIGSERIAL PRIMARY KEY)
  - `sha256_hash` (CHAR(64) NOT NULL UNIQUE) — *Deduplication key*
  - `data` (BYTEA NOT NULL)
  - `content_type` (VARCHAR(64) NOT NULL)
  - `byte_size` (INTEGER NOT NULL)
  - `created_at` (TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP)
- `item_images`:
  - `id` (BIGSERIAL PRIMARY KEY)
  - `item_id` (BIGINT NOT NULL REFERENCES items(id) ON DELETE CASCADE)
  - `blob_id` (BIGINT NOT NULL REFERENCES image_blobs(id))
  - `is_primary` (BOOLEAN NOT NULL DEFAULT FALSE)
  - `display_order` (INTEGER NOT NULL DEFAULT 0)

#### `warehouses` & `inventory`
Multi-location stock tracking.
- `warehouses`:
  - `id` (BIGSERIAL PRIMARY KEY)
  - `name` (VARCHAR(128) NOT NULL UNIQUE)
  - `code` (VARCHAR(32) NOT NULL UNIQUE)
  - `address` (TEXT)
  - `active` (BOOLEAN NOT NULL DEFAULT TRUE)
- `inventory`:
  - `id` (BIGSERIAL PRIMARY KEY)
  - `item_id` (BIGINT NOT NULL REFERENCES items(id))
  - `warehouse_id` (BIGINT NOT NULL REFERENCES warehouses(id))
  - `quantity_on_hand` (INTEGER NOT NULL DEFAULT 0 CHECK (quantity_on_hand >= 0))
  - `quantity_reserved` (INTEGER NOT NULL DEFAULT 0 CHECK (quantity_reserved >= 0))
  - `updated_at` (TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP)
  - *Unique Constraint*: `UNIQUE(item_id, warehouse_id)`

#### `sales` & `sale_items`
Fulfillment and order ledger.
- `sales`:
  - `id` (BIGSERIAL PRIMARY KEY)
  - `invoice_number` (VARCHAR(64) NOT NULL UNIQUE) — *Generated via `ficcado_invoice_seq`*
  - `customer_id` (BIGINT)
  - `customer_email` (VARCHAR(255) NOT NULL)
  - `customer_name` (VARCHAR(255))
  - `customer_phone` (VARCHAR(32))
  - `shipping_address` (TEXT NOT NULL)
  - `total_amount` (NUMERIC(12, 2) NOT NULL)
  - `status` (VARCHAR(32) NOT NULL) — `PAID`, `PROCESSING`, `SHIPPED`, `DELIVERED`, `CANCELLED`
  - `transaction_id` (VARCHAR(128)) — *Partial unique index: `WHERE transaction_id IS NOT NULL`*
  - `carrier` (VARCHAR(64))
  - `tracking_number` (VARCHAR(128))
  - `created_at`, `updated_at` (TIMESTAMP WITH TIME ZONE)
- `sale_items`:
  - `id` (BIGSERIAL PRIMARY KEY)
  - `sale_id` (BIGINT NOT NULL REFERENCES sales(id) ON DELETE CASCADE)
  - `item_id` (BIGINT NOT NULL REFERENCES items(id))
  - `sku` (VARCHAR(64) NOT NULL)
  - `title` (VARCHAR(255) NOT NULL)
  - `unit_price` (NUMERIC(12, 2) NOT NULL)
  - `quantity` (INTEGER NOT NULL CHECK (quantity > 0))

#### Additional Operational Tables
- `admin_users`: `id`, `username`, `email`, `password_hash`, `role` (`ADMIN`, `MANAGER`, `STAFF`), `active`, `failed_attempts`, `locked_until`, `created_at`.
- `returns`: `id`, `sale_id`, `reason`, `status`, `authorized_by`, `created_at`.
- `refunds`: `id`, `return_id`, `sale_id`, `amount`, `payment_gateway_refund_id`, `status`, `created_at`.
- `replacements`: `id`, `sale_id`, `original_item_id`, `replacement_item_id`, `quantity`, `status`, `created_at`.
- `damaged_products`: `id`, `item_id`, `warehouse_id`, `quantity`, `reason`, `logged_by`, `created_at`.
- `expenses`: `id`, `category`, `amount`, `vendor_id`, `description`, `expense_date`, `created_at`.
- `vendors`: `id`, `name`, `contact_person`, `phone`, `email`, `created_at`.
- `reviews`: `id`, `item_id`, `customer_id`, `customer_name`, `rating` (1–5), `title`, `comment`, `is_approved`, `created_at`.
- `keep_notes`: `id`, `title`, `content`, `color`, `pinned`, `author_id`, `created_at`, `updated_at`.
- `logs`: `id`, `action`, `actor`, `entity_type`, `entity_id`, `details`, `ip_address`, `created_at`.

---

## 3. Website-Data Backend Schema (`ficcado_website_data`)

### 3.1 Customer Authentication & Profiles
- `customer_accounts`:
  - `id` (BIGSERIAL PRIMARY KEY)
  - `email` (VARCHAR(255) NOT NULL UNIQUE)
  - `password_hash` (VARCHAR(255) NOT NULL)
  - `phone_number` (VARCHAR(32))
  - `is_verified` (BOOLEAN NOT NULL DEFAULT FALSE)
  - `status` (VARCHAR(32) NOT NULL DEFAULT 'ACTIVE')
  - `created_at`, `updated_at` (TIMESTAMP WITH TIME ZONE)
- `customer_profiles`:
  - `id` (BIGSERIAL PRIMARY KEY)
  - `customer_id` (BIGINT NOT NULL UNIQUE REFERENCES customer_accounts(id) ON DELETE CASCADE)
  - `first_name` (VARCHAR(128))
  - `last_name` (VARCHAR(128))
  - `avatar_url` (VARCHAR(512))
  - `preferences` (JSONB)
- `addresses`:
  - `id` (BIGSERIAL PRIMARY KEY)
  - `customer_id` (BIGINT NOT NULL REFERENCES customer_accounts(id) ON DELETE CASCADE)
  - `address_type` (VARCHAR(32) DEFAULT 'SHIPPING')
  - `recipient_name` (VARCHAR(128) NOT NULL)
  - `line1` (VARCHAR(255) NOT NULL)
  - `line2` (VARCHAR(255))
  - `city` (VARCHAR(128) NOT NULL)
  - `state` (VARCHAR(128) NOT NULL)
  - `postal_code` (VARCHAR(32) NOT NULL)
  - `country` (VARCHAR(64) NOT NULL DEFAULT 'India')
  - `is_default` (BOOLEAN NOT NULL DEFAULT FALSE)

### 3.2 Carts & Wishlists
- `carts` & `cart_items`:
  - `carts`: `id` (BIGSERIAL PRIMARY KEY), `customer_id` (BIGINT UNIQUE REFERENCES customer_accounts(id) ON DELETE CASCADE), `updated_at` (TIMESTAMP WITH TIME ZONE).
  - `cart_items`: `id` (BIGSERIAL PRIMARY KEY), `cart_id` (BIGINT NOT NULL REFERENCES carts(id) ON DELETE CASCADE), `item_id` (BIGINT NOT NULL), `sku` (VARCHAR(64) NOT NULL), `quantity` (INTEGER NOT NULL CHECK (quantity > 0)), `created_at` (TIMESTAMP WITH TIME ZONE).
- `wishlists` & `wishlist_items`:
  - `wishlists`: `id` (BIGSERIAL PRIMARY KEY), `customer_id` (BIGINT UNIQUE REFERENCES customer_accounts(id) ON DELETE CASCADE), `created_at` (TIMESTAMP WITH TIME ZONE).
  - `wishlist_items`: `id` (BIGSERIAL PRIMARY KEY), `wishlist_id` (BIGINT NOT NULL REFERENCES wishlists(id) ON DELETE CASCADE), `item_id` (BIGINT NOT NULL), `created_at` (TIMESTAMP WITH TIME ZONE). *Constraint*: `UNIQUE(wishlist_id, item_id)`.
- `password_reset_tokens`:
  - `id` (BIGSERIAL PRIMARY KEY)
  - `customer_id` (BIGINT NOT NULL REFERENCES customer_accounts(id) ON DELETE CASCADE)
  - `token_hash` (CHAR(64) NOT NULL UNIQUE)
  - `expires_at` (TIMESTAMP WITH TIME ZONE NOT NULL)
  - `used` (BOOLEAN NOT NULL DEFAULT FALSE)

---

## 4. Payment Gateway Schema (`ficcado_payment`)

### 4.1 Payment Orders & Transactions
- `payment_orders`:
  - `id` (BIGSERIAL PRIMARY KEY)
  - `merchant_order_id` (VARCHAR(64) NOT NULL UNIQUE) — *Internal tracking identifier*
  - `razorpay_order_id` (VARCHAR(64) NOT NULL UNIQUE) — *External Razorpay identifier*
  - `customer_id` (BIGINT)
  - `amount` (NUMERIC(12, 2) NOT NULL)
  - `currency` (VARCHAR(8) NOT NULL DEFAULT 'INR')
  - `status` (VARCHAR(32) NOT NULL) — `CREATED`, `ATTEMPTED`, `PAID`, `FAILED`, `REFUNDED`
  - `created_at`, `updated_at` (TIMESTAMP WITH TIME ZONE)
- `payment_transactions`:
  - `id` (BIGSERIAL PRIMARY KEY)
  - `payment_order_id` (BIGINT NOT NULL REFERENCES payment_orders(id))
  - `razorpay_payment_id` (VARCHAR(64) NOT NULL UNIQUE)
  - `razorpay_signature` (VARCHAR(255) NOT NULL)
  - `payment_method` (VARCHAR(32))
  - `status` (VARCHAR(32) NOT NULL)
  - `raw_payload` (JSONB)
  - `created_at` (TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP)

### 4.2 Transactional Outbox & Distributed Locks
- `payment_outbox`:
  - `id` (BIGSERIAL PRIMARY KEY)
  - `event_type` (VARCHAR(64) NOT NULL) — e.g. `PAYMENT_CAPTURED`, `PAYMENT_REFUNDED`
  - `aggregate_type` (VARCHAR(64) NOT NULL DEFAULT 'PAYMENT_ORDER')
  - `aggregate_id` (VARCHAR(64) NOT NULL)
  - `payload` (JSONB NOT NULL)
  - `status` (VARCHAR(32) NOT NULL DEFAULT 'PENDING') — `PENDING`, `PUBLISHED`, `FAILED`
  - `retry_count` (INTEGER NOT NULL DEFAULT 0)
  - `created_at`, `processed_at` (TIMESTAMP WITH TIME ZONE)
- `shedlock`:
  - `name` (VARCHAR(64) PRIMARY KEY)
  - `lock_until` (TIMESTAMP WITH TIME ZONE NOT NULL)
  - `locked_at` (TIMESTAMP WITH TIME ZONE NOT NULL)
  - `locked_by` (VARCHAR(255) NOT NULL)

---

## 5. Flyway Migration Policy

All database changes follow strict enterprise migration standards:
1. **Numbered Migrations (`V{number}__{description}.sql`)**:
   - Numbering is sequential and strictly monotonically increasing (`V1`, `V2`, `V3`, ...).
   - Applied migrations are immutable. Never modify, rename, or delete an existing migration file after it has been executed in any environment.
2. **Schema Separation**:
   - Each service executes Flyway against its dedicated schema configured via `spring.flyway.default-schema`.
   - Migration history tables (`flyway_schema_history`) are isolated inside each schema.
3. **Rollback & Evolution Strategy**:
   - Database rollbacks must be forward-rolling migrations (`V{next}__revert_*.sql`).
   - Non-destructive evolution: new columns must be nullable or provide explicit DEFAULT expressions.
4. **Idempotency & Checksum Verification**:
   - Flyway validates checksums on every application startup. Any manual modification of a tracked script causes a startup validation failure.
