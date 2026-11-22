# Ficcado Cross-Service Test Suites

This directory contains cross-service integration, end-to-end (E2E), and load testing suites for the Ficcado platform.

## Structure

```
tests/
├── README.md                      # This directory guide
├── e2e/
│   ├── playwright-e2e.mjs         # Headless Chromium user journey through gateway
│   └── screenshots/               # Automated screenshots captured during E2E runs
└── load/
    ├── short-load-smoke.js        # Short load smoke test (50 VUs, 60s)
    ├── product-catalog.js         # Catalog listing load test
    ├── login-session.js           # Concurrent session authentication load test
    ├── checkout-order.js          # Checkout and order creation load test
    ├── wishlist-flow.js           # Concurrent wishlist mutations load test
    └── full-flow.js               # Multi-step customer user flow
```

## Running the Suites

### 1. Playwright End-to-End User Journey
Tests the entire customer journey from registration to order confirmation and logout:
```bash
node tests/e2e/playwright-e2e.mjs
```

### 2. k6 Load Tests
```bash
# Short smoke test against gateway:
k6 run tests/load/short-load-smoke.js

# Product catalog load test:
k6 run tests/load/product-catalog.js

# Full user flow:
k6 run tests/load/full-flow.js
```

## Pass Criteria
- **E2E**: Exit code 0, all assertions pass, screenshots saved.
- **k6 Load Tests**: $p(95) < 800\text{ ms}$, error rate $< 1.0\%$.
