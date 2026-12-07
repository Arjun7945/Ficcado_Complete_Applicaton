# Changelog

All notable changes to the Ficcado platform will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

---

## [Unreleased]

### Changed
- **CRM database moved to Docker PostgreSQL (ADR-007)**: `ficcado_data` is now provisioned in `ficcado-postgres` (port 5433) with a least-privilege `ficcado_crm_user` role; the CRM backend no longer depends on a host PostgreSQL on port 5432. New `CRM_DB_*` variables in infra env templates and `generate-env` scripts.
- Website-Data and Payment datasource defaults now point to port 5433.

### Fixed
- CRM Redis cache connection now sends `REDIS_CACHE_PASSWORD` (the Docker cache instance requires authentication).

---

## [1.0.0] - 2026-11-22 (Production Baseline)

### Added
- **NGINX API Gateway**: Central reverse proxy (port 8000) enforcing path-based routing, rate limiting, and `X-Gateway-Secret` validation for all backend microservices.
- **Microservice Architecture**:
  - `Ficcado-Data` (CRM Backend, port 8081): Product catalog, inventory allocation, and sales order fulfillment.
  - `Ficcado-Website-Data` (Website Data, port 8082): Server-side customer carts, wishlists, and OTP delivery.
  - `Ficcado-Payment-Gateway` (Payment Gateway, port 8083): Razorpay order creation, payment verification, idempotent webhook processing, and transactional outbox relay.
- **Security Hardening**:
  - Ambient HttpOnly session cookies (`ficcado_customer_session`) with Redis sliding expiry (1800s idle, 86400s max lifetime).
  - Reverse index tracking capping max 5 concurrent customer sessions with oldest session eviction.
  - SHA-256 session token hashing in Redis.
  - Account lockout protection (5 failed attempts $\rightarrow$ 15-minute freeze) via Redis.
  - Strict `X-Gateway-Secret` requirement rejecting unauthenticated direct port access with HTTP 401.
  - PII masking log converter and correlation ID filters across all backend services.
- **Frontend Applications**:
  - `website/frontend`: High-performance Next.js storefront featuring server-side cart sync, custom t-shirt designer, and multi-tab synchronization.
  - `crm/ficcado_crm_app`: Next.js CRM administration dashboard featuring real-time inventory, sales, customer directory, and role-based access.
- **Clean Environment Architecture**: Standardized `.env.example` templates, `infra/env/*.example`, and local cryptographic secret generator (`scripts/generate-env.(sh|ps1)`).
- **Comprehensive Documentation Suite**: 16 dedicated guides under `docs/` covering architecture, data model, APIs, security, and operations runbook.
