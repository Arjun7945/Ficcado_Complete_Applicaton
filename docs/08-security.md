# 08 — Security Architecture & Defenses

**Purpose**: Exhaustive documentation of Ficcado's defense-in-depth security controls, threat models, cryptographic protocols, rate-limiting perimeters, residual risk registry, and mandatory owner actions for production deployment.  
**Audience**: Security engineers, compliance auditors, penetration testers, and system owners.  
**Last-Reviewed**: 2026-11-22  

---

## 1. Defense-in-Depth Security Model

Ficcado implements security across every layer of the technology stack: Edge Gateway, Network, Application, Data Storage, and Secrets Management.

```mermaid
graph TD
    subgraph Layer 1: Edge & Gateway
        TLS["TLS 1.3 / Strict HSTS"]
        CSP["Content Security Policy (CSP)"]
        RateLimit["Redis-Backed Edge Rate Limiting"]
        HeaderSec["X-Frame-Options, X-Content-Type, Referrer-Policy"]
    end

    subgraph Layer 2: Network & Perimeter
        DockerNet["Isolated Docker Bridge Networks"]
        GatewaySecret["X-Gateway-Secret Header Validation"]
        ProxyIPs["Trusted Real-IP Restriction"]
    end

    subgraph Layer 3: Application & Logic
        Argon2["BCrypt / Argon2 Password Hashing (Cost 12)"]
        SlidingAuth["HttpOnly Ambient Sliding Sessions"]
        AntiCSRF["Double-Submit X-CSRF-Token"]
        ConstantTime["Constant-Time Crypto Comparisons"]
        SSRF["Strict Egress Domain Whitelisting"]
    end

    subgraph Layer 4: Data & Persistence
        PessimisticLocks["Advisory & Pessimistic DB Locks"]
        Deduplication["Normalized Media BLOBs (SHA-256)"]
        AuditLogs["Append-Only Audit Logs"]
        NoEnvGit[".env & Secret Git Exclusions"]
    end

    TLS --> DockerNet
    CSP --> DockerNet
    RateLimit --> DockerNet
    DockerNet --> Argon2
    GatewaySecret --> SlidingAuth
    Argon2 --> PessimisticLocks
    SlidingAuth --> AuditLogs
```

---

## 2. Gateway & Perimeter Security Controls

### 2.1 Content Security Policy (CSP) & HTTP Headers
The NGINX gateway injects the following security headers on all responses:
- **`Content-Security-Policy`**:
  ```text
  default-src 'self';
  script-src 'self' 'unsafe-inline' 'unsafe-eval' https://checkout.razorpay.com;
  style-src 'self' 'unsafe-inline' https://fonts.googleapis.com;
  img-src 'self' data: https: blob:;
  font-src 'self' https://fonts.gstatic.com data:;
  connect-src 'self' https://api.razorpay.com https://lumberjack.razorpay.com;
  frame-src 'self' https://api.razorpay.com https://checkout.razorpay.com;
  object-src 'none';
  base-uri 'self';
  form-action 'self';
  ```
- **`Strict-Transport-Security`**: `max-age=31536000; includeSubDomains; preload` (enforces HTTPS strictly for 1 year).
- **`X-Frame-Options`**: `DENY` (prevents clickjacking attacks).
- **`X-Content-Type-Options`**: `nosniff` (prevents MIME-type sniffing).
- **`Referrer-Policy`**: `strict-origin-when-cross-origin`.
- **`Permissions-Policy`**: `camera=(), microphone=(), geolocation=(), payment=(self "https://checkout.razorpay.com")`.

### 2.2 Edge Rate Limiting Zones
NGINX defines dedicated rate-limiting zones using `limit_req_zone`:
1. **Public Browsing (`browse_zone`)**: 60 requests/minute per IP with a burst of 20 (`nodelay`).
2. **Customer Authentication (`auth_zone`)**: 10 requests/minute per IP with a burst of 5 (for `/api/v1/auth/**`).
3. **Payment Initiation (`payment_zone`)**: 15 requests/minute per IP with a burst of 3.
4. **Admin Authentication (`admin_auth_zone`)**: 5 requests/minute per IP with a burst of 2.

---

## 3. Application Security Defenses

### 3.1 Server-Side Request Forgery (SSRF) Defense
The Payment Gateway backend communicates with third-party payment infrastructure. To eliminate SSRF vulnerabilities:
- Egress HTTP clients restrict destination hosts strictly to the authorized Razorpay domain: `api.razorpay.com`.
- Redirection following is disabled on outbound HTTP clients (`HttpClient.redirect(HttpClient.Redirect.NEVER)`).
- Outbound requests to private IP ranges (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `127.0.0.0/8`, `169.254.0.0/16`) are blocked at the DNS resolver level.

### 3.2 Timing Attack Neutralization
In all cryptographic signature verifications (Razorpay HMAC-SHA256, OTP code verifications, and password reset tokens), comparison logic utilizes:
```java
java.security.MessageDigest.isEqual(expectedSignatureBytes, providedSignatureBytes);
```
This guarantees constant-time comparison regardless of how many bytes match, preventing attackers from deriving cryptographic tokens via latency micro-benchmarking.

### 3.3 Path Traversal Elimination
Earlier architectures stored uploaded product images directly on local filesystem disks (`/var/uploads`), exposing risks of directory traversal (`../../etc/passwd`).
- **Ficcado Defense**: Media is uploaded directly into memory, validated for allowed MIME types (`image/jpeg`, `image/png`, `image/webp`), hashed with SHA-256, and stored as binary data in the `image_blobs` PostgreSQL table.
- Product images are served via `/api/v1/products/images/{id}` where `{id}` is strictly validated as a numeric `BIGINT`. No filesystem path manipulation is possible.

### 3.4 Production Boot Guard (`SecurityPropertiesValidator`)
All three Spring Boot microservices enforce strict startup validation:
- When running in non-development profiles (`prod` or `production`), the application scans all sensitive configuration properties:
  - Database passwords
  - JWT / session secrets
  - Internal gateway secret
  - Razorpay API secrets
- If any secret contains default, dummy, or insecure placeholder values (e.g. `change-me`, `postgres`, `dev-secret`, length $< 32$), the validator immediately throws an `IllegalStateException` and aborts container startup, preventing misconfigured environments from going live.

---

## 4. Known Residual Risks & Owner Action Matrix

The following table documents architectural boundaries that require owner-managed infrastructure configuration prior to opening public traffic:

| ID | Category | Threat / Risk Scenario | Current Codebase Control | Mandatory Owner Production Action |
| :--- | :--- | :--- | :--- | :--- |
| **SEC-01** | DNS & TLS | Man-in-the-Middle (MitM) if running on HTTP | Gateway supports TLS 1.3 with HSTS | Provision valid CA-signed SSL/TLS certificate (e.g. Let's Encrypt / Cloudflare) and mount to `infra/nginx/certs/`. |
| **SEC-02** | Trusted Proxy | IP Spoofing bypassing rate limits | `set_real_ip_from` configured for internal subnets | Update `infra/nginx/nginx.conf` with actual upstream reverse proxy CIDR ranges (Cloudflare, AWS ALB). |
| **SEC-03** | Secrets Storage | Plaintext credentials in `.env` | `.env.example` templates, git-ignored `.env*` | Generate cryptographically strong secrets via `scripts/generate-env.sh` and store securely in AWS Secrets Manager / Vault. |
| **SEC-04** | Payment Keys | Test keys used in production | Startup guard verifies length and format | Replace `rzp_test_*` credentials with live merchant credentials (`rzp_live_*`) in `payment-gateway.env`. |
| **SEC-05** | Database Ports | Direct database access from internet | Docker compose exposes port 5433 for local dev | In production `docker-compose.yml`, remove host port mapping `5433:5432` so PostgreSQL is strictly reachable within Docker network. |
| **SEC-06** | CORS Policy | Cross-origin request forgery | Strict `SameSite=Lax` cookies, origin check | Configure explicit production storefront domain (e.g. `https://ficcado.com`) in backend CORS allowed origins. |
| **SEC-07** | Admin Seed | Known default admin credentials | Default admin password seeded in `V2__seed_admin.sql` | Change initial admin password immediately upon first launch via `/api/v1/admin/auth/password`. |
