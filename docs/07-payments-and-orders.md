# 07 — Payments, Orders & Fulfillment Architecture

**Purpose**: Technical architecture of Ficcado's payment processing pipeline, Razorpay checkout integration, cryptographic signature verification, order state machine, idempotency controls, Transactional Outbox pattern, and asynchronous RabbitMQ event processing.  
**Audience**: Backend software engineers, payment integration engineers, operations teams, and auditors.  
**Last-Reviewed**: 2026-11-22  

---

## 1. End-to-End Payment & Order Pipeline

The Ficcado checkout architecture coordinates the Storefront Frontend, Edge Gateway, Payment Gateway microservice, CRM Inventory system, and RabbitMQ message broker. It prevents double-charges, inventory over-allocation, and race conditions during high-volume apparel drops.

```mermaid
sequenceDiagram
    autonumber
    actor Customer as Shopper
    participant Storefront as Storefront (:3000)
    participant Gateway as NGINX Gateway (:8000)
    participant PaymentGW as Payment Gateway (:8083)
    participant Razorpay as Razorpay API
    participant CRM as CRM Backend (:8082)
    participant RabbitMQ as RabbitMQ (:5672)

    Note over Customer,Razorpay: 1. Order Initialization
    Customer->>Storefront: Click "Place Order & Pay"
    Storefront->>Gateway: POST /api/v1/payments/create-order
    Gateway->>PaymentGW: Forward order creation
    PaymentGW->>Razorpay: API: /v1/orders (amount, currency, receipt)
    Razorpay-->>PaymentGW: 200 OK (razorpay_order_id)
    PaymentGW->>PaymentGW: INSERT INTO payment_orders (status: CREATED)
    PaymentGW-->>Storefront: Return razorpay_order_id & amount
    Storefront->>Customer: Launch Razorpay Modal

    Note over Customer,Razorpay: 2. Customer Payment & Verification
    Customer->>Razorpay: Authorize Payment (Card/UPI/NetBanking)
    Razorpay-->>Storefront: Callback (payment_id, order_id, signature)
    Storefront->>Gateway: POST /api/v1/payments/verify
    Gateway->>PaymentGW: Forward verification payload
    PaymentGW->>PaymentGW: HMAC-SHA256 Signature Verification
    PaymentGW->>PaymentGW: Begin DB Transaction: UPDATE payment_orders SET status='PAID'
    PaymentGW->>PaymentGW: INSERT INTO payment_outbox (event: PAYMENT_CAPTURED)
    PaymentGW->>PaymentGW: Commit DB Transaction
    
    Note over PaymentGW,CRM: 3. Synchronous / Resilient Fulfillment Handshake
    PaymentGW->>CRM: POST /internal/v1/sales/create-paid-sale (15s SLA)
    CRM->>CRM: Pessimistic Lock on Inventory (Deduct on-hand)
    CRM->>CRM: Generate Invoice Number (ficcado_invoice_seq)
    CRM->>CRM: INSERT INTO sales, sale_items
    CRM-->>PaymentGW: 200 OK (saleId, invoiceNumber)
    PaymentGW-->>Storefront: 200 OK (Order Success & Receipt)

    Note over PaymentGW,RabbitMQ: 4. Asynchronous Outbox Relay & Notifications
    PaymentGW->>RabbitMQ: Publish: ficcado.payments.exchange (payment.captured)
    RabbitMQ->>CRM: Message: Sync sales record & audit log
    RabbitMQ->>Storefront: Message: Push order confirmation notification
```

---

## 2. Razorpay Integration & Verification Details

### 2.1 Order Creation (`POST /api/v1/payments/create-order`)
1. Storefront submits customer address and items to Payment Gateway.
2. The gateway calculates the total in paise (INR $\times 100$) to eliminate floating-point rounding errors.
3. Requests an order from Razorpay REST API (`POST https://api.razorpay.com/v1/orders`) using Basic Auth credentials.
4. Persists the order in `payment_orders` with unique `merchant_order_id` and external `razorpay_order_id`.

### 2.2 Cryptographic Signature Verification
When the user completes payment, Razorpay's modal provides three tokens:
- `razorpay_order_id`
- `razorpay_payment_id`
- `razorpay_signature`

The backend verifies the signature using HMAC-SHA256:
$$\text{payload} = \text{razorpay\_order\_id} + "|" + \text{razorpay\_payment\_id}$$
$$\text{expected\_signature} = \text{HexEncode}(\text{HMAC\_SHA256}(\text{payload}, \text{RAZORPAY\_KEY\_SECRET}))$$

Verification uses `MessageDigest.isEqual` to perform a constant-time comparison, neutralizing timing attack vulnerabilities. If the comparison passes, the order transitions to `PAID`.

---

## 3. Order & Payment State Machine

```mermaid
stateDiagram-v2
    [*] --> CREATED: User clicks checkout
    CREATED --> ATTEMPTED: Razorpay modal opened
    ATTEMPTED --> PAID: Signature verified or Webhook captured
    ATTEMPTED --> FAILED: Card declined or user dismissed
    PAID --> PROCESSING: CRM confirms sale created
    PROCESSING --> SHIPPED: Warehouse dispatches package
    SHIPPED --> DELIVERED: Courier confirms delivery
    PAID --> REFUNDED: Admin authorizes return/refund
    CREATED --> CANCELLED: Timeout after 30 minutes
```

### State Definitions
- **`CREATED`**: Order initialized in database; waiting for Razorpay checkout launch.
- **`ATTEMPTED`**: Payment modal opened; customer attempting authorization.
- **`PAID`**: Funds captured by Razorpay; cryptographic signature verified.
- **`PROCESSING`**: Inventory allocated; packing slip and invoice generated in CRM.
- **`SHIPPED`**: Courier partner assigned; tracking number attached.
- **`DELIVERED`**: Final delivery confirmation recorded.
- **`REFUNDED`**: Customer return approved; funds refunded via Razorpay Refund API.
- **`FAILED` / `CANCELLED`**: Payment aborted, card error, or session timeout.

---

## 4. Idempotency & Concurrency Guarantees

### 4.1 Unique Constraints & Transaction ID De-duplication
- The `payment_transactions` table enforces `UNIQUE(razorpay_payment_id)`.
- The `sales` table in the CRM schema enforces a partial unique index on `transaction_id`:
  ```sql
  CREATE UNIQUE INDEX idx_sales_transaction_id_uniq 
  ON ficcado_data.sales(transaction_id) 
  WHERE transaction_id IS NOT NULL;
  ```
  Any duplicate attempt to call `/internal/v1/sales/create-paid-sale` with the same `transaction_id` will trigger a unique constraint violation, returning the existing sale ID without deducting inventory twice.

### 4.2 Webhook vs Front-Channel Race Condition
A common race condition occurs when Razorpay's webhook (`POST /api/v1/payments/webhook`) arrives before the customer's browser completes the front-channel redirect (`POST /api/v1/payments/verify`).
- Ficcado manages this with optimistic and database row locks (`SELECT ... FOR UPDATE` on `payment_orders`).
- Whichever pathway commits first transitions the order from `ATTEMPTED` to `PAID`.
- The subsequent arrival recognizes the `PAID` state, skips re-processing, and returns `200 OK` idempotently.

---

## 5. The Transactional Outbox Pattern & RabbitMQ Relay

To ensure distributed data consistency without distributed two-phase commit (2PC) transactions:

1. **Transactional Insertion**:
   During the payment verification transaction, two records are inserted atomically:
   - `payment_orders` status update to `PAID`.
   - New row in `payment_outbox` containing the serialized event payload (`PAYMENT_CAPTURED`).
2. **Outbox Poller / Publisher**:
   A scheduled Spring task (`PaymentOutboxRelay`) runs periodically (every 1 second) protected by ShedLock:
   ```sql
   SELECT * FROM ficcado_payment.payment_outbox 
   WHERE status = 'PENDING' 
   ORDER BY created_at ASC 
   FOR UPDATE SKIP LOCKED LIMIT 50;
   ```
3. **RabbitMQ Publication**:
   Events are published to the topic exchange:
   - **Exchange**: `ficcado.payments.exchange` (Topic, Durable)
   - **Routing Keys**:
     - `payment.completed`
     - `payment.failed`
     - `payment.refunded`
4. **Queue Bindings & Consumers**:
   - `ficcado.crm.payment-sync.queue`: Subscribed to `payment.completed` to reconcile CRM sales ledgers if internal HTTP RPC timed out.
   - `ficcado.website.notifications.queue`: Subscribed to `payment.completed` to generate customer order confirmation emails and SMS alerts.
5. **Marking Processed**:
   Upon RabbitMQ ACK, the row in `payment_outbox` is updated to `status = 'PUBLISHED'`. If publishing fails, `retry_count` increments with exponential backoff.
