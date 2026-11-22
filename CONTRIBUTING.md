# Contributing to Ficcado

Thank you for contributing to Ficcado. This document establishes guidelines, coding standards, branch conventions, and testing requirements for all contributors.

---

## 1. Brand Guidelines

- **Spelling**: The brand name is strictly **Ficcado** (double 'c').
- Single-c variants, phonetic corruptions, and 3-letter acronym variants are strictly forbidden in code, commit messages, filenames, and documentation.
- Automated brand checks run in CI and pre-commit hooks via `npm run check:brand`.

---

## 2. Architecture & Design Principles

- **Security First**: Passwords, credentials, and sensitive payment data are handled strictly in backends. Never commit credentials, and never log PII.
- **Microservice Isolation**: Frontends communicate through the NGINX API Gateway (port 8000). Direct service access without `X-Gateway-Secret` is rejected with HTTP 401.
- **Database Discipline**: Never alter existing schema tables directly. All schema changes must be versioned Flyway migrations.
- **Stateless Sessions**: Customer sessions use HttpOnly cookies backed by Redis with a sliding TTL of 1800s (30 minutes). JWTs are never stored in client localStorage.

---

## 3. Development Workflow

### 3.1 Branch Conventions

- `main` / `master`: Production release baseline.
- `feat/<topic>`: New features.
- `fix/<issue>`: Bug and regression fixes.
- `chore/<task>`: Tooling, dependency, or documentation updates.

### 3.2 Commit Conventions

Follow Conventional Commits:
```
<type>(<scope>): <short description>

[optional body]
```
Allowed types: `feat`, `fix`, `docs`, `style`, `refactor`, `perf`, `test`, `chore`.

---

## 4. Running Tests Locally

Before submitting code, all automated test suites must pass cleanly:

### 4.1 Backend Regression Tests
```bash
# CRM Backend
cd crm/backend/ficcado_crm_backend
./mvnw clean test

# Website Data Backend
cd website/backend/ficcado_website_data
./mvnw clean test

# Payment Gateway Backend
cd payment/backend/ficcado_payment_gateway_data
./mvnw clean test
```

### 4.2 Frontend Quality Gates
```bash
# Website Frontend
cd website/frontend
npm run typecheck
npm run lint
npm test

# CRM Admin Frontend
cd crm/ficcado_crm_app
npm run lint:ratchet
npm test
```

### 4.3 End-to-End & Load Verification
```bash
# Playwright End-to-End User Journey
node tests/e2e/playwright-e2e.mjs

# Short Load Smoke Test
k6 run tests/load/short-load-smoke.js
```

---

## 5. Pull Request Checklist

- [ ] Brand name spelled **Ficcado** everywhere.
- [ ] No hardcoded passwords, tokens, or live Razorpay keys.
- [ ] `.gitignore` and `.dockerignore` properly protect environment and build files.
- [ ] Backend tests compile and pass with 0 failures and 0 errors.
- [ ] Frontend linters and TypeScript checks pass without warnings or errors.
- [ ] Documentation updated under `docs/` if modifying APIs, configuration, or features.
