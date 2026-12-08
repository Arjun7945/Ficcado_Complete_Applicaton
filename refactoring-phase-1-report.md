# FICCADO Refactoring Phase 1: Report

**Date:** 2026-12-07 · **Branch:** `fic/completeService` (changes uncommitted, as requested) · **Spec:** `refactoringReq/refactoring-phase-1-report.md`

## Summary
- **Issue 1: Fixed** (automated verification complete; manual check in the reporter's browser pending). The CRM admin's login cookie hid the customer's session on every `/api/customer/*` call, so shoppers who were also signed in to the CRM in the same browser were logged out at checkout. Fixed in one backend filter; frontend hardened per §3.4.
- **Issue 2: Root cause found.** Images *are* saved (in Postgres), but the backend returns gateway-relative URLs (`/api/public/items/…`) that the website and the CRM both resolve against their own origin, so every image request returns 404 and a placeholder is shown. A second, probable break: uploads over 1 MB are rejected by Spring's default multipart limit and the CRM hides the failure.

---

## Issue 1: Session lost during checkout

### Root cause

**In plain language:** browsers share cookies between all ports of the same host. On `localhost`, the CRM admin app (`:3001`) and the storefront (`:3000`) therefore share one cookie jar, and every storefront request to the gateway carries **both** the customer cookie (`ficcado_customer_session`) and the admin cookie (`ficcado_session`). The CRM backend checks the **admin** cookie first. When it found a valid admin login, it treated the request as the admin's, and the customer check was skipped entirely. Every customer endpoint (addresses, session keep-alive, profile, orders) then rejected the request, and the storefront concluded that the customer's session had expired.

**Technically:**

1. `JwtAuthenticationFilter` (admin) runs before `CustomerJwtAuthenticationFilter` and authenticated any request carrying a valid `ficcado_session`, including `/api/customer/**` ([JwtAuthenticationFilter.java](crm/backend/ficcado_crm_backend/src/main/java/com/aps/ficcado_crm_backend/security/JwtAuthenticationFilter.java)).
2. The customer filter does nothing if a request is already authenticated (`CustomerJwtAuthenticationFilter.java:48-49`), so the valid customer cookie was never read.
3. `/api/customer/**` requires `ROLE_CUSTOMER` → `AccessDeniedException` → 403. On a real Tomcat server, `sendError(403)` is forwarded to `/error`. That dispatch passes through Spring Security without the request's authentication and becomes the entry point's **401 "Customer session missing or expired"**. The gateway (`proxy_intercept_errors on`, `error_page 401 /401.json`) returns it as its standard session-expired body. For `/api/customer/auth/me` (permit-all), the controller receives an admin principal, sees no customer, and returns 401.
4. The frontend treats any 401 as an expired session:
   - **Scenario A:** the keep-alive `POST /api/customer/session/touch` (sent ≤ every 2 min on user activity) got 401 → `CustomerAuthContext` cleared the customer → the next "Go To Checkout" showed "not logged in".
   - **Scenario B:** `POST /api/customer/profile/addresses` got 401 → toast "Your session has expired. Please sign in to save your address."

`/api/cart` and `/api/wishlist` kept working throughout: they are served by the website-data service, which has no admin filter and trusts the gateway's `auth_request` check, which reads the customer cookie correctly.

**Evidence (no secrets):**
- **Gateway access log, reporter's browser (Edge, `localhost:3000`), 2026-12-07 UTC.** Each sign-in lasted until the first keep-alive, and in the same second `/api/cart` returned 200 while `/api/customer/*` returned 401:

  | Time (UTC) | Request | Status |
  |---|---|---|
  | 10:14:07 | `POST /api/customer/auth/login` | 200 |
  | 10:14:07 | `GET /api/customer/profile/addresses` | **401** |
  | 10:14:07–08 | `POST /api/cart/merge`, `GET /api/cart`, `GET /api/wishlist` | 200 |
  | 10:16:05 | `POST /api/customer/session/touch` | **401** (Scenario A: client logs out) |
  | 10:16:47 | `POST /api/customer/auth/login` | 200 |
  | 10:19:36 | `POST /api/customer/session/touch` | **401** |
  | 10:19:56 | `POST /api/customer/auth/login` | 200 |
  | 10:20:07 | `POST /api/customer/profile/addresses` | **401** (Scenario B) |
  | 10:20:07 | `GET /api/customer/session` → `GET /api/customer/auth/me` | 200 → **401** |

  From 10:13 to 10:31, every Edge request to `/api/customer/{profile,session/touch,auth/me,orders}` returned 401, with zero 200s. Identical requests from a clean automated browser from 10:48 onwards all returned 200.
- The CRM backend process had been running since 09:53 UTC, with no restart between the failing and the passing requests.
- The reporter's browser holds both `ficcado_customer_session` and `ficcado_session` for `localhost`.
- `CheckoutSessionLossRegressionTest` reproduces it: with both cookies, addresses `GET`/`POST` return 403 and `/me` and touch return 401. With the fix, all pass. Reverting only the fix turns 4 of the 6 tests red again.

**Ruled out (checked and recorded as required by §3.3):**

| Area | Finding |
|---|---|
| Session model | Opaque 256-bit session ID in Redis (`session:cust:<sha256>`) carried in a signed JWT (`sid` claim) in the HttpOnly cookie. Policy: **30 min sliding idle**, **24 h absolute**. JWT backstop is 30 days, cookie `Max-Age` is 24 h. Units are consistent (seconds). There is no access/refresh token pair: the sliding Redis TTL *is* the refresh mechanism. |
| Silent refresh | Every user-initiated `/api/customer/*` request and the client keep-alive (`touch`) slide the TTL atomically (`SET … XX`, so no resurrection race). Verified live: TTL returns to 1799 s after a customer request. |
| Cookie attributes | `Path=/; HttpOnly; SameSite=Lax`; `Secure` when HTTPS or `SESSION_COOKIE_SECURE=true`; host-only. Not path-restricted; sent to checkout and address APIs. |
| Origins / credentials | Storefront `localhost:3000` → gateway `localhost:8000` is same-site; all calls use `credentials: 'include'`. Live check: cookie stored and sent. |
| Token storage | Cookie only (VW-028). The UI caches only `{id, firstName}` in localStorage for pre-hydration. |
| Middleware / route guards | Checkout has no server-side guard; the client guard reads the same `CustomerAuthContext`. Gateway `auth_request` reads the same cookie as the backend. |
| Duplicate / blank cookies | Tested: a blank duplicate does not break customer endpoints; a stale cookie with `Path=/` breaks all routes (not the observed pattern). The reporter has exactly one customer cookie. |
| Address API errors | Validation returns **400** with a message (verified live). Not an auth failure. |
| Guest → user cart merge | `POST /api/cart/merge` does not touch the session or the user ID. |
| Max 5 sessions per customer | Only login/register create sessions; the newest is never evicted. |
| Clock skew | All expiry maths is server-side (`Instant.now()` in the CRM). |
| Redis / backend restarts | No restart in the failure window. Redis uses AOF persistence. |

**Related production risk found during the investigation (same symptoms, different trigger).** If the storefront and the gateway are on **different sites** (different registrable domain, or http vs https), Chrome blocks the `SameSite=Lax` cookie (`SchemefulSameSiteLax`):
- Login returns 200 with the profile, so the UI shows the user as signed in.
- But no cookie exists, so the first session check logs them out (Scenario A) and the address save returns 401 (Scenario B).

Reproduced in Chromium from `127.0.0.1:3001` → `localhost:8000`. The checked-in env templates point at exactly such a split (see *Config changes needed*). The frontend now detects this at sign-in (see below); the real fix is configuration.

### Why the previous fix did not hold
The bug only appears while a **valid CRM admin session exists in the same browser**. That made it intermittent from the team's point of view (it comes and goes with the admin login, whose JWT lasts 24 h), and **every previous verification used a clean, automated browser profile** that never had the admin cookie. Examples: the P3 diagnosis ("In a real Chrome browser instance via Playwright…") and `19d1b63` ("Playwright E2E customer journey 7/7"). So each fix "passed" without the trigger ever being present.

| Commit | What it did | Why it did not fix the cause |
|---|---|---|
| `ea7dc7b`, `280e541` (Part 3) | Made the auth context keep state on non-401 errors; added a 401 entry point; throttled route checks. | Treated the client state wipe, not the reason the server answered 401. |
| `c66681b` | Raised the idle timeout to 1 h. | The session was never idling out. |
| `88f2daf`, `0065039` | Stored the JWT in localStorage, sent `Authorization: Bearer`, double-checked `/me` before purging. | The admin filter still claimed the request first. |
| `19d1b63` (cleanup, VW-028) | Removed the localStorage token (a correct security change); idle timeout set to 30 min. | Did not cause the bug: the faulty filter interaction has existed since Phase 5 (`4a849a0`). |

### Changes made
| File | Change | Reason |
|---|---|---|
| [crm/…/security/JwtAuthenticationFilter.java](crm/backend/ficcado_crm_backend/src/main/java/com/aps/ficcado_crm_backend/security/JwtAuthenticationFilter.java) | `shouldNotFilter()` returns true for `/api/customer/` paths. `/api/customers` (admin directory) is unaffected. | **Root-cause fix:** customer endpoints are authenticated only by the customer filter, so an admin cookie can no longer hide the customer session. Admin tokens were never valid there anyway (role separation). |
| [website/frontend/src/context/CustomerAuthContext.tsx](website/frontend/src/context/CustomerAuthContext.tsx) | (a) After a successful login/register, confirm the server sees the session (`GET /api/customer/session`) before showing the user as signed in; otherwise show "We couldn't keep you signed in on this browser…" and log a console error. A transient network error does not block sign-in. (b) Inactivity logout no longer redirects to `/login` (that route does not exist; it returned 404). It stays on the current page with a notice. | (a) The UI must never claim "signed in" when the browser refused the cookie (the cross-site case above). This turns a silent logout at checkout into a clear message at sign-in. (b) §3.4: after a real expiry the user returns to where they were. `/checkout` shows its own sign-in prompt, and the server-side cart reloads intact after sign-in. |
| [website/frontend/src/lib/api/client.ts](website/frontend/src/lib/api/client.ts) | `isSessionExpiredError` reduced to its actual behaviour (`ApiError` with status 401), with a comment explaining why. | The old body's code/message checks were dead code (it returned `true` for every 401), which hid the logic. With the backend fix, a 401 on customer routes only means "no customer session". 400 / 429 / 5xx / timeouts are never shown as expiry. |

No configuration, env, schema, dependency or third-party setting was changed.

### Tests added / updated
| Test | Type | Covers |
|---|---|---|
| [CheckoutSessionLossRegressionTest.java](crm/backend/ficcado_crm_backend/src/test/java/com/aps/ficcado_crm_backend/security/CheckoutSessionLossRegressionTest.java) | Spring Boot integration (real filter chain, Postgres, Redis, real tokens) | **Named regression for this bug.** Admin + customer cookie on addresses `GET`/`POST`, `/me`, touch; validation stays 400; customer cookie alone OK; admin cookie alone cannot reach customer endpoints. |
| [checkout-session-loss.regression.spec.ts](website/frontend/tests/e2e/checkout-session-loss.regression.spec.ts) | Playwright against the live local stack, nothing mocked | Spec §3.5 cases 1–8, plus the root-cause scenario (CRM admin signed in to `:3001` in the same browser; needs `E2E_ADMIN_EMAIL` / `E2E_ADMIN_PASSWORD`, otherwise skipped). |

Mapping to §3.5: (1) Checkout loads; (2) new address saved; (3) existing address selected; (4) reload on checkout and on the address step; (5) silent sliding refresh: TTL decays, then a user request restores it (adapted: there is no refresh token, see assumptions); (6) invalid session → sign-in prompt shown once → back on `/checkout` with the cart intact; (7) logout revokes the server session and other tabs; (8) server validation error (address > 500 chars) shows its message, not "expired", and the session stays active.

### Verification steps and results (automated + manual)
| Check | Result |
|---|---|
| CRM backend full suite `./mvnw -o test` | **242 / 242 pass**, BUILD SUCCESS (includes the 6 new tests) |
| New regression test with the fix reverted | 4 failures (`expected 200 but was 401/403`), proving the test catches the bug |
| Website unit tests `npm test` | **56 / 56 pass** (includes the VW-028 "no token in storage" guard) |
| `tsc --noEmit`, `eslint src tests` | Clean |
| New Playwright suite (chromium) | **8 passed, 1 skipped** (root-cause case needs CRM admin credentials) |
| Existing `tests/e2e/checkout-journey.spec.ts` | Fails **both before and after** this change: it targets a removed guest form (`#checkout-name`). Pre-existing, unrelated. |
| Live HTTP checks through the gateway (curl) | Session, me, addresses (201), validation (400), touch: all correct |
| website-data and payment backends | Not changed, suites not run |
| **Manual check (reporter's Edge, signed in to CRM + storefront)** | **Pending.** Steps: stay signed in to the CRM at `:3001`; at `:3000` sign in, add to bag, open the bag, Go To Checkout, add and save an address, press F5. Expected: no "not logged in", no "session expired". No staging environment was available; local is the closest environment. |

The running CRM backend (`mvn spring-boot:run` with devtools) hot-reloaded the fix during this work; no manual restart was needed.

### Config changes needed (not applied, need approval)
The team approved the approach "host the gateway on a same-site subdomain". The env templates currently disagree with each other:

| Setting | Current template value | Problem | Proposed |
|---|---|---|---|
| `NEXT_PUBLIC_SITE_URL` (`website/frontend/.env.production`) | `https://ficcado.in` | Different domain from the gateway → cookie blocked | Decide **one** domain (`.in` or `.com`) |
| `NEXT_PUBLIC_GATEWAY_URL` (`infra/env/website-frontend.env.example`, `.env.example`) | `https://www.ficcado.com/api` | Different site from `ficcado.in`; the trailing `/api` plus client paths `/api/…` produce `/api/api/…` | `https://api.<site-domain>` (HTTPS, no `/api` suffix) |
| `PUBLIC_SITE_ORIGIN`, `CORS_ALLOWED_ORIGINS` (`infra/env/crm.env.example`) | `www.ficcado.com` | Must equal the real storefront origin, or the CSRF origin check returns 403 on every customer POST | Storefront origin(s) |
| nginx `$cors_origin` regex (`infra/gateway/nginx.conf.template`) | localhost, `ficcado.in`, `*.ficcado.in` | `ficcado.com` not allowed | Match the chosen domain |
| `SESSION_COOKIE_SECURE` | `true` | Correct for HTTPS; the gateway must also forward `X-Forwarded-Proto` | Keep |
| CRM admin host | — | Host the CRM on its own host (e.g. `admin.<domain>`) so host-only cookies never overlap (defence in depth; the code fix already handles overlap) | `admin.<domain>` |

### Risks / follow-ups
1. **`/error` dispatch masks 403 as 401** on the real server (any `sendError(403)` becomes "Customer session missing or expired"). After this fix it cannot happen on customer routes, but it hides real authorization errors elsewhere. Suggested: `.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()`. Not changed (scope).
2. **Keep-alive coverage:** `/api/cart`, `/api/wishlist` and payment calls validate the session **read-only** at the gateway, so they don't slide the 30-min window. Staying signed in depends on the client keep-alive, which only fires on DOM activity at most every 2 min and "fails open" on non-401 errors.
3. `/api/customer/auth/me` shares the **10 req/min** login rate limit (`auth_limit`). Frequent full reloads plus a sign-in can return 429 on sign-in. (The E2E suite waits these out.)
4. `tests/e2e/checkout-journey.spec.ts` is stale and should be rewritten or removed.
5. Local test data was created in the dev DB `ficcado_data`: customers `phase1.test.*@example.com` and `e2e.phase1.*@example.com`, with their addresses and cart rows. They are safe to delete.

---

## Issue 2: CRM images not saved
No code or configuration was changed for this issue.

### Flow traced (upload → storage → DB → website)
| Stage | Status | Notes |
|---|---|---|
| 1. CRM form (`crm/ficcado_crm_app/app/(app)/dashboard/items/page.tsx:205-262`) | OK, with a UX defect | Creates the item first (`POST /api/items`), then uploads each file as `multipart/form-data`, field `file`, via the Next proxy `app/api/items/[id]/images/route.ts`. Failed uploads are only `logger.error`ed: the success banner then reads "Item … created successfully." with no warning (lines 244-249, 258). |
| 2. Upload API (`ItemImageController` `POST /api/items/{id}/images`) | OK ≤ 1 MB; **probably broken > 1 MB** | Field name matches (`@RequestParam("file")`). `spring.servlet.multipart.*` is not set anywhere, so Spring Boot 3.4's default **1 MB per file** applies, while the UI says "up to 5MB" and `MediaStorageService` allows 10 MB. Larger files → 413 `MaxUploadSizeExceededException`, silently swallowed by stage 1. *Not exercised live (needs CRM admin credentials); high confidence from configuration.* |
| 3. Storage (`ItemImageService.uploadImage`) | OK | R2 is used only when `R2_ACCOUNT_ID`, `R2_ACCESS_KEY_ID` and `R2_SECRET_ACCESS_KEY` are set; otherwise images are processed (WebP full + thumbnail) and stored as bytes in Postgres `item_image_blobs` (Decision Q4). Locally R2 is not configured, so the DB is used. Persistent, so no ephemeral-filesystem risk. |
| 4. Database | OK | `item_images` rows hold `image_url` / `thumbnail_url` = `/api/public/items/{itemId}/images/{imageId}/{full\|thumb}`, plus 2 blob rows per image. The upload runs after the item exists, so there is no empty-field race. Multiple images are supported (max 10). |
| 5a. Website rendering | **Broken** | The API returns `img: "/api/public/items/1/thumbnail"`, `images: ["/api/public/items/1/images/1/full", …]`: **relative to the gateway**. `ProductCard` passes them to `next/image`, so the request goes to `localhost:3000/_next/image?url=/api/public/…` (the storefront origin) → **404** → `onError` → `placeholder.webp`. No URL is prefixed with `NEXT_PUBLIC_GATEWAY_URL`, and `next.config.ts` has no `images.remotePatterns` for the gateway host. |
| 5b. CRM rendering | **Broken** | `<img src={img.thumbnailUrl}>` and `ItemThumbnail` resolve `/api/public/…` against `localhost:3001` → **404**. Right after uploading, the admin sees no images, so it looks as if nothing was saved. |
| 6. Existing data | Affected | Local DB: 1 item ("Camera Blue"), 9 images, 18 blobs. **All 9 images are affected** (1 of 1 items with images). |

### Root cause
Commit `19d1b63` (Wave 3, VW-004/VW-026) moved images from base64 `data:` URLs, which render anywhere, to binary rows served by new backend endpoints, and changed the stored URLs to **gateway-relative paths**. The design note (`docs/design/images-and-caching.md`) assumed this needed "zero changes to … frontend code". But a relative path is resolved by the browser against **the page's** origin: the storefront (`:3000`) or the CRM (`:3001`), never the gateway (`:8000`). The images are saved correctly; neither app can display them, so to users they look unsaved.

Secondary (probable): files over 1 MB are rejected by the default multipart limit, and the CRM reports success anyway.

### Evidence
- **Gateway serves the images:** `GET localhost:8000/api/public/items/1/thumbnail` → `200 image/webp 5212B`; `…/images/1/full` → `200 image/webp 36049B`.
- **Same paths on the app origins:** `localhost:3000/api/public/items/1/thumbnail` → 404; `localhost:3000/_next/image?url=%2Fapi%2Fpublic%2Fitems%2F1%2Fthumbnail…` → 404; `localhost:3001/api/public/items/1/images/1/thumb` → 404.
- **Browser (Chromium, homepage):** the first product card's `<img>` resolved to `/_next/image?url=%2Fimages%2Fplaceholder.webp…`; the failed request was `404 /_next/image?url=%2Fapi%2Fpublic%2Fitems%2F1%2Fthumbnail&w=320&q=75`.
- **DB (non-sensitive columns only):** `item_images` ids 1–9 for item 1, `display_order` 1–9, URLs as above, uploaded 2026-12-07 10:10:51–54 UTC; `item_image_blobs` holds 18 rows.

### Impact on existing data
All images stored since `19d1b63` are affected; on the local DB that's all 9 images of the only item that has any. The fix needs **no data migration** if the absolute URL is built at response time (option A below). Production counts were not checked (no access).

### Proposed fix (for next phase)
| Option | Description | Trade-offs | Effort |
|---|---|---|---|
| **A (recommended)** | The backend builds **absolute** media URLs at response time from a new setting (e.g. `app.media.public-base-url = https://api.<domain>`). The DB keeps relative paths. Add the gateway (and future R2) host to `images.remotePatterns` in the storefront's `next.config.ts`. | One source of truth; works for both apps and for future R2 (already absolute). Needs one new env value per environment. | ~0.5–1 day incl. tests |
| B | Each frontend gets a `resolveMediaUrl()` that prefixes `/api/…` paths with the gateway URL. | No backend change, but every image consumer in two apps must remember to use it. | ~0.5 day |
| C | Next.js rewrites in both apps: `/api/public/items/:path*` → gateway. | Relative URLs then work unchanged, but all image bytes flow through the Next servers. Ties into the Issue 1 domain decision. | ~0.5 day |

Also, whichever option is chosen:
- Set `spring.servlet.multipart.max-file-size` / `max-request-size` (e.g. 10 MB / 12 MB) and align the UI text.
- Surface failed uploads in the CRM create flow ("Item created, but 2 of 3 images failed: file too large").
- Test 2–5 MB phone photos end-to-end.

### Open questions
1. Production image storage: stay on Postgres blobs (Decision Q4) or enable Cloudflare R2? If R2, its `https://media.ficcado.store` URLs also need `remotePatterns`.
2. Final production domains (`ficcado.in` vs `ficcado.com`) and the gateway host. These determine `app.media.public-base-url` and also Issue 1's config.
3. Desired maximum upload size per image.

---

## Assumptions and questions for the team
1. **Report location:** the spec file already carries the required name `refactoring-phase-1-report.md` in `refactoringReq/`. To avoid overwriting it, this report is at the repository root with the same name.
2. **"Access/refresh token" tests (§3.5 cases 5–6):** FICCADO has no access/refresh token pair; the session is an opaque Redis entry with a sliding idle TTL. Case 5 is therefore tested as "user activity silently extends the session", and case 6 as "an invalid or expired session shows one sign-in prompt and returns to checkout".
3. **Session policy (documented, unchanged):** 30-min sliding idle (a "Still there?" prompt at 25 min), 24-h absolute lifetime, max 5 concurrent sessions per customer.
4. **Environments:** only local was available. The root cause is specific to sharing a host between the CRM and the storefront (true on `localhost`). The cross-site cookie risk applies to staging and production if domains differ, which needs confirmation.
5. **Commits:** left uncommitted at the owner's request. Suggested messages:
   - `fix(auth): admin cookie must not hide customer session on /api/customer routes (Phase1-Issue1)`
   - `fix(storefront): verify session after sign-in and keep user on page after inactivity logout (Phase1-Issue1)`
   - `test(e2e): Phase1-Issue1 checkout session regression suite`
