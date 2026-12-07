# 15 — Architectural Decision Records (ADR)

**Purpose**: Historical record of key architectural choices, context, trade-offs, and design rationale across the Ficcado platform.  
**Audience**: Software architects, engineering leads, and future maintainers.  
**Last-Reviewed**: 2026-11-22  

---

## Index of Architectural Decisions

1. [ADR-001: 30-Minute Sliding / 24-Hour Absolute Session Limits](#adr-001-30-minute-sliding--24-hour-absolute-session-limits)
2. [ADR-002: Normalized Database BLOB Image Storage with SHA-256 Deduplication](#adr-002-normalized-database-blob-image-storage-with-sha-256-deduplication)
3. [ADR-003: Server-Side Cart Synchronization for Authenticated Shoppers](#adr-003-server-side-cart-synchronization-for-authenticated-shoppers)
4. [ADR-004: 15-Second Hard SLA Timeout on Synchronous `create-paid-sale` RPC](#adr-004-15-second-hard-sla-timeout-on-synchronous-create-paid-sale-rpc)
5. [ADR-005: Separation of Redis Clusters into Session and Cache Instances](#adr-005-separation-of-redis-clusters-into-session-and-cache-instances)
6. [ADR-006: Transactional Outbox Pattern with RabbitMQ for Payment Events](#adr-006-transactional-outbox-pattern-with-rabbitmq-for-payment-events)

---

## ADR-001: 30-Minute Sliding / 24-Hour Absolute Session Limits

### Context
E-commerce applications balance customer shopping convenience with checkout security. Long-lived sessions expose shoppers on shared devices to account hijacking, while short rigid timeouts frustrate active users who are actively browsing.

### Decision
Implement a dual-window session model:
1. **Idle Sliding Window**: Set to 30 minutes. Every valid request resets the 30-minute TTL.
2. **Absolute Hard Cap**: Set to 24 hours from initial authentication. Regardless of continuous activity, the session terminates after 24 hours.

### Consequences
- **Positive**: Active shoppers browsing products are never abruptly logged out. Abandoned browser tabs expire safely within 30 minutes. Stolen session tokens become completely useless after 24 hours.
- **Negative**: Requires maintaining two timestamps (`created_at` and `absolute_expires_at`) in Redis session hashes.

---

## ADR-002: Normalized Database BLOB Image Storage with SHA-256 Deduplication

### Context
In earlier iterations, product images were uploaded directly to local server disk directories (`/var/uploads/`). This created path traversal risks, prevented multi-container horizontal scaling, and required synchronizing disks across instances. External S3 object storage was considered, but introduced external cloud dependencies, billing complexity, and network latency for local deployments.

### Decision
Store product images directly in PostgreSQL as binary BLOBs (`BYTEA`) within a normalized `image_blobs` table, deduplicated by the SHA-256 hash of their contents:
1. When an image is uploaded, compute `SHA-256(file_bytes)`.
2. Check if a blob with that hash already exists. If yes, reuse `blob_id`.
3. If no, insert binary data and MIME type into `image_blobs`.
4. Serve images via `/api/v1/products/images/{id}` with client-side caching headers (`ETag`, `Cache-Control`).

### Consequences
- **Positive**:
  - Image backups are 100% atomic with database snapshots (`pg_dump`).
  - Zero disk path traversal attack surfaces.
  - Automatic deduplication saves significant storage when the same image is reused across color variants.
  - Multi-container instances read images without network file shares.
- **Negative**:
  - PostgreSQL database dump size increases with media volume.
  - Solved by implementing aggressive HTTP caching (`Cache-Control: public, max-age=86400`) and NGINX microcaching so the database is rarely queried for repeat views.

---

## ADR-003: Server-Side Cart Synchronization for Authenticated Shoppers

### Context
Maintaining carts strictly in browser `localStorage` causes shoppers to lose their cart contents when switching devices (e.g., from mobile Instagram browser to laptop desktop). Maintaining carts strictly in database tables causes unnecessary database writes for anonymous unauthenticated visitors.

### Decision
Adopt a hybrid cart model:
- **Guests**: Unauthenticated visitors store items in client `localStorage`.
- **Authenticated Customers**: Upon logging in, client submits `localStorage` cart items to `/api/v1/cart/merge`.
- Once authenticated, all cart mutations write directly to `carts` and `cart_items` in PostgreSQL, backed by the customer's account.

### Consequences
- **Positive**: Seamless cross-device shopping experience. Anonymous traffic generates zero database overhead.
- **Negative**: Client code must handle cart merge reconciliation upon login.

---

## ADR-004: 15-Second Hard SLA Timeout on Synchronous `create-paid-sale` RPC

### Context
When Razorpay confirms a payment, the Payment Gateway calls the CRM backend to deduct warehouse inventory and create the formal order record. If the CRM backend is under heavy load or acquiring database row locks, the HTTP connection could hang indefinitely, leaving the user with a spinning checkout modal.

### Decision
Impose a strict 15-second client-side timeout on the synchronous `POST /internal/v1/sales/create-paid-sale` HTTP call:
- If the call succeeds within 15 seconds, the user sees immediate order confirmation.
- If the call exceeds 15 seconds or fails with network timeout, the Payment Gateway relies on the **Transactional Outbox & RabbitMQ** fallback: the payment is already captured, and RabbitMQ will deliver the `payment.completed` event to the CRM backend asynchronously.

### Consequences
- **Positive**: Eliminates browser connection hangs and provides resilient eventual consistency.
- **Negative**: Requires idempotent deduplication via `sales.transaction_id` unique index to handle cases where the CRM committed but timed out responding.

---

## ADR-005: Separation of Redis Clusters into Session and Cache Instances

### Context
Running catalog caching (product listings, categories) and user sessions in a single Redis instance creates catastrophic failure modes: under heavy traffic spikes, cache insertions could trigger memory eviction (`allkeys-lru`), evicting active customer shopping sessions.

### Decision
Physically separate Redis into two dedicated containers:
1. **`ficcado-redis-session` (Port 6380)**: Configured with `maxmemory-policy noeviction`. Session data is never evicted.
2. **`ficcado-redis-cache` (Port 6379)**: Configured with `maxmemory-policy allkeys-lru`. Used exclusively for temporary catalog data that can be safely discarded when RAM is constrained.

### Consequences
- **Positive**: Complete isolation of session security from catalog traffic surges.
- **Negative**: Requires maintaining two separate Redis host configurations in environment files.

---

## ADR-006: Transactional Outbox Pattern with RabbitMQ for Payment Events

### Context
Dual-write problems occur when an application attempts to write to a relational database and publish to a message broker in the same transaction. If the broker is unreachable or the application crashes between writes, events are lost, causing inconsistencies between payments and fulfillment.

### Decision
Implement the Transactional Outbox Pattern:
1. The payment status update and outbox event (`payment_outbox`) are committed atomically in the same PostgreSQL transaction.
2. An asynchronous scheduler (guarded by ShedLock) polls pending events from `payment_outbox` and publishes them to RabbitMQ exchange `ficcado.payments.exchange`.
3. Upon confirmation from RabbitMQ, the outbox record is marked `PUBLISHED`.

### Consequences
- **Positive**: Guaranteed at-least-once message delivery even during broker restarts or network partitions.
- **Negative**: Consumers must be idempotent to handle potential duplicate message deliveries.

---

## ADR-007: CRM Database Hosted in Docker PostgreSQL (Host PostgreSQL Dependency Removed)

### Context
The CRM backend (`ficcado_data`) was the only service still bound to a PostgreSQL server installed natively on the developer's machine (`localhost:5432`, superuser `postgres`), while Website-Data and Payment used the Docker `ficcado-postgres` container. This made environments non-reproducible (a fresh machine could not run the CRM), granted the CRM superuser privileges, and caused start-up failures whenever the host password was unknown.

### Decision
1. `ficcado_data` is provisioned in the Docker `ficcado-postgres` container (host port `5433`) by the idempotent `infra/postgres/init/01-create-databases.sh`, owned by a dedicated least-privilege role `ficcado_crm_user` (`CRM_DB_NAME` / `CRM_DB_USER` / `CRM_DB_PASSWORD`).
2. The CRM `application.yaml` defaults, env templates and `scripts/generate-env.*` target `localhost:5433` / `ficcado_crm_user` with a dedicated generated secret (`CHANGE_ME_CRM_DB_PASSWORD`).
3. The schema is built by Flyway (V1–V7) on an empty database; no data was carried over from the host instance (2026-12-07 decision: start fresh).
4. The host PostgreSQL instance is left untouched and can be decommissioned by its owner.

### Consequences
- **Positive**: `docker compose up -d` provides every service database; consistent least-privilege roles across all three backends; no machine-specific prerequisites.
- **Negative**: Existing Docker volumes created before this change need a one-time re-run of the init script (see Operations Runbook §4.0). Any data that lived only in the host `ficcado_data` is not migrated.
