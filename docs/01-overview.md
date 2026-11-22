# 01 — Product & Business Domain Overview

**Purpose**: High-level overview of the Ficcado business domain, brand identity, user personas, and core platform capabilities.  
**Audience**: Software engineers, product managers, technical leads, and business stakeholders.  
**Last-Reviewed**: 2026-11-22  

---

## 1. Business Domain & Brand Positioning

**Ficcado** is an enterprise-grade digital commerce and operations platform tailored for the modern premium streetwear apparel market. The platform combines a responsive, visually engaging storefront with an integrated back-office Customer Relationship Management (CRM) and Inventory Control system.

### Core Value Propositions
- **High Concurrency & Flash Drop Resilience**: Engineered to withstand traffic spikes during limited-edition apparel drops without overselling inventory or degrading page responsiveness.
- **Strict Data Correctness**: Enforces pessimistic and advisory database locking during multi-item checkout, preventing inventory race conditions.
- **Zero-Trust Token Security**: Operates completely without exposing client JWT tokens to JavaScript, relying strictly on server-managed HttpOnly sliding sessions.
- **Unified Fulfillment Pipeline**: Integrates customer orders, Razorpay online payments, inventory allocation across physical warehouses, and customer delivery tracking into a single pane of glass.

---

## 2. User Personas & Roles

```mermaid
graph LR
    subgraph Storefront Users
        Guest[Guest Shopper]
        Customer[Registered Customer]
    end

    subgraph Internal Staff
        Admin[CRM Superadmin]
        Manager[Inventory Manager]
        Support[Customer Support]
    end

    Guest -->|Browse & Cart| Storefront[Ficcado Storefront :3000]
    Customer -->|Authenticated Sessions| Storefront
    Admin -->|Full Administrative Access| CRM[CRM Dashboard :3001]
    Manager -->|Stock & Warehouse Ops| CRM
    Support -->|Order Lookup & Inquiry| CRM
```

### 2.1 Customer Personas
1. **Guest Shopper**:
   - Browses catalog products, categories, and lookbooks.
   - Maintains a client-side guest cart in `localStorage`.
   - Accesses public sizing guides and customer inquiry forms.
2. **Authenticated Customer**:
   - Authenticates via secure email/password or OTP challenge.
   - Automatic merge of guest cart into server-side cart upon login.
   - Synchronized cart state across multiple browser tabs and devices.
   - Saved shipping addresses and comprehensive order history with live status updates.
   - Secure online checkout via Razorpay integration.

### 2.2 Administrative Personas (CRM)
1. **SUPERADMIN**:
   - Full administrative control across the platform.
   - Manages administrator accounts, email configurations, and platform settings.
   - Oversees sales revenue analytics and audit logs.
2. **STORE_MANAGER**:
   - Manages product catalog, pricing, variants, and image galleries.
   - Adjusts inventory levels and warehouse allocations.
   - Tracks incoming vendor shipments and damaged goods write-offs.
3. **SUPPORT_AGENT**:
   - Inspects customer directory records and address details.
   - Resolves customer inquiries, returns, and replacement requests.
   - Monitors payment transaction statuses and generates invoice PDFs.

---

## 3. End-to-End Capabilities

1. **Storefront Merchandising**:
   - Fast, cached product listing with sub-second response times.
   - High-resolution product image modal with multi-angle thumbnails.
   - Dynamic custom t-shirt designer allowing client-side customization.
2. **Server-Side Cart & Wishlist**:
   - Server-side shopping cart stored in `ficcado_website_data`, isolated per customer ID.
   - Concurrency-safe wishlist capped at 200 items per customer with transaction-level advisory locking (`pg_advisory_xact_lock`).
3. **Resilient Payment & Checkout**:
   - Server-derived checkout pricing (client amounts are discarded to prevent client tampering).
   - Razorpay payment order generation and HMAC-SHA256 signature verification.
   - Transactional outbox pattern guaranteeing at-least-once message delivery to RabbitMQ.
4. **CRM Fulfillment & Operations**:
   - Multi-warehouse inventory allocation.
   - Real-time sales transaction logging and invoice number sequencing.
   - Correlation ID tracing and automated PII masking across all operational logs.
