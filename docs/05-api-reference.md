# 05 — REST API Reference

**Purpose**: Exhaustive API specification for all public, customer, internal RPC, and back-office administrative endpoints across the Ficcado platform, detailing HTTP methods, URL paths, parameters, authentication requirements, and payloads.  
**Audience**: Backend and frontend software engineers, mobile developers, and integration partners.  
**Last-Reviewed**: 2026-11-22  

---

## 1. Gateway Routing Architecture

All client requests target the reverse proxy gateway at port `:8000`. The gateway routes requests according to the path prefix:

| Route Pattern | Target Upstream | Auth Requirements |
| :--- | :--- | :--- |
| `/api/v1/products/**` | CRM Backend (`:8082`) | Public (Catalog & Media) |
| `/api/v1/auth/**` | Website-Data Backend (`:8081`) | Public / Customer Session |
| `/api/v1/cart/**` | Website-Data Backend (`:8081`) | Customer Session (`FICCADOSESSID`) |
| `/api/v1/wishlist/**` | Website-Data Backend (`:8081`) | Customer Session (`FICCADOSESSID`) |
| `/api/v1/profile/**` | Website-Data Backend (`:8081`) | Customer Session (`FICCADOSESSID`) |
| `/api/v1/payments/**` | Payment Gateway (`:8083`) | Public / Customer Session |
| `/api/v1/orders/**` | Website-Data / CRM Backend | Customer Session (`FICCADOSESSID`) |
| `/api/v1/admin/**` | CRM Backend (`:8082`) | Admin Session & RBAC |
| `/internal/v1/**` | Internal Backends | Private Network & `X-Gateway-Secret` |

---

## 2. Public Storefront Endpoints

### 2.1 Product Catalog

#### `GET /api/v1/products`
Fetch paginated, filtered product catalog.
- **Auth**: None (Public)
- **Query Parameters**:
  - `page` (integer, default: 0)
  - `size` (integer, default: 20)
  - `category` (string, optional)
  - `sort` (string, e.g. `price,asc`, `price,desc`, `createdAt,desc`)
  - `minPrice`, `maxPrice` (numeric, optional)
  - `tag` (string, optional)
- **Response 200 OK**:
  ```json
  {
    "content": [
      {
        "id": 101,
        "sku": "HOOD-BLK-OVR-L",
        "title": "Ficcado Heavyweight Boxy Hoodie",
        "slug": "ficcado-heavyweight-boxy-hoodie",
        "categoryName": "Hoodies",
        "price": 4999.00,
        "colors": ["Black", "Charcoal"],
        "sizes": ["S", "M", "L", "XL"],
        "primaryImageUrl": "/api/v1/products/images/501",
        "inStock": true
      }
    ],
    "page": 0,
    "size": 20,
    "totalElements": 48,
    "totalPages": 3
  }
  ```

#### `GET /api/v1/products/{id}`
Fetch single product details by identifier or slug.
- **Auth**: None (Public)
- **Response 200 OK**:
  ```json
  {
    "id": 101,
    "sku": "HOOD-BLK-OVR-L",
    "title": "Ficcado Heavyweight Boxy Hoodie",
    "slug": "ficcado-heavyweight-boxy-hoodie",
    "price": 4999.00,
    "description": "500 GSM loopback cotton fleece crafted with drop shoulders.",
    "colors": ["Black", "Charcoal"],
    "sizes": ["S", "M", "L", "XL"],
    "images": [
      {"id": 501, "isPrimary": true, "url": "/api/v1/products/images/501"},
      {"id": 502, "isPrimary": false, "url": "/api/v1/products/images/502"}
    ],
    "inStock": true,
    "availableQuantity": 35
  }
  ```

#### `GET /api/v1/products/images/{id}`
Fetch binary image BLOB with client-side caching headers (`ETag`, `Cache-Control`).
- **Auth**: None (Public)
- **Response 200 OK**: Binary media stream (`image/webp`, `image/png`, or `image/jpeg`).
- **Response 304 Not Modified**: Returned when `If-None-Match` matches image hash.

---

## 3. Customer Authentication & Session Endpoints

### 3.1 Registration & Authentication

#### `POST /api/v1/auth/register`
Register a new customer account.
- **Auth**: None (Rate limited: 5 requests / min / IP)
- **Request Body**:
  ```json
  {
    "email": "customer@ficcado.com",
    "password": "Password#123",
    "firstName": "Alex",
    "lastName": "Vance",
    "phone": "+919876543210"
  }
  ```
- **Response 201 Created**: Sets `Set-Cookie: FICCADOSESSID=...; Path=/; HttpOnly; SameSite=Lax`.

#### `POST /api/v1/auth/login`
Authenticate existing customer.
- **Auth**: None (Rate limited: 10 requests / min / IP)
- **Request Body**:
  ```json
  {
    "email": "customer@ficcado.com",
    "password": "Password#123"
  }
  ```
- **Response 200 OK**: Returns user profile and sets sliding session cookie.

#### `POST /api/v1/auth/logout`
Terminate customer session and invalidate token in Redis.
- **Auth**: Customer Session
- **Response 200 OK**: Clears `FICCADOSESSID` cookie.

#### `GET /api/v1/auth/session`
Validate ambient session cookie and return customer identity.
- **Auth**: Customer Session
- **Response 200 OK**:
  ```json
  {
    "authenticated": true,
    "customerId": 42,
    "email": "customer@ficcado.com",
    "name": "Alex Vance"
  }
  ```
- **Response 401 Unauthorized**: When session cookie is missing or expired.

---

## 4. Cart & Wishlist Endpoints

### 4.1 Server-Side Cart

#### `GET /api/v1/cart`
Retrieve active customer cart.
- **Auth**: Customer Session
- **Response 200 OK**:
  ```json
  {
    "items": [
      {
        "itemId": 101,
        "sku": "HOOD-BLK-OVR-L",
        "title": "Ficcado Heavyweight Boxy Hoodie",
        "price": 4999.00,
        "quantity": 2,
        "totalPrice": 9998.00
      }
    ],
    "subtotal": 9998.00,
    "taxAmount": 0.00,
    "shippingFee": 0.00,
    "grandTotal": 9998.00
  }
  ```

#### `POST /api/v1/cart/items`
Add item SKU to cart.
- **Auth**: Customer Session
- **Request Body**: `{"itemId": 101, "sku": "HOOD-BLK-OVR-L", "quantity": 1}`
- **Response 200 OK**: Updated cart object.

#### `POST /api/v1/cart/merge`
Merge guest `localStorage` items into server cart on post-login hydration.
- **Auth**: Customer Session
- **Request Body**:
  ```json
  {
    "items": [
      {"itemId": 101, "sku": "HOOD-BLK-OVR-L", "quantity": 1},
      {"itemId": 105, "sku": "TEE-WHT-BOX-M", "quantity": 2}
    ]
  }
  ```

---

## 5. Payment & Order Endpoints

### 5.1 Checkout & Razorpay Integration

#### `POST /api/v1/payments/create-order`
Initialize Razorpay payment order for active checkout.
- **Auth**: Customer Session
- **Request Body**:
  ```json
  {
    "shippingAddressId": 12,
    "currency": "INR"
  }
  ```
- **Response 200 OK**:
  ```json
  {
    "razorpayOrderId": "order_EKf345lKjsd98A",
    "merchantOrderId": "FIC-ORD-20261122-8921",
    "amount": 999800,
    "currency": "INR",
    "keyId": "rzp_test_YourKeyHere"
  }
  ```

#### `POST /api/v1/payments/verify`
Verify Razorpay signature after modal completion.
- **Auth**: Customer Session
- **Request Body**:
  ```json
  {
    "razorpayOrderId": "order_EKf345lKjsd98A",
    "razorpayPaymentId": "pay_EKf3928slKdjf",
    "razorpaySignature": "4a5e9b82c89f..."
  }
  ```
- **Response 200 OK**: `{"status": "SUCCESS", "saleId": 8921, "invoiceNumber": "INV-2026-0008921"}`

#### `POST /api/v1/payments/webhook`
Razorpay asynchronous webhook receiver.
- **Auth**: Webhook Signature (`X-Razorpay-Signature` validation)
- **Response 200 OK**: `{"status": "PROCESSED"}`

---

## 6. Internal RPC Endpoints

Protected by internal Docker bridge network and mandatory `X-Gateway-Secret` validation. Direct external access is blocked by NGINX gateway.

### 6.1 Payment-to-CRM Order Fulfillment

#### `POST /internal/v1/sales/create-paid-sale`
Executed by Payment Gateway upon payment signature verification.
- **Headers**: `X-Gateway-Secret: <shared-secret>`
- **Request Body**:
  ```json
  {
    "merchantOrderId": "FIC-ORD-20261122-8921",
    "transactionId": "pay_EKf3928slKdjf",
    "customerId": 42,
    "customerEmail": "customer@ficcado.com",
    "shippingAddress": "123 Fashion Blvd, Indiranagar, Bengaluru, 560038",
    "totalAmount": 9998.00,
    "items": [
      {"itemId": 101, "sku": "HOOD-BLK-OVR-L", "unitPrice": 4999.00, "quantity": 2}
    ]
  }
  ```
- **Response 200 OK**:
  ```json
  {
    "saleId": 8921,
    "invoiceNumber": "INV-2026-0008921",
    "status": "PAID"
  }
  ```
- **Timeout**: 15 seconds SLA with advisory locking.

---

## 7. Back-Office Administrative Endpoints (`/api/v1/admin/**`)

Require an active admin session with proper RBAC roles (`ADMIN`, `MANAGER`, `STAFF`).

| Method | Path | Required Role | Description |
| :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/admin/auth/login` | None | Admin credential login with rate-limit guard. |
| `POST` | `/api/v1/admin/auth/logout` | Any Admin | Terminate admin session. |
| `GET` | `/api/v1/admin/items` | Staff | List all items (including inactive/drafts). |
| `POST` | `/api/v1/admin/items` | Manager | Create new product catalog entry. |
| `PUT` | `/api/v1/admin/items/{id}` | Manager | Update product item (enforces `@Version`). |
| `POST` | `/api/v1/admin/images/upload` | Manager | Upload media BLOB (computes SHA-256). |
| `GET` | `/api/v1/admin/inventory` | Staff | Multi-warehouse stock level report. |
| `POST` | `/api/v1/admin/inventory/adjust` | Manager | Reconcile warehouse stock count. |
| `POST` | `/api/v1/admin/inventory/transfer` | Manager | Transfer inventory between warehouses. |
| `GET` | `/api/v1/admin/sales` | Staff | Query sales orders with status filters. |
| `PUT` | `/api/v1/admin/sales/{id}/status` | Staff | Advance order status (`SHIPPED`, etc.). |
| `POST` | `/api/v1/admin/returns` | Staff | Log customer return request. |
| `POST` | `/api/v1/admin/refunds` | Manager | Execute Razorpay refund transaction. |
| `GET` | `/api/v1/admin/reports/sales` | Admin | Revenue, COGS, and profit analytics. |
| `GET` | `/api/v1/admin/logs` | Admin | Query immutable system audit logs. |
