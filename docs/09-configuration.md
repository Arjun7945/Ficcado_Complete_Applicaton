# 09 — Configuration & Environment Reference

**Purpose**: Exhaustive dictionary and operational guide for all configuration properties, environment variables, Spring profiles, feature flags, and secret rotation procedures across the Ficcado platform.  
**Audience**: DevOps engineers, site reliability engineers (SREs), backend developers, and system administrators.  
**Last-Reviewed**: 2026-11-22  

---

## 1. Configuration Architecture & Profiles

Ficcado utilizes standardized environment variable injection across all components. No hardcoded credentials or environment-specific URLs exist in source code.

### 1.1 Spring Boot Profiles
All three backend microservices support three standardized profiles:
1. **`dev` (Development)**:
   - Activated via `SPRING_PROFILES_ACTIVE=dev`.
   - Permissive validation; permits local database credentials and default secret seeds.
   - Verbose SQL and debug logging enabled.
2. **`test` (Testing & CI)**:
   - Activated via `SPRING_PROFILES_ACTIVE=test`.
   - Configured for headless execution with Testcontainers or ephemeral test databases.
3. **`prod` (Production)**:
   - Activated via `SPRING_PROFILES_ACTIVE=prod`.
   - Enforces `SecurityPropertiesValidator`: immediately fails startup if any secret matches known test/default patterns or has low cryptographic entropy.
   - Disables sensitive actuator endpoints; enforces TLS header propagation and structured JSON logging.

---

## 2. Exhaustive Environment Variable Dictionary

Below is the authoritative reference for all 80 environment variables across the platform:

### 2.1 CRM Backend (`infra/env/crm.env.example`)
| Variable | Required | Default / Example | Purpose & Description |
| :--- | :---: | :--- | :--- |
| `SERVER_PORT` | No | `8082` | HTTP listen port for the CRM Spring Boot service. |
| `SPRING_PROFILES_ACTIVE` | Yes | `prod` | Active Spring profile (`dev`, `test`, `prod`). |
| `SPRING_DATASOURCE_URL` | Yes | `jdbc:postgresql://localhost:5433/ficcado_data` | JDBC connection URL for the CRM database in the Docker `ficcado-postgres` container (env var `DB_URL`). |
| `SPRING_DATASOURCE_USERNAME` | Yes | `ficcado_crm_user` | PostgreSQL database user for CRM schema. |
| `SPRING_DATASOURCE_PASSWORD` | Yes | *(Cryptographic secret)* | PostgreSQL database password for CRM schema. |
| `SPRING_DATA_REDIS_HOST` | Yes | `redis-session` | Hostname for Redis sliding session service. |
| `SPRING_DATA_REDIS_PORT` | No | `6380` | Port for Redis session instance. |
| `SPRING_DATA_REDIS_PASSWORD` | Yes | *(Cryptographic secret)* | Password for Redis session instance. |
| `REDIS_CACHE_HOST` | Yes | `redis-cache` | Hostname for Redis catalog caching service. |
| `REDIS_CACHE_PORT` | No | `6379` | Port for Redis cache instance. |
| `REDIS_CACHE_PASSWORD` | Yes | *(Cryptographic secret)* | Password for Redis cache instance. |
| `FICCADO_GATEWAY_SECRET` | Yes | *(Cryptographic secret)* | Shared secret verifying requests originated from edge gateway. |
| `FICCADO_JWT_SECRET` | Yes | *(Cryptographic secret)* | Secret key for signing internal service tokens (min 64 chars). |
| `FICCADO_ADMIN_DEFAULT_PASSWORD` | Yes | *(Cryptographic secret)* | Initial seed password for first superadmin account. |
| `LOGGING_LEVEL_COM_APS_FICCADOCRM` | No | `INFO` | Application log level (`DEBUG`, `INFO`, `WARN`, `ERROR`). |

### 2.2 Website-Data Backend (`infra/env/website-data.env.example`)
| Variable | Required | Default / Example | Purpose & Description |
| :--- | :---: | :--- | :--- |
| `SERVER_PORT` | No | `8081` | HTTP listen port for Website-Data service. |
| `SPRING_PROFILES_ACTIVE` | Yes | `prod` | Active Spring profile (`dev`, `test`, `prod`). |
| `SPRING_DATASOURCE_URL` | Yes | `jdbc:postgresql://postgres:5432/ficcado_website_data` | JDBC connection URL for website database schema. |
| `SPRING_DATASOURCE_USERNAME` | Yes | `ficcado_web_user` | Database username for website data schema. |
| `SPRING_DATASOURCE_PASSWORD` | Yes | *(Cryptographic secret)* | Database password for website data schema. |
| `SPRING_DATA_REDIS_HOST` | Yes | `redis-session` | Hostname for Redis session service. |
| `SPRING_DATA_REDIS_PORT` | No | `6380` | Port for Redis session instance. |
| `SPRING_DATA_REDIS_PASSWORD` | Yes | *(Cryptographic secret)* | Password for Redis session instance. |
| `SPRING_RABBITMQ_HOST` | Yes | `rabbitmq` | Hostname for RabbitMQ event broker. |
| `SPRING_RABBITMQ_PORT` | No | `5672` | AMQP port for RabbitMQ broker. |
| `SPRING_RABBITMQ_USERNAME` | Yes | `ficcado_rabbit_user` | RabbitMQ authentication user. |
| `SPRING_RABBITMQ_PASSWORD` | Yes | *(Cryptographic secret)* | RabbitMQ authentication password. |
| `FICCADO_GATEWAY_SECRET` | Yes | *(Cryptographic secret)* | Shared secret for gateway verification. |
| `FICCADO_SESSION_TIMEOUT_MINUTES` | No | `30` | Idle sliding session timeout in minutes. |
| `FICCADO_SESSION_MAX_HOURS` | No | `24` | Absolute session validity ceiling in hours. |

### 2.3 Payment Gateway Backend (`infra/env/payment-gateway.env.example`)
| Variable | Required | Default / Example | Purpose & Description |
| :--- | :---: | :--- | :--- |
| `SERVER_PORT` | No | `8083` | HTTP listen port for Payment Gateway service. |
| `SPRING_PROFILES_ACTIVE` | Yes | `prod` | Active Spring profile (`dev`, `test`, `prod`). |
| `SPRING_DATASOURCE_URL` | Yes | `jdbc:postgresql://postgres:5432/ficcado_payment` | JDBC connection URL for payment schema. |
| `SPRING_DATASOURCE_USERNAME` | Yes | `ficcado_pay_user` | Database username for payment gateway schema. |
| `SPRING_DATASOURCE_PASSWORD` | Yes | *(Cryptographic secret)* | Database password for payment gateway schema. |
| `RAZORPAY_KEY_ID` | Yes | `rzp_live_...` | Razorpay public Key ID for merchant account. |
| `RAZORPAY_KEY_SECRET` | Yes | *(Cryptographic secret)* | Razorpay private Key Secret for signature verification. |
| `RAZORPAY_WEBHOOK_SECRET` | Yes | *(Cryptographic secret)* | Secret for validating incoming Razorpay webhooks. |
| `SPRING_RABBITMQ_HOST` | Yes | `rabbitmq` | Hostname for RabbitMQ message broker. |
| `SPRING_RABBITMQ_PORT` | No | `5672` | AMQP port for RabbitMQ. |
| `SPRING_RABBITMQ_USERNAME` | Yes | `ficcado_rabbit_user` | RabbitMQ authentication user. |
| `SPRING_RABBITMQ_PASSWORD` | Yes | *(Cryptographic secret)* | RabbitMQ authentication password. |
| `CRM_BACKEND_URL` | Yes | `http://crm-backend:8082` | Internal URL for synchronous sales creation RPC. |
| `FICCADO_GATEWAY_SECRET` | Yes | *(Cryptographic secret)* | Shared secret for gateway verification. |

### 2.4 NGINX Edge Gateway (`infra/env/gateway.env.example`)
| Variable | Required | Default / Example | Purpose & Description |
| :--- | :---: | :--- | :--- |
| `GATEWAY_PORT` | No | `8000` | Edge proxy listening port. |
| `INTERNAL_GATEWAY_SECRET` | Yes | *(Cryptographic secret)* | Secret injected into downstream `X-Gateway-Secret`. |
| `ALLOWED_ORIGIN` | Yes | `https://ficcado.com` | Primary production domain for CORS and CSP policies. |
| `RATE_LIMIT_BROWSE_RPM` | No | `60` | Requests per minute for public catalog browsing. |
| `RATE_LIMIT_AUTH_RPM` | No | `10` | Requests per minute for customer auth endpoints. |
| `RATE_LIMIT_ADMIN_RPM` | No | `5` | Requests per minute for admin login endpoints. |

### 2.5 Frontends (`website-frontend.env.example` & `crm-frontend.env.example`)
| Variable | Required | Service | Purpose & Description |
| :--- | :---: | :--- | :--- |
| `NEXT_PUBLIC_API_URL` | Yes | Storefront & CRM | Client-side API base URL (`https://ficcado.com`). |
| `NEXT_PUBLIC_RAZORPAY_KEY_ID` | Yes | Storefront | Razorpay public key ID for loading browser modal. |
| `PORT` | No | Both | Internal Node.js listen port (`3000` or `3001`). |

---

## 3. Automated Secret Generation

To eliminate insecure, default, or copy-pasted passwords, use the platform generator scripts:
- **Linux / macOS**: `./scripts/generate-env.sh`
- **Windows PowerShell**: `.\scripts\generate-env.ps1`

The script:
1. Generates cryptographically secure, high-entropy secrets using `/dev/urandom` or `System.Security.Cryptography.RandomNumberGenerator`.
2. Validates minimum entropy thresholds:
   - Database & Redis passwords $\ge 32$ characters.
   - Internal gateway secrets $\ge 48$ characters.
   - JWT & signature secrets $\ge 64$ characters.
3. Outputs individual service environment files into `infra/env/generated/` and a consolidated `.env.production.generated`.
4. Refuses to overwrite existing files unless explicitly forced with `--force` or `-Force`.

---

## 4. Zero-Downtime Secret Rotation Procedure

### 4.1 Gateway Secret (`FICCADO_GATEWAY_SECRET`) Rotation
1. Update downstream microservices (`crm`, `website-data`, `payment-gateway`) to accept both the *current* and *new* secret in `GatewaySecretFilter`.
2. Deploy backend microservices.
3. Update `INTERNAL_GATEWAY_SECRET` in gateway environment and reload NGINX (`docker exec ficcado-gateway nginx -s reload`).
4. Remove the deprecated secret from backend configurations and re-deploy.

### 4.2 Database Credential Rotation
1. In PostgreSQL, create a temporary secondary database user with identical role permissions:
   ```sql
   CREATE USER ficcado_crm_user_v2 WITH PASSWORD 'new-secure-password';
   GRANT ficcado_crm_role TO ficcado_crm_user_v2;
   ```
2. Update `crm.env` with `ficcado_crm_user_v2` credentials and perform a rolling container restart.
3. Verify application health check (`/actuator/health`).
4. Drop or revoke the old user from PostgreSQL.
