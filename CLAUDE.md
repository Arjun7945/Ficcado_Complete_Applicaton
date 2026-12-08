# CLAUDE.md: FICCADO

Work as a senior engineer with 20 years of shipping production systems. Choose the simplest design that is correct, secure and easy to maintain. When a request conflicts with good engineering, say so and suggest the better option before you write code.

## The system

| Part | Stack | Where |
|------|-------|-------|
| Website (storefront) | Next.js 16, App Router, TypeScript | `website/frontend` |
| CRM app | Next.js 16, App Router, TypeScript | `crm/ficcado_crm_app` |
| CRM backend | Spring Boot, JPA, Flyway, PostgreSQL | CRM backend service |
| Payment service | Spring Boot, Razorpay, its own database | payment service |
| Gateway | nginx | `infra/gateway/nginx.conf.template` |

Refactoring briefs and reports live in `refactoringReq/`.

## Before writing code

1. **Search before you build.** Before adding any service, repository method, DTO, mapper, endpoint, hook, util or component, search both the backend and the frontend for something that already does it (`grep`/`rg` for the domain words, not just the name you would choose). Extend or reuse it. If you still create something new, say why in the commit message.
2. **Find the root cause.** For a bug, explain why it happens, with file:line, before you change anything. Don't patch the symptom.
3. **Bugs start with a failing test.** Write the test that reproduces the bug, then fix it.
4. **Read the installed docs for the version in use.** For Next.js 16, read `node_modules/next/dist/docs` before touching caching, routing, `params`, or server actions. Don't rely on older patterns from memory.

## Code quality

- **No boilerplate and no guessing at the future.** No interface with only one implementation, no factory or wrapper that adds nothing, no "for later" parameters, no generic base classes made for a single use. Three similar lines are better than a premature abstraction.
- **Each fact lives in one place.** An enum, a status mapping, a price calculation or a piece of config has a single owner. Never re-implement order or price logic on the client.
- **Make invalid states fail loudly.** Use `NOT NULL`, CHECK constraints, unique indexes and enums in the database. Never store placeholder strings such as `No_Email_Provided`: store `NULL`, and format it for display in one shared formatter.
- Keep names clear and functions small. Comment only the *why*, never the *what*.
- No dead code, commented-out code, `console.log`, `System.out`, or unused imports in commits.
- TypeScript runs strict: no `any` and no non-null `!` to silence the compiler. Validate external input with zod at route boundaries.
- Don't add a dependency when the platform or an existing dependency already does the job. Ask before adding any package.

## Backend rules (Spring Boot)

- Layering: controller (HTTP and validation only) → service (business rules and transactions) → repository. Entities never leave the service layer; use the existing DTOs and mappers.
- Validate with Bean Validation on request DTOs. Map errors to proper HTTP status codes in the existing exception handler (404 is for "not found" only).
- `@Transactional` goes on service methods. Side effects that leave the system (revalidation calls, emails, sync) run **after commit** (`@TransactionalEventListener(AFTER_COMMIT)`) and never fail the main write.
- Money is `BigDecimal` / `NUMERIC(12,2)` in rupees. Convert Razorpay paise in exactly one place.
- Time is `TIMESTAMPTZ`, stored in UTC and shown in IST.
- Enforce authorization and edit rules on the server. Hiding a button in the UI is not access control.

## Database (Flyway)

- Never edit a migration that has already been applied. Add the next `V<n>__description.sql`.
- Every new filter or sort column gets an index, and every foreign key gets an index.
- Dev seed data stays out of the main migrations.
- We are pre-production and the data is disposable: a schema change can be tested by recreating this project's containers and volumes from scratch. Never touch anything outside this project.

## Payments (Razorpay)

- Verify signatures and webhooks on the server. Never trust amounts or status from the browser; the server recalculates the total.
- Every payment and order write is idempotent: protect it with a database unique constraint, not only an in-code check.
- Never log card details, full tokens, secrets or customer addresses and phone numbers.

## Frontend rules (Next.js 16)

- Server Components by default. Use `'use client'` only where interactivity needs it.
- Cache catalog data with tags and refresh it with on-demand revalidation. Never cache per-user data (cart, wishlist, orders, profile) in a shared cache; use `no-store`.
- Server-side fetches of catalog data must not go through the gateway's shared cache.
- React list keys are stable unique IDs, never the array index.
- No mock, sample or fallback "fake" data in runtime code. Mocks belong in tests only. Failures show a real error state.

## Gateway (nginx)

- Only cache public, non-personal GET routes. Customer, cart, wishlist, order, admin and payment routes are never cached.
- Public endpoints that write data have a rate limit.

## Ask before changing

Env vars and secrets, gateway or hosting config, payment gateway settings, dependency versions, and anything in production. Schema changes are allowed in local development; list them in the report.

## Workflow

- One issue per commit, with a conventional message: `fix(crm-invoice): … (Phase2-C2)`. Keep commits small and reviewable.
- Run the affected tests after each change, and every suite before you report done. Never skip, disable or weaken a test to get green.
- Stay in scope. Don't reformat, rename or "tidy" code you aren't changing.
- State your assumptions in the report instead of guessing silently. If you're blocked, say so; don't work around it.
