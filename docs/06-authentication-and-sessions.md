# 06 — Authentication & Session Management

**Purpose**: In-depth specification of Ficcado's session model, Redis sliding session architecture, ambient HttpOnly cookie mechanics, CSRF defenses, NGINX gateway subrequest authorization, administrative login protection, and brute-force defenses.  
**Audience**: Security engineers, backend developers, frontend architects, and penetration testers.  
**Last-Reviewed**: 2026-11-22  

---

## 1. Zero-Trust Ambient Session Architecture

Ficcado intentionally rejects the traditional single-page application pattern of storing JWT bearer tokens in browser `localStorage` or `sessionStorage`. All authenticated operations rely on opaque cryptographic session tokens stored exclusively inside ambient, secure, `HttpOnly` cookies managed by the edge gateway and validated against dedicated Redis session instances.

### Key Security Attributes
- **Cookie Name**: `FICCADOSESSID` (Storefront Customer) / `FICCADOADMINSESSID` (CRM Admin)
- **Flags**: `HttpOnly; SameSite=Lax; Secure` (in production) `; Path=/`
- **Session Sliding Window**: 30 minutes of idle inactivity. Every valid authenticated request extends the expiration timestamp by 30 minutes.
- **Absolute Session Maximum**: 24 hours. Regardless of activity, sessions expire after 24 hours to enforce credential re-validation.
- **Opaque Token Storage**: The client receives a high-entropy 256-bit random string. The server stores only the SHA-256 hash of this token in Redis as the key (`ficcado:session:<hash>`), preventing database or cache dump leaks from compromising live sessions.

---

## 2. Authentication & Gateway Subrequest Flow

```mermaid
sequenceDiagram
    autonumber
    actor User as Shopper / Admin
    participant Gateway as NGINX Gateway (:8000)
    participant AuthSvc as Website-Data Auth (:8081)
    participant Redis as Redis Session (:6380)
    participant Upstream as Protected Service (CRM/Cart)

    Note over User,Gateway: 1. Login Phase
    User->>Gateway: POST /api/v1/auth/login (Credentials)
    Gateway->>AuthSvc: Forward login credentials
    AuthSvc->>AuthSvc: Verify Argon2/BCrypt password hash
    AuthSvc->>Redis: SET ficcado:session:<hash> (TTL: 1800s, AbsoluteMax: 86400s)
    AuthSvc-->>Gateway: 200 OK + Set-Cookie: FICCADOSESSID=<token>
    Gateway-->>User: 200 OK + Set-Cookie (HttpOnly, Secure, SameSite=Lax)

    Note over User,Upstream: 2. Authenticated Request (Subrequest Pattern)
    User->>Gateway: GET /api/v1/cart (Cookie: FICCADOSESSID=<token>)
    Gateway->>Gateway: Intercept via auth_request /internal/v1/sessions/validate
    Gateway->>AuthSvc: Subrequest: Validate Cookie
    AuthSvc->>Redis: GET ficcado:session:<hash>
    alt Session Valid & Not Expired
        Redis-->>AuthSvc: Session Payload (userId=42, role=CUSTOMER)
        AuthSvc->>Redis: EXPIRE ficcado:session:<hash> 1800 (Slide TTL)
        AuthSvc-->>Gateway: 200 OK (X-User-Id: 42, X-User-Role: CUSTOMER)
        Gateway->>Upstream: Forward request + X-User-Id: 42 + X-Gateway-Secret
        Upstream-->>Gateway: 200 OK (Cart Data)
        Gateway-->>User: 200 OK (Cart Data)
    else Session Missing or Expired
        AuthSvc-->>Gateway: 401 Unauthorized
        Gateway-->>User: 401 Unauthorized (Redirect to /login)
    end
```

---

## 3. Session Lifecycle & Sliding Mechanics

### 3.1 Redis Data Structure
Sessions are stored as Redis Hashes with the following fields:
```text
Key: ficcado:session:<sha256(raw_cookie_token)>
Type: Hash
TTL: 1800 seconds (sliding)
Fields:
  - customer_id: "42"
  - email: "customer@ficcado.com"
  - role: "CUSTOMER"
  - created_at: "1732310400"
  - absolute_expires_at: "1732396800"
  - last_ip: "203.0.113.10"
  - user_agent: "Mozilla/5.0..."
```

### 3.2 Sliding vs Absolute Enforcement
On every authenticated request intercepted by the session validator:
1. `GET` session key from Redis.
2. If key does not exist, return `401 Unauthorized`.
3. Check `absolute_expires_at`:
   $$\text{now} \ge \text{absolute\_expires\_at} \implies \text{Session Expired}$$
   If expired, delete key from Redis and return `401 Unauthorized`.
4. Otherwise, calculate remaining time until absolute expiration:
   $$\text{remaining} = \text{absolute\_expires\_at} - \text{now}$$
   $$\text{new\_ttl} = \min(1800, \text{remaining})$$
5. Update Redis TTL: `EXPIRE key new_ttl`.
6. Inject downstream identity headers (`X-User-Id`, `X-User-Email`, `X-User-Role`).

---

## 4. CSRF Defense Architecture

Because ambient cookies are automatically attached by browsers to cross-site requests, Ficcado employs strict defenses:
1. **`SameSite=Lax` Cookie Policy**:
   - Blocks cookie transmission on cross-origin `POST`, `PUT`, `DELETE`, and AJAX mutations.
   - Permits top-level navigational `GET` links from external search engines or emails.
2. **Double-Submit Anti-CSRF Token (`X-CSRF-Token`)**:
   - For all mutating state endpoints (`POST`, `PUT`, `DELETE`), the frontend fetches an ephemeral anti-CSRF token on load via `GET /api/v1/auth/csrf`.
   - The token must be returned in the `X-CSRF-Token` HTTP header.
   - Spring Security rejects mutating requests with `403 Forbidden` if the header is absent or does not match the session-bound CSRF token.
3. **Origin & Referer Validation**:
   - The edge gateway checks the `Origin` header on mutating requests. Requests originating from unknown domains are blocked immediately at the proxy layer with `403 Invalid Origin`.

---

## 5. Administrative Authentication & Brute-Force Lockout

### 5.1 Admin Portal Separation
Administrative accounts (`admin_users`) are stored in the CRM schema (`ficcado_data`) and completely decoupled from public customer accounts (`ficcado_website_data`). An admin account cannot log into the storefront, and customer credentials cannot access the CRM dashboard.

### 5.2 Multi-Tier Rate Limiting & Account Lockout
To prevent credential stuffing and automated dictionary attacks:
1. **NGINX Edge Rate Limiting**:
   - The `/api/v1/admin/auth/login` route is protected by NGINX `limit_req_zone` keyed on `$binary_remote_addr`.
   - Strict burst ceiling of 5 requests per minute per IP.
2. **Exponential Backoff & Account Lockout**:
   - In `AdminAuthController`:
     - Failed login increments `failed_attempts` in `admin_users`.
     - At 5 failed attempts: Account status set to locked, `locked_until` set to $\text{now} + 15\text{ minutes}$.
     - At 10 failed attempts: Lockout extended to 2 hours, and a high-priority security alert is dispatched to RabbitMQ.
   - Successful login resets `failed_attempts = 0` and clears `locked_until`.
3. **Timing-Safe Password Verification**:
   - Password hash verification uses BCrypt/Argon2 with work factor 12.
   - Even when a username is not found, a dummy hash calculation is performed to maintain constant response timing, neutralizing user enumeration attacks.

---

## 6. Internal Service-to-Service Trust Boundary

Once a request passes the edge gateway:
1. The gateway sets the header `X-Gateway-Secret: <INTERNAL_GATEWAY_SECRET>`.
2. All downstream Spring Boot microservices validate this secret using `GatewaySecretFilter`.
3. Any direct HTTP request from within the network lacking this secret is rejected with `403 Forbidden`.
4. Downstream services trust `X-User-Id` and `X-User-Role` headers *only* when the valid gateway secret is verified.
