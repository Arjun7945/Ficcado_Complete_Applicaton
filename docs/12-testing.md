# 12 — Testing Strategy & Verification Guide

**Purpose**: Master specification of Ficcado's testing pyramid, test harnesses across backend and frontend services, static code analysis guards, end-to-end browser workflows, and k6 performance load test criteria.  
**Audience**: Software engineers, QA automation engineers, DevOps teams, and release managers.  
**Last-Reviewed**: 2026-11-22  

---

## 1. The Ficcado Testing Pyramid

Ficcado enforces a multi-layered verification strategy before any code artifact is promoted to staging or production.

```mermaid
graph TD
    subgraph Layer 1: Static Guards & Linters
        Lint["ESLint, TypeScript compiler (tsc), Brand Spelling Check"]
    end

    subgraph Layer 2: Unit Tests
        Unit["JUnit 5, Mockito, Vitest (Controllers, Services, Utilities)"]
    end

    subgraph Layer 3: Integration Tests
        Integ["Spring Boot Slice Tests, Flyway Migration Tests, JPA Repository Tests"]
    end

    subgraph Layer 4: Load & Performance
        Load["k6 Load Suites (Catalog P95 < 800ms, Login, Flash Drop)"]
    end

    subgraph Layer 5: End-to-End (E2E)
        E2E["Playwright Headless Suite (Customer Journey & Replay Checks)"]
    end

    Lint --> Unit
    Unit --> Integ
    Integ --> Load
    Load --> E2E
```

---

## 2. Backend Test Suites (Java 21 / Spring Boot)

Each of the three backend services contains comprehensive unit and integration test suites executed via the Maven wrapper (`mvnw`).

### 2.1 Test Directory Structure
- `crm/backend/ficcado_crm_backend/src/test/java/`
- `website/backend/ficcado_website_data/src/test/java/`
- `payment/backend/ficcado_payment_gateway_data/src/test/java/`

### 2.2 Execution Commands
```bash
# Set JAVA_HOME to JDK 21 LTS
export JAVA_HOME="/path/to/jdk-21"

# Run CRM backend test suite
cd crm/backend/ficcado_crm_backend && ./mvnw test

# Run Website Data backend test suite
cd website/backend/ficcado_website_data && ./mvnw test

# Run Payment Gateway test suite
cd payment/backend/ficcado_payment_gateway_data && ./mvnw test
```

### 2.3 Verification Criteria
- All tests must pass with `Failures: 0, Errors: 0, Skipped: 0`.
- All `SecurityPropertiesValidatorTest` assertions must pass, verifying that insecure profiles or missing secrets refuse to boot.

---

## 3. Frontend Test Suites (Next.js 14)

Both frontends (`website/frontend` and `crm/ficcado_crm_app`) enforce strict static analysis and type correctness.

### 3.1 Website Frontend Commands
```bash
cd website/frontend

# 1. TypeScript compilation check
npm run typecheck

# 2. ESLint rule verification (zero warnings / zero errors allowed)
npm run lint

# 3. Unit and component tests
npm run test

# 4. Production Next.js build
npm run build
```

### 3.2 CRM Frontend Commands
```bash
cd crm/ficcado_crm_app

# 1. TypeScript compilation check
npm run typecheck

# 2. ESLint ratchet verification
npm run lint:ratchet

# 3. Component test suite
npm run test

# 4. Production Next.js build
npm run build
```

---

## 4. End-to-End (E2E) Smoke Testing

The end-to-end test suite (`tests/e2e/playwright-e2e.mjs`) validates complete multi-service customer journeys against the running edge gateway (`http://localhost:8000`).

### 4.1 Verified Workflow Steps
1. **Shopper Registration & Login**: Creates a test user via `/api/v1/auth/register` and verifies receipt of `FICCADOSESSID`.
2. **Catalog Browsing**: Loads product catalog and validates schema formatting and image URLs.
3. **Cart Operations**: Adds items to cart, updates quantities, and verifies subtotal calculations.
4. **Checkout & Payment**: Creates a payment order, verifies Razorpay test signature, and confirms order state changes to `PAID`.
5. **CRM Back-Office Visibility**: Logs into CRM as administrator, verifies the new order appears in the sales ledger, and checks stock deduction.
6. **Session Logout & Replay Defense**: Executes logout and verifies subsequent requests with the old cookie return `401 Unauthorized`.

### 4.2 Running E2E Suite
```bash
node tests/e2e/playwright-e2e.mjs
```

---

## 5. Performance Load Testing (k6)

Load scripts reside under `tests/load/` and benchmark the system under simulated user concurrency.

### 5.1 Test Scenarios
1. **Short Load Smoke (`tests/load/short-load-smoke.js`)**:
   - 10–20 virtual users (VUs) for 30 seconds.
   - Quick check of catalog response times and error rates.
2. **Product Catalog Soak (`tests/load/product-catalog.js`)**:
   - 50–100 VUs querying `/api/v1/products` and `/api/v1/products/{id}`.
   - Validates Redis caching performance and database connection pool stability.
3. **Full Flow & Flash Drop (`tests/load/full-flow.js`)**:
   - Concurrently adds items to cart and attempts simulated checkouts to test row locking under contention.

### 5.2 Pass Thresholds
All performance test suites require:
- **P95 Latency**: $p(95) < 800\text{ ms}$ across all catalog and browsing requests.
- **Error Rate**: Failed HTTP transactions $< 1.0\%$.
- **Zero Deadlocks**: PostgreSQL logs must contain zero transaction deadlock exceptions (`40P01`).
