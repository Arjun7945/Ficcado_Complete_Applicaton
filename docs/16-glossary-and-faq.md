# 16 — Technical Glossary & Frequently Asked Questions (FAQ)

**Purpose**: Master glossary of platform terminology, architectural concepts, business domain definitions, and an FAQ guide for common development and operational challenges across the Ficcado platform.  
**Audience**: All software engineers, product managers, support personnel, and system operators.  
**Last-Reviewed**: 2026-11-22  

---

## 1. Domain & Technical Glossary

### Brand & Product
- **Ficcado**: The enterprise digital commerce and operations platform. Strictly spelled with double 'c' (**F-i-c-c-a-d-o**). All single-c variants, phonetic corruptions, and legacy abbreviations are invalid.
- **Flash Drop**: A high-concurrency event where limited-edition streetwear inventory is released simultaneously to thousands of shoppers, demanding sub-millisecond stock checks and pessimistic locking.
- **SKU (Stock Keeping Unit)**: Unique alphanumeric identifier assigned to each individual size and color variant of a product (e.g. `HOOD-BLK-OVR-L`).

### Architecture & Security
- **Ambient Cookie**: A secure cookie (`FICCADOSESSID`) configured with `HttpOnly`, `SameSite=Lax`, and `Secure` attributes that is automatically sent by the browser with each HTTP request to the origin, inaccessible to JavaScript.
- **Sliding Session**: A session expiration mechanism where the inactivity countdown (30 minutes) resets upon each valid request, up to an absolute hard cap (24 hours).
- **Subrequest Authentication (`auth_request`)**: An NGINX reverse-proxy pattern where incoming client requests to protected routes trigger an internal subrequest to validate credentials before forwarding traffic downstream.
- **Transactional Outbox**: An architectural pattern where database mutations and corresponding event payloads are written atomically within the same database transaction, ensuring guaranteed message delivery to brokers like RabbitMQ.
- **ShedLock**: A distributed lock mechanism storing active lock records in PostgreSQL (`shedlock` table) to prevent multiple backend container replicas from running duplicate scheduled tasks.
- **Advisory Lock**: A PostgreSQL application-level locking primitive (`pg_advisory_xact_lock`) used to serialize concurrent operations on specific business resources (e.g., checkout transactions).

---

## 2. Frequently Asked Questions (FAQ)

### Authentication & Sessions

#### Q1: Why does my API request fail with `401 Unauthorized` even after logging in?
**Answer**:
Check the following:
1. Ensure your HTTP client sends credentials with the request (`credentials: 'same-origin'` or `credentials: 'include'`).
2. If accessing via Postman or curl, verify that the `FICCADOSESSID` cookie is attached in the `Cookie` header.
3. Check if the session has expired: the sliding window is 30 minutes of idle inactivity, and absolute session lifetime is 24 hours.

#### Q2: How do I add or seed a new admin account if I cannot access the CRM web portal?
**Answer**:
You can seed an admin account directly using Flyway or the PostgreSQL CLI:
```bash
docker exec -it ficcado-postgres psql -U postgres -d ficcado_data -c "
INSERT INTO ficcado_data.admin_users (username, email, password_hash, role, active)
VALUES ('superadmin', 'admin@ficcado.com', '\$2a\$12\$e8z...', 'ADMIN', true)
ON CONFLICT (username) DO NOTHING;
"
```
Ensure the password hash is generated with BCrypt (cost factor 12).

---

### Payments & Checkout

#### Q3: Why is an order status `ATTEMPTED` in the database when the customer says they paid?
**Answer**:
When a shopper pays inside the Razorpay modal, the front-channel redirect (`POST /api/v1/payments/verify`) updates the order to `PAID`. If the customer closed their browser tab immediately before the callback executed:
1. Razorpay's asynchronous webhook (`payment.captured`) will arrive at `POST /api/v1/payments/webhook` within seconds and automatically transition the order to `PAID`.
2. If webhooks are delayed, the reconciliation scheduler runs every 10 minutes to query the Razorpay REST API for any orders in `ATTEMPTED` status older than 5 minutes and reconcile them.

#### Q4: What happens if RabbitMQ is temporarily down when a payment succeeds?
**Answer**:
Due to the **Transactional Outbox Pattern**, the payment is already committed and safe:
1. The outbox record remains in `payment_outbox` with `status = 'PENDING'`.
2. The synchronous internal RPC (`create-paid-sale`) guarantees that stock is deducted and the sale record exists in CRM.
3. Once RabbitMQ recovers, the outbox poller automatically publishes the pending message with at-least-once delivery semantics.

---

### Operations & Media

#### Q5: Why are product images served from `/api/v1/products/images/{id}` instead of an Amazon S3 bucket?
**Answer**:
As documented in [ADR-002](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/15-decisions.md#adr-002-normalized-database-blob-image-storage-with-sha-256-deduplication), storing normalized binary BLOBs directly in PostgreSQL with SHA-256 deduplication eliminates external cloud dependencies, prevents disk directory traversal vulnerabilities, and ensures that database backups (`pg_dump`) contain 100% of the media atomically. Aggressive HTTP `ETag` and NGINX microcaching ensure sub-millisecond delivery for repeat requests.

#### Q6: How do I test the full stack locally with production profiles enabled?
**Answer**:
1. Generate production environment configurations:
   ```bash
   powershell -File .\scripts\generate-env.ps1
   ```
2. Run docker compose:
   ```bash
   cd infra && docker compose up -d
   ```
3. The Spring Boot containers will validate that all generated secrets meet entropy criteria and boot successfully.
