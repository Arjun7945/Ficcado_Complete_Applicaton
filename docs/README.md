# Ficcado Platform Documentation

**Purpose**: Master index and recommended reading roadmap for the Ficcado enterprise codebase, architecture, security model, and operations runbook.  
**Audience**: Software engineers, DevOps engineers, security auditors, and system administrators.  
**Last-Reviewed**: 2026-11-22  

---

## Welcome to Ficcado Documentation

This directory contains the authoritative, complete technical documentation for the Ficcado platform. All documentation is written directly from real application source code, Docker configs, and verified test suites.

## Reading Order for New Developers

To quickly master the architecture and operational model, we recommend reading the guides in the following sequential order:

```mermaid
flowchart TD
    D01["01-overview.md<br/>Product & Business Domain"] --> D02["02-architecture.md<br/>System Architecture & Flow"]
    D02 --> D03["03-ecosystem-and-features.md<br/>End-to-End Capabilities"]
    D03 --> D04["04-data-model.md<br/>Database Schemas & Flyway"]
    D04 --> D05["05-api-reference.md<br/>API Endpoints & Routing"]
    D05 --> D06["06-authentication-and-sessions.md<br/>Redis Sessions & CSRF"]
    D06 --> D07["07-payments-and-orders.md<br/>Razorpay & Outbox Relay"]
    D07 --> D08["08-security.md<br/>Security Controls & Risks"]
    D08 --> D09["09-configuration.md<br/>Environment Dictionary"]
    D09 --> D10["10-deployment.md<br/>Deployment & Networking"]
    D10 --> D11["11-operations-runbook.md<br/>Health, Logs & Backups"]
    D11 --> D12["12-testing.md<br/>Testing Pyramid & k6"]
    D12 --> D13["13-performance.md<br/>Evidenced Benchmarks"]
    D13 --> D14["14-frontend-guide.md<br/>Next.js Storefront & CRM"]
    D14 --> D15["15-decisions.md<br/>Architectural Decisions (ADR)"]
    D15 --> D16["16-glossary-and-faq.md<br/>Glossary & Troubleshooting"]
```

---

## Documentation Catalog

| Document | Topic & Focus Area |
| :--- | :--- |
| [01-overview.md](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/01-overview.md) | Business domain, streetwear brand positioning, customer personas, admin roles, and catalog capabilities. |
| [02-architecture.md](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/02-architecture.md) | Service topology, container network layout, host ports, inter-service trust boundary, and Mermaid request flows. |
| [03-ecosystem-and-features.md](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/03-ecosystem-and-features.md) | Feature catalog: registration, catalog browsing, server-side cart, Razorpay checkout, CRM order processing. |
| [04-data-model.md](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/04-data-model.md) | PostgreSQL database schemas (`ficcado_data`, `ficcado_website_data`, `ficcado_payment`), relations, constraints, Flyway rules. |
| [05-api-reference.md](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/05-api-reference.md) | Exhaustive REST API reference covering public endpoints, customer session routes, internal RPCs, and CRM admin endpoints. |
| [06-authentication-and-sessions.md](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/06-authentication-and-sessions.md) | Sliding session mechanics in Redis, ambient HttpOnly cookies, SHA-256 session token hashing, brute-force lockout. |
| [07-payments-and-orders.md](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/07-payments-and-orders.md) | Order creation, Razorpay modal integration, webhook signature verification, outbox pattern, and RabbitMQ notifications. |
| [08-security.md](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/08-security.md) | Security defenses: rate limiting zones, CSP, PII masking, `X-Gateway-Secret` validation, residual risks, and owner responsibilities. |
| [09-configuration.md](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/09-configuration.md) | Exhaustive environment variable reference dictionary derived from codebase scan and Spring/Next.js configurations. |
| [10-deployment.md](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/10-deployment.md) | Production deployment runbook: NGINX gateway setup, TLS/HSTS configuration, trusted proxy narrowing, rollback procedures. |
| [11-operations-runbook.md](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/11-operations-runbook.md) | Daily operations: health endpoints, log formats, correlation tracing, Prometheus/Grafana alerts, and database backup/restore drills. |
| [12-testing.md](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/12-testing.md) | Test pyramid: JUnit backend regression, frontend unit/e2e tests, Playwright headless flows, and k6 load smoke scripts. |
| [13-performance.md](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/13-performance.md) | Evidenced performance benchmarks, catalog response latencies ($p95 < 800\text{ ms}$), Redis caching layers, and database indexes. |
| [14-frontend-guide.md](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/14-frontend-guide.md) | Architecture of Next.js storefront and CRM: routing, hydration, state sync, local storage hygiene, and accessibility. |
| [15-decisions.md](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/15-decisions.md) | Architectural Decision Records (ADRs): 30m sliding sessions, database image storage, server-side cart, outbox relay. |
| [16-glossary-and-faq.md](file:///e:/A%20FICCADO%20Full%20App/Ficcado_Complete_Applicaton/docs/16-glossary-and-faq.md) | Technical glossary, acronyms, and common troubleshooting questions with actionable resolutions. |
