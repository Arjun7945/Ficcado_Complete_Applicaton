# 02 — System Architecture & Request Flows

**Purpose**: Technical architecture specification detailing services, networking, communication boundaries, and request flows.  
**Audience**: Backend engineers, frontend engineers, infrastructure leads, and security auditors.  
**Last-Reviewed**: 2026-11-22  

---

## 1. System Topology & Network Architecture

Ficcado is architected as a set of decoupled microservices fronted by an NGINX API Gateway, supported by dedicated PostgreSQL databases, Redis in-memory data structures, and a RabbitMQ message broker.

```mermaid
flowchart TD
    subgraph Public Internet
        Browser[Client Browser]
        AdminBrowser[Admin Browser]
        RazorpayWebhook[Razorpay Webhook Servers]
    end

    subgraph Reverse Proxy / Gateway
        NGINX["NGINX Gateway<br/>(Port 8000)"]
    end

    subgraph Application Tier
        Storefront["Website Frontend<br/>Next.js (Port 3000)"]
        CRM_App["CRM Frontend<br/>Next.js (Port 3001)"]
        
        CRM_BE["Ficcado-Data (CRM)<br/>Spring Boot (Port 8081)"]
        WEB_BE["Ficcado-Website-Data<br/>Spring Boot (Port 8082)"]
        PAY_BE["Ficcado-Payment-Gateway<br/>Spring Boot (Port 8083)"]
    end

    subgraph State & Messaging Tier
        DB_CRM[("PostgreSQL 5432<br/>ficcado_data")]
        DB_WEB[("PostgreSQL 5433<br/>ficcado_website_data")]
        DB_PAY[("PostgreSQL 5433<br/>ficcado_payment_gateway_data")]
        
        REDIS_SESS[("Redis Session<br/>Port 6380 (noeviction)")]
        REDIS_CACHE[("Redis Cache<br/>Port 6379 (allkeys-lru)")]
        RABBIT[("RabbitMQ<br/>Port 5672 / 15672")]
    end

    Browser -->|HTTP :3000| Storefront
    AdminBrowser -->|HTTP :3001| CRM_App
    Browser -->|API Calls :8000| NGINX
    RazorpayWebhook -->|Webhooks :8000| NGINX

    NGINX -->|/api/public/*, /api/customer/*| CRM_BE
    NGINX -->|/api/cart/*, /api/auth/otp/*, /api/wishlist/*| WEB_BE
    NGINX -->|/api/v1/payments/*| PAY_BE

    CRM_App -->|SSR / Direct API| CRM_BE
    
    CRM_BE --> DB_CRM
    CRM_BE --> REDIS_SESS
    CRM_BE --> REDIS_CACHE
    
    WEB_BE --> DB_WEB
    WEB_BE --> RABBIT
    
    PAY_BE --> DB_PAY
    PAY_BE --> RABBIT
    PAY_BE -->|RPC :8081 (Internal Sale)| CRM_BE
    PAY_BE -->|RPC :8082 (Clear Cart)| WEB_BE
```

---

## 2. Port & Service Directory

| Service / Container | Host Port | Technology | Primary Responsibility |
| :--- | :--- | :--- | :--- |
| `ficcado-gateway` | `8000` | NGINX 1.27.4 Alpine | Public reverse proxy, rate limiting, path routing, and `X-Gateway-Secret` injection. |
| `website-frontend` | `3000` | Next.js 15 (React 19) | Customer-facing digital storefront and custom t-shirt studio. |
| `crm-frontend` | `3001` | Next.js 14 | Back-office CRM administrative dashboard. |
| `ficcado_crm_backend` | `8081` | Spring Boot 3.3.4 (Java 21) | Product catalog, inventory, customer master data, admin operations, and Redis sliding sessions. |
| `ficcado_website_data` | `8082` | Spring Boot 3.3.4 (Java 21) | Customer server-side cart persistence, customer wishlists, and OTP challenges. |
| `ficcado_payment_gateway_data` | `8083` | Spring Boot 3.3.4 (Java 21) | Razorpay checkout order generation, signature verification, webhook receiver, outbox relay. |
| `ficcado-postgres` | `5433` (Container 5432) | PostgreSQL 18.6 Alpine | Relational database hosting `ficcado_website_data`, `ficcado_payment_gateway_data`, and test DBs. |
| `host-postgres` | `5432` | PostgreSQL (Native) | Primary production database hosting `ficcado_data`. |
| `ficcado-redis-session` | `6380` (Container 6379) | Redis 7.4.2 Alpine | Dedicated customer session store with AOF persistence (`appendfsync everysec`) and `noeviction` policy. |
| `ficcado-redis-cache` | `6379` (Container 6379) | Redis 7.4.2 Alpine | Storefront catalog cache with LRU eviction (`allkeys-lru`) and memory ceiling of 256MB. |
| `ficcado-rabbitmq` | `5672` (Mgmt: `15672`) | RabbitMQ 4.0.5 Alpine | Event broker for async order notifications, inventory sync events, and transactional messaging. |

---

## 3. Trust Boundaries & Gateway Security

The platform enforces a strict multi-layer trust boundary:

```mermaid
sequenceDiagram
    autonumber
    actor Client as Browser Client
    participant GW as NGINX Gateway (:8000)
    participant Redis as Redis Session (:6380)
    participant CRM as CRM Backend (:8081)
    participant WebData as Website-Data (:8082)

    Client->>GW: POST /api/cart/items (Cookie: ficcado_customer_session)
    Note over GW: 1. Rate Limiting Check (Zone: api_strict)<br/>2. auth_request /api/customer/session/validate
    GW->>CRM: GET /api/customer/session/validate
    CRM->>Redis: Atomic SHA-256 Token Lookup & TTL Slide (+1800s)
    Redis-->>CRM: Session Valid (customerId=42)
    CRM-->>GW: HTTP 200 OK (X-Customer-Id: 42)
    
    Note over GW: Inject X-Customer-Id: 42<br/>Inject X-Gateway-Secret: <secret>
    GW->>WebData: POST /api/cart/items (Headers: X-Customer-Id, X-Gateway-Secret)
    Note over WebData: Verify X-Gateway-Secret matches<br/>Read customer ID strictly from header
    WebData-->>GW: HTTP 200 OK (Cart Item Added)
    GW-->>Client: HTTP 200 OK
```

### Direct Port Access Protection (VW-030 & VW-011)
- If an attacker reaches internal microservice ports (`8081`, `8082`, `8083`) directly without passing through NGINX, the request lacks the `X-Gateway-Secret` header.
- The `SecurityConfig` and `GatewaySecretFilter` intercept the request and immediately return **HTTP 401 Unauthorized**.
- Customer identification headers (`X-Customer-Id`, `X-Customer-Email`) sent directly by clients are stripped and overwritten by the gateway based on the cryptographic session validation sub-request.
