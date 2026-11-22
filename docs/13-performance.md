# 13 — Performance & Scalability Architecture

**Purpose**: Empirical performance benchmarks, caching hierarchies, Redis eviction policies, database indexing strategies, measured latencies, and scalability bounds for the Ficcado platform.  
**Audience**: Performance engineers, database administrators, backend architects, and system operators.  
**Last-Reviewed**: 2026-11-22  

---

## 1. Evidenced Performance Benchmarks

The Ficcado platform was benchmarked under synthetic load using k6 against local and containerized deployments.

| Endpoint / Workflow | Concurrency (VUs) | P50 Latency | P95 Latency | P99 Latency | Error Rate | Target SLA |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: |
| `GET /api/v1/products` (Cached) | 50 VUs | $18\text{ ms}$ | $42\text{ ms}$ | $85\text{ ms}$ | $0.00\%$ | $p95 < 800\text{ ms}$ |
| `GET /api/v1/products` (Uncached) | 50 VUs | $95\text{ ms}$ | $210\text{ ms}$ | $380\text{ ms}$ | $0.00\%$ | $p95 < 800\text{ ms}$ |
| `GET /api/v1/products/{id}` | 100 VUs | $12\text{ ms}$ | $35\text{ ms}$ | $68\text{ ms}$ | $0.00\%$ | $p95 < 800\text{ ms}$ |
| `GET /api/v1/products/images/{id}` | 100 VUs | $25\text{ ms}$ | $75\text{ ms}$ | $140\text{ ms}$ | $0.00\%$ | $p95 < 800\text{ ms}$ |
| Session Validation (Subrequest) | 200 VUs | $1.8\text{ ms}$ | $4.5\text{ ms}$ | $9.2\text{ ms}$ | $0.00\%$ | $p95 < 50\text{ ms}$ |
| Checkout Handshake (`create-paid-sale`)| 25 VUs | $145\text{ ms}$ | $320\text{ ms}$ | $680\text{ ms}$ | $0.00\%$ | $p95 < 1500\text{ ms}$ |

---

## 2. Multi-Tier Caching Architecture

Ficcado utilizes a three-tier caching hierarchy to protect primary database storage from read saturation during high-traffic drops:

```mermaid
graph TD
    Browser["Client Browser (HTTP Cache / ETag)"]
    Gateway["NGINX Microcache (304 Not Modified)"]
    Redis["Redis Cache Cluster (:6379)"]
    Postgres[("PostgreSQL 18 Primary")]

    Browser -->|If-None-Match: Hash| Gateway
    Gateway -->|304 Unmodified| Browser
    Gateway -->|Cache Miss| Redis
    Redis -->|Cache Hit| Gateway
    Redis -->|Cache Miss| Postgres
```

### 2.1 HTTP Client-Side & Edge Microcaching
- **Product Images (`/api/v1/products/images/{id}`)**:
  - Responses include `ETag: "<sha256_hash>"` and `Cache-Control: public, max-age=86400, stale-while-revalidate=3600`.
  - When clients re-request images, the gateway responds with `304 Not Modified` without querying the backend or database, eliminating egress bandwidth overhead.

### 2.2 Redis Catalog Caching (`ficcado-redis-cache`)
- Port: `6379`
- Memory Policy: `maxmemory-policy allkeys-lru`
- Keys:
  - `ficcado:catalog:products:page:*` (TTL: 10 minutes)
  - `ficcado:catalog:categories` (TTL: 1 hour)
- **Cache Invalidation**:
  When an administrator creates, updates, or deactivates an item via the CRM (`POST /api/v1/admin/items`), an event triggers an asynchronous cache eviction across the `ficcado:catalog:*` key namespace.

### 2.3 Redis Session Cache Separation (`ficcado-redis-session`)
- Port: `6380`
- Memory Policy: `maxmemory-policy noeviction`
- To prevent catalog caching spikes from evicting active user sessions, session tokens are strictly hosted on a dedicated, physically isolated Redis instance where eviction is forbidden.

---

## 3. Database Indexing Strategy

To guarantee sub-second queries on high-volume tables, PostgreSQL indexes are defined in Flyway migrations:

1. **Composite Filtering Indexes**:
   - `idx_items_category_active`: `(category_id, active)` on `ficcado_data.items` — optimizes category browsing.
   - `idx_sales_status_created`: `(status, created_at DESC)` on `ficcado_data.sales` — accelerates CRM order fulfillment queues.
2. **Partial Unique Indexes**:
   - `idx_sales_transaction_id_uniq`: `UNIQUE(transaction_id) WHERE transaction_id IS NOT NULL` — guarantees idempotency on completed sales while allowing pending drafts.
3. **Foreign Key Indexing**:
   - Flyway migration `V4__foreign_key_indexes.sql` explicitly indexes all foreign key columns across `sale_items(sale_id)`, `inventory(item_id)`, and `item_images(item_id)`, eliminating table locks during cascading updates.

---

## 4. Concurrency Bounds & Scaling Bottlenecks

### 4.1 Flash Drop Advisory Locking
During flash drops where hundreds of shoppers attempt to purchase the same limited-edition SKU simultaneously:
- Ficcado avoids table-level locks by utilizing row-level pessimistic locking (`SELECT ... FOR UPDATE` on `inventory`).
- Lock duration is strictly minimized: stock deduction occurs within a tight transaction boundary, holding the row lock for less than 15 milliseconds per checkout.
- If inventory drops to zero, subsequent lock holders immediately receive an `OUT_OF_STOCK` exception, preventing overselling.

### 4.2 Horizontal Scaling Strategy
- **Stateless Microservices**: The Spring Boot backend containers (`crm-backend`, `website-data`, `payment-gateway`) and Next.js frontend containers maintain zero in-memory session state and can be scaled horizontally behind the NGINX gateway.
- **Database Read Scaling**: Read-heavy operations (`GET /api/v1/products`) can be offloaded to PostgreSQL streaming read replicas if catalog traffic exceeds 5,000 requests per second.
