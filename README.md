# Ficcado — Enterprise Streetwear Commerce & CRM Platform

**Ficcado** is a modular streetwear e-commerce storefront and integrated customer relationship management (CRM) platform built for high concurrency, security, and low latency.

---

## Architecture Overview

```mermaid
graph TD
    Client[Web Browser / Mobile Client] -->|HTTPS :8000| NGINX[NGINX API Gateway]
    Admin[CRM Administrator] -->|HTTPS :3001| CRM_UI[Next.js CRM Frontend]
    Client -->|HTTPS :3000| WEB_UI[Next.js Storefront]

    subgraph Core Platform
        NGINX -->|/api/public/*, /api/customer/*| CRM_BE[Ficcado-Data :8081]
        NGINX -->|/api/cart/*, /api/auth/otp/*| WEB_BE[Ficcado-Website-Data :8082]
        NGINX -->|/api/v1/payments/*| PAY_BE[Ficcado-Payment-Gateway :8083]
        CRM_UI -->|Internal / SSR| CRM_BE
    end

    subgraph Data Stores
        CRM_BE -->|Port 5433| DB_CRM[(PostgreSQL ficcado_data)]
        CRM_BE -->|Port 6380| REDIS_SESSION[(Redis Session Store)]
        CRM_BE -->|Port 6379| REDIS_CACHE[(Redis Catalog Cache)]
        WEB_BE -->|Port 5433| DB_WEB[(PostgreSQL ficcado_website_data)]
        WEB_BE -->|Port 5672| RABBITMQ[(RabbitMQ Event Broker)]
        PAY_BE -->|Port 5433| DB_PAY[(PostgreSQL ficcado_payment)]
        PAY_BE -->|AMQP Events| RABBITMQ
    end
```

---

## 5-Minute Quick Start

### 1. Prerequisites
- **Node.js**: v20+ LTS
- **Java SE Development Kit**: JDK 21 LTS
- **Docker & Docker Compose**: v24+
- **PostgreSQL**: Provided by Docker Compose (`ficcado-postgres`, host port 5433). No local PostgreSQL install is required.

### 2. Start Infrastructure
```bash
# 1. Start Postgres (all service DBs incl. CRM), Redis (Session & Cache), RabbitMQ, and NGINX Gateway
cd infra
docker compose up -d

# Verify all containers are healthy
docker compose ps
```

### 3. Generate Local Secrets
```bash
# From repository root:
# Windows (PowerShell):
.\scripts\generate-env.ps1

# Linux / macOS:
./scripts/generate-env.sh
```

### 4. Run Backends
```bash
# Terminal 1: CRM Backend (Port 8081)
cd crm/backend/ficcado_crm_backend
./mvnw spring-boot:run

# Terminal 2: Website Data Backend (Port 8082)
cd website/backend/ficcado_website_data
./mvnw spring-boot:run

# Terminal 3: Payment Gateway Backend (Port 8083)
cd payment/backend/ficcado_payment_gateway_data
./mvnw spring-boot:run
```

### 5. Run Frontends
```bash
# Terminal 4: Website Storefront (Port 3000)
cd website/frontend
npm install
npm run dev

# Terminal 5: CRM Admin Frontend (Port 3001)
cd crm/ficcado_crm_app
npm install
npm run dev
```

Visit the storefront at [http://localhost:3000](http://localhost:3000) and the CRM dashboard at [http://localhost:3001](http://localhost:3001).

---

## Running Verification & Tests

### Backend Regression Tests
```bash
# Execute unit and Testcontainers integration tests across all services
cd crm/backend/ficcado_crm_backend && ./mvnw test
cd website/backend/ficcado_website_data && ./mvnw test
cd payment/backend/ficcado_payment_gateway_data && ./mvnw test
```

### Frontend Typecheck, Lint & Unit Tests
```bash
cd website/frontend
npm run typecheck && npm run lint && npm test

cd crm/ficcado_crm_app
npm run lint:ratchet && npm test
```

### End-to-End & Load Verification
```bash
# Run Playwright End-to-End User Journey (headless browser)
node tests/e2e/playwright-e2e.mjs

# Run Short Load Smoke Test (k6)
k6 run tests/load/short-load-smoke.js
```

---

## Documentation Index

Comprehensive platform documentation is maintained in the [`docs/`](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/README.md) directory:

- [01-Overview](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/01-overview.md) — Product domain, user roles, business capabilities
- [02-Architecture](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/02-architecture.md) — Service topology, ports, boundaries, Mermaid request flows
- [03-Ecosystem & Features](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/03-ecosystem-and-features.md) — End-to-end customer and admin feature workflows
- [04-Data Model](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/04-data-model.md) — Database schemas, relationships, Flyway migrations
- [05-API Reference](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/05-api-reference.md) — Complete endpoint catalog with authentication & schemas
- [06-Authentication & Sessions](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/06-authentication-and-sessions.md) — Sliding Redis sessions, HttpOnly cookies, lockout
- [07-Payments & Orders](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/07-payments-and-orders.md) — Razorpay lifecycle, outbox pattern, RabbitMQ events
- [08-Security](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/08-security.md) — Security controls, CSP, rate limits, residual risks
- [09-Configuration](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/09-configuration.md) — Environment variables dictionary and profile flags
- [10-Deployment](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/10-deployment.md) — Production deployment runbook, TLS, reverse proxies
- [11-Operations Runbook](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/11-operations-runbook.md) — Health checks, logs, backup & restore procedures
- [12-Testing](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/12-testing.md) — Test pyramid, running suites, k6 load test scripts
- [13-Performance](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/13-performance.md) — Evidenced capacity metrics, caching layers, database tuning
- [14-Frontend Guide](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/14-frontend-guide.md) — Next.js architecture, state management, storage rules
- [15-Decisions](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/15-decisions.md) — Architectural Decision Records (ADRs)
- [16-Glossary & FAQ](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/16-glossary-and-faq.md) — Terminology, troubleshooting, frequently asked questions

---

## Production Checklist for the Platform Owner

Before launching into live production traffic:

- [ ] **Rotate and Set Cryptographic Secrets**: Generate fresh production secrets using `scripts/generate-env.(sh|ps1)` and store securely in a vault.
- [ ] **Configure Razorpay Live Credentials**: Set `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, and `RAZORPAY_WEBHOOK_SECRET` from the live dashboard.
- [ ] **Configure Cloudflare R2**: Set `R2_ACCOUNT_ID`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, and `R2_PUBLIC_URL` for offloaded media.
- [ ] **TLS & HSTS Termination**: Enable valid SSL/TLS certificates (e.g., Let's Encrypt / Cloudflare) with `Strict-Transport-Security: max-age=63072000; includeSubDomains; preload`.
- [ ] **Narrow Trusted Proxy CIDRs**: Update `TRUSTED_PROXY_RANGES` in `gateway.env` from RFC1918 defaults to your exact CDN/load balancer IP blocks.
- [ ] **Change Default Admin Password**: Run the bootstrap admin setup and immediately rotate the default password at first login.
- [ ] **Execute Backup & Restore Drill**: Take a snapshot using `pg_dump` and practice restoring onto a clean disposable instance.
- [ ] **Monitoring & Alerting**: Verify Prometheus metrics ingestion and configure latency/error rate alerts in Grafana.
