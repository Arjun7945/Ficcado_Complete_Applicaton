# FICCADO Refactoring: Phase 1

**Scope:** FICCADO website (storefront) and CRM
**Status:** Must be completed before production release
**Audience:** The coding agent working on the FICCADO codebase

---

## 1. Purpose

The goal of the refactoring work is to make sure every feature in FICCADO (website and CRM) works reliably and is implemented in a clear, maintainable, understandable way before we go to production.

Phase 1 covers two items:

| # | Issue | Type | Priority |
|---|-------|------|----------|
| 1 | Logged-in users are logged out during checkout | **Investigate + Fix + Test** | P0 (blocker) |
| 2 | Product images uploaded in the CRM are not saved / not shown on the website | **Investigate only (no fix)** | P1 |

Do the work in this order. Issue 1 must be fully fixed and verified. Issue 2 must end with a written root-cause report; its fix will be planned in a later phase.

---

## 2. Rules of engagement

1. **Stay in scope.** Only change code that is needed to fix Issue 1. Do not refactor, reformat, rename, or "clean up" unrelated code. For Issue 2, do not change any code.
2. **Find the root cause first.** Do not patch symptoms (for example, simply increasing a timeout or catching and hiding the error). Explain *why* it happens before changing anything.
3. **Ask before risky changes.** Stop and ask before changing any of the following:
   - Environment variables, secrets, or `.env` files
   - Production or staging configuration (domains, CORS, cookie domains, proxies, CDN, hosting settings)
   - Database schema or migrations
   - Third-party service settings (auth provider, payment gateway, storage bucket)
   - Dependency upgrades or new packages
4. **Do not log or expose secrets** (tokens, cookies, keys) in code, logs, commits or the report.
5. **Keep changes small and reviewable.** Use clear commit messages that reference the issue (e.g. `fix(auth): keep session alive on checkout routes (Phase1-Issue1)`).
6. **Do not break other flows.** Login, logout, registration, cart, checkout, order placement and CRM login must all still work after your change.
7. **If something is unclear, document your assumption** in the report rather than guessing silently.

---

## 3. Issue 1: Users are logged out during checkout (P0, must fix)

### 3.1 Problem description

A user who is logged in (either just logged in, or already logged in from an earlier visit) is unexpectedly treated as logged out during checkout:

- **Scenario A, Checkout button:** User is logged in → adds a product to the cart → opens the cart → clicks **Checkout** → the app says the user is not logged in and asks them to log in again.
- **Scenario B, Address step:** User is inside checkout → reaches the step where they add or select a delivery address → the app logs them out with a message like **"Session timed out" / "Session has expired"**.

**Important context:** This issue was reported and "fixed" before, but it has come back (regression). The previous fix did not address the real cause, or something later reverted or bypassed it. Find out what the previous fix was (check git history, PRs, commit messages) and why it did not hold.

### 3.2 Expected behaviour

Once a user is logged in, their session must stay valid across **all** flows (browsing, cart, checkout, address, payment, order confirmation, account pages) until:

- the user explicitly logs out, or
- the session genuinely expires according to a defined, documented policy (and if it can be refreshed, it must be refreshed silently without interrupting the user).

The user must never be logged out in the middle of checkout without a valid reason.

### 3.3 What to investigate

Check each of the following and record what you find (even if it is ruled out):

**Token / session lifecycle**
- How is the session created at login (JWT, server session, auth provider such as Firebase/Supabase/NextAuth/etc.)?
- Access token and refresh token lifetimes. Are they unusually short? Are they in the same units (seconds vs milliseconds)?
- Is there a refresh flow? Is it called before checkout requests? Does it fail silently? Are there race conditions when several requests refresh at the same time?
- Is the refreshed token actually saved back (cookie/storage) and used for the next request?

**Storage and cookies**
- Where is the token stored (httpOnly cookie, localStorage, sessionStorage, memory, state store)?
- Cookie attributes: `Domain`, `Path`, `SameSite`, `Secure`, `HttpOnly`, `Max-Age`/`Expires`.
  - Is the cookie `Path` restricted so it is not sent to `/checkout` or `/api/checkout/*` or `/api/address/*`?
  - Do the checkout or address pages/APIs run on a different subdomain, port or origin (e.g. `www.` vs bare domain, separate API host) so the cookie is not sent?
  - Are cross-origin requests made without `credentials: 'include'` / `withCredentials: true`?
- Is the token stored in memory only and lost on a full page reload or hard navigation into checkout?

**Routing and middleware**
- Auth middleware / route guards on checkout and address routes. Do they read the session differently from the rest of the app (different cookie name, header, key, or secret)?
- Server-side rendering vs client-side: does the server see the user as logged out while the client sees them as logged in (or the reverse)?
- Does the checkout flow do a redirect, full page reload, or open a new origin (e.g. payment provider) that drops the session?
- Is any code calling `logout()`, clearing storage, or clearing cookies on an error (e.g. any 401/403 or a failed address API call treated as "session expired")?

**API layer**
- Which exact request returns 401/403 (or triggers the "session expired" message) at the moment of logout? Capture it.
- Is the auth header/cookie attached to checkout and address API calls in the same way as other calls?
- Does the address API (or a related one like shipping/pincode lookup) return an error that the frontend wrongly interprets as an auth failure?

**Guest vs logged-in cart**
- Is checkout merging a guest cart with a user cart and resetting the session or user ID in the process?

**Environment differences**
- Does the issue happen locally, on staging, and on the live domain? Differences point to cookie domain, HTTPS (`Secure`), or proxy configuration.
- Server and client clock differences that make tokens look expired.

### 3.4 Implementation requirements

- Fix the **root cause**, not just the symptom.
- Use **one consistent** way to read and validate the session across the whole app (pages, API routes, middleware). Remove duplicate or conflicting auth checks only where they are part of this bug.
- If tokens can expire, implement (or repair) **silent refresh** so the user is not interrupted. Only send the user to login when the refresh truly fails.
- Only show "session expired" when the session really is expired. Other errors (validation, network, address API errors) must show their own proper messages.
- After a real session expiry, when the user logs back in they should return to where they were (cart/checkout), with the cart intact.
- Add short code comments where the session logic is not obvious, so it stays understandable.

### 3.5 Tests and verification (required)

Add automated tests where the project's test setup allows (unit, integration and/or end-to-end). At minimum cover:

1. Logged-in user → add to cart → click Checkout → still logged in, checkout page loads.
2. Logged-in user → checkout → add a new address → save → still logged in, address saved.
3. Logged-in user → checkout → select an existing address → continue → still logged in.
4. Full page reload on the checkout page and on the address step → still logged in.
5. Access token expired but refresh token valid → request is refreshed silently, user stays on the page.
6. Refresh token expired/invalid → user is sent to login once, with a clear message, and is returned to checkout after login.
7. Explicit logout → user is logged out everywhere (no regression of logout).
8. An address API validation error → shows a validation message, **does not** log the user out.

Also do a **manual check** on the closest environment to production (staging if available) and list the steps you ran and the result.

Add a regression test specifically named after this bug so it is not reintroduced a third time.

### 3.6 Acceptance criteria

- [ ] Root cause identified and explained in plain language.
- [ ] Explanation of why the previous fix did not hold.
- [ ] Fix implemented; no unrelated code changed.
- [ ] Scenarios A and B can no longer be reproduced.
- [ ] All test cases in 3.5 pass; existing tests still pass.
- [ ] Login, logout, registration, cart and order placement still work.
- [ ] Any config change that needs to be applied on staging/production is listed clearly (not applied without approval).

---

## 4. Issue 2: CRM product images are not saved (P1, investigate only)

### 4.1 Problem description

When a new item (product) is created in the **CRM** and the user uploads one or more images, the images are not stored anywhere. As a result, when that product is shown on the **website**, the product image is missing.

### 4.2 Your task

**Do not fix this in Phase 1.** Trace the full path of an image and report exactly where and why it breaks. The fix will be planned in a later refactoring phase based on your report.

### 4.3 What to trace

Follow the image through each stage and record what happens at each one:

1. **CRM form (frontend)**
   - Is the file actually selected and attached to the request? (`multipart/form-data`, base64, pre-signed URL?)
   - Is the upload triggered at all, or does the form submit the product before uploads finish?
   - Any client-side errors swallowed silently?
2. **Upload API / backend**
   - Which endpoint receives the image? Does the request reach it? What status does it return?
   - File parsing middleware (e.g. multer/busboy/formidable), field name mismatches, file size or type limits, body size limits on the server or proxy.
3. **Storage**
   - Where should images go (local disk, S3, Cloudinary, Firebase Storage, Supabase Storage, etc.)?
   - Are the credentials, bucket name, region and permissions configured in each environment? (Report only; **do not** print secret values.)
   - If local disk: is the folder writable and persistent on the host (ephemeral filesystems on serverless/container hosts lose files)?
4. **Database**
   - Is the image URL/path saved on the product record? Correct field name? Saved for multiple images?
   - Is the product saved before the upload result is available, leaving the field empty?
5. **Website rendering**
   - What field does the website read for the product image? Does it match what the CRM writes?
   - Is the URL complete (absolute vs relative, correct base URL/CDN domain)?
   - Image domain allow-lists (e.g. Next.js `images.domains`/`remotePatterns`), CORS, or access permissions on the bucket.
6. **Existing data**
   - Check a few existing products in the database: do any have images? If some do, what is different about how they were created?

### 4.4 Deliverable for Issue 2

A written finding (in the report, section 5) containing:

- The exact stage(s) where the flow breaks, with file paths and line references.
- The root cause in plain language.
- Evidence (logs, network responses, DB records, screenshots), with secrets removed.
- Whether existing products are affected and how many (if it can be checked safely).
- A **proposed** fix approach with options and trade-offs, and an estimate of effort, for discussion in the next phase.
- Any risks or dependencies (e.g. storage provider account, migration of existing products).

### 4.5 Acceptance criteria

- [ ] Every stage in 4.3 checked and documented.
- [ ] Root cause stated with evidence.
- [ ] Proposed fix described but **not implemented**.
- [ ] No code or configuration changed for this issue.

---

## 5. Final report (required format)

When finished, produce a report named `refactoring-phase-1-report.md` with this structure:

```markdown
# FICCADO Refactoring Phase 1: Report

## Summary
- Issue 1: <Fixed / Partially fixed / Blocked> — one-line summary
- Issue 2: <Root cause found / Not found> — one-line summary

## Issue 1: Session lost during checkout
### Root cause
### Why the previous fix did not hold
### Changes made
| File | Change | Reason |
### Tests added / updated
### Verification steps and results (automated + manual)
### Config changes needed (not applied, need approval)
### Risks / follow-ups

## Issue 2: CRM images not saved
### Flow traced (upload → storage → DB → website)
| Stage | Status (OK / Broken / Unknown) | Notes |
### Root cause
### Evidence
### Impact on existing data
### Proposed fix (for next phase)
### Open questions

## Assumptions and questions for the team
```

---

## 6. Definition of done for Phase 1

- Issue 1 is fixed, tested, verified and explained.
- Issue 2's root cause is documented with a proposed fix, and nothing was changed for it.
- No unrelated code was changed.
- The report in section 5 is complete.
