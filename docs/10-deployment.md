# 10 — Production Deployment Runbook

**Purpose**: Comprehensive operations manual for building container images, deploying Ficcado with Docker Compose or Kubernetes, configuring TLS/HSTS, securing trusted proxy ranges, running database migrations, and executing emergency rollbacks.  
**Audience**: DevOps engineers, site reliability engineers (SREs), and system administrators.  
**Last-Reviewed**: 2026-11-22  

---

## 1. Production Architecture & Network Topology

In production, all external client traffic terminates at the NGINX edge gateway. Application microservices communicate across an isolated private bridge network (`ficcado-internal`) without exposing internal ports to the public internet.

```mermaid
graph TD
    subgraph Public Internet
        Users["HTTPS Clients (Browsers, Mobile)"]
    end

    subgraph Edge Layer
        ALB["Cloudflare / AWS ALB (TLS Termination)"]
        Gateway["NGINX Gateway (:8000 -> :443)<br/>Host Network / Reverse Proxy"]
    end

    subgraph Isolated Docker Network: ficcado-internal
        WebFE["Website Frontend (:3000)"]
        CRMFE["CRM Frontend (:3001)"]
        WebData["Website-Data Backend (:8081)"]
        CRMBE["CRM Backend (:8082)"]
        PayGW["Payment Gateway (:8083)"]
        DB[("PostgreSQL 18 (:5432)")]
        RedisSess[("Redis Session (:6379)")]
        RedisCch[("Redis Cache (:6379)")]
        Rabbit["RabbitMQ (:5672)"]
    end

    Users --> ALB
    ALB --> Gateway
    Gateway --> WebFE
    Gateway --> CRMFE
    Gateway --> WebData
    Gateway --> CRMBE
    Gateway --> PayGW
    WebData --> DB
    WebData --> RedisSess
    WebData --> Rabbit
    CRMBE --> DB
    CRMBE --> RedisSess
    CRMBE --> RedisCch
    PayGW --> DB
    PayGW --> Rabbit
```

---

## 2. Pre-Deployment Readiness Checklist

Before initiating a production release:
1. **Generate Production Secrets**:
   Run `./scripts/generate-env.sh` (or `.\scripts\generate-env.ps1`) to generate `.env.production.generated`. Never use default passwords.
2. **Review Razorpay Live Credentials**:
   Ensure `RAZORPAY_KEY_ID` starts with `rzp_live_` and `RAZORPAY_KEY_SECRET` matches your verified merchant account.
3. **Verify TLS Certificates**:
   Place valid full-chain SSL certificate (`fullchain.pem`) and private key (`privkey.pem`) under `infra/nginx/certs/`.
4. **Configure Trusted Proxy CIDRs**:
   In `infra/nginx/nginx.conf`, set `set_real_ip_from` to your Cloudflare or AWS ALB subnet ranges to prevent IP spoofing.
5. **Verify Database Backup**:
   Confirm that a fresh PostgreSQL backup (`pg_dump`) was created within the last 1 hour.

---

## 3. Container Image Build & Tagging

All services utilize optimized multi-stage Dockerfiles:
- **Backend Services**: Compiled with Eclipse Temurin JDK 21 and packaged into minimal JRE Alpine runtime images.
- **Frontend Services**: Built with Node.js 20 Alpine using Next.js standalone output mode for minimal image footprint.

### Build Commands
```bash
# Set release tag
export RELEASE_TAG="2026.11.22"

# 1. Build CRM Backend
docker build -t ficcado/crm-backend:${RELEASE_TAG} -t ficcado/crm-backend:latest ./crm/backend/ficcado_crm_backend

# 2. Build Website Data Backend
docker build -t ficcado/website-data:${RELEASE_TAG} -t ficcado/website-data:latest ./website/backend/ficcado_website_data

# 3. Build Payment Gateway Backend
docker build -t ficcado/payment-gateway:${RELEASE_TAG} -t ficcado/payment-gateway:latest ./payment/backend/ficcado_payment_gateway_data

# 4. Build Website Frontend
docker build -t ficcado/website-frontend:${RELEASE_TAG} -t ficcado/website-frontend:latest ./website/frontend

# 5. Build CRM Frontend
docker build -t ficcado/crm-frontend:${RELEASE_TAG} -t ficcado/crm-frontend:latest ./crm/ficcado_crm_app
```

---

## 4. Execution via Docker Compose

### 4.1 First-Time Boot Sequence
When deploying to a fresh host server:

```bash
# 1. Navigate to infra directory
cd infra

# 2. Copy generated production environment
cp .env.production.generated .env

# 3. Start core infrastructure dependencies first
docker compose up -d postgres redis-session redis-cache rabbitmq

# 4. Wait for database and broker health checks
docker compose ps

# 5. Start backend microservices (Flyway migrations execute automatically on startup)
docker compose up -d crm-backend website-data payment-gateway

# 6. Verify backend readiness probes
curl -f http://localhost:8081/actuator/health/readiness
curl -f http://localhost:8082/actuator/health/readiness
curl -f http://localhost:8083/actuator/health/readiness

# 7. Start frontend apps and edge gateway
docker compose up -d website-frontend crm-frontend gateway

# 8. Verify public gateway health
curl -f http://localhost:8000/health
```

---

## 5. Database Migration Execution & Policy

1. **Automatic Startup Migration**:
   Flyway runs automatically when Spring Boot containers start (`spring.flyway.enabled=true`).
2. **Zero Manual Schema Tampering**:
   Never execute manual `ALTER TABLE` or `DROP TABLE` statements on production databases. All changes must be codified in versioned Flyway scripts (`V{next}__*.sql`).
3. **Pre-Deployment Migration Dry-Run**:
   Before releasing backend containers to production, test migrations against a sanitized staging database:
   ```bash
   mvn clean compile flyway:migrate -Dflyway.configFiles=flyway-staging.conf
   ```

---

## 6. Emergency Rollback Procedure

If a critical defect, data inconsistency, or latency spike is detected post-deployment:

```mermaid
flowchart TD
    Detect["Alert: P95 > 2s OR 5xx Rate > 1%"] --> Triage{"Database Migration Involved?"}
    Triage -- No --> ImageRollback["1. Switch compose to previous image tag<br/>docker compose up -d --no-deps <service>"]
    Triage -- Yes --> ForwardFix{"Backward Compatible Schema?"}
    ForwardFix -- Yes --> ImageRollback
    ForwardFix -- No --> DBRestore["1. Put gateway in maintenance mode<br/>2. Stop backend services<br/>3. Restore PostgreSQL backup (pg_restore)<br/>4. Restart services on previous release tag"]
    ImageRollback --> Verify["Verify health: /actuator/health & smoke tests"]
    DBRestore --> Verify
```

### Rollback Commands
```bash
# Fast rollback of a single stateless backend service
docker compose stop crm-backend
docker compose up -d --no-deps crm-backend:previous-tag

# If database restoration is required:
# 1. Enable 503 Maintenance page at Gateway
docker exec ficcado-gateway cp /etc/nginx/maintenance.on /etc/nginx/maintenance.conf
docker exec ficcado-gateway nginx -s reload

# 2. Stop application containers to terminate DB connections
docker compose stop website-data crm-backend payment-gateway

# 3. Restore PostgreSQL from snapshot
docker exec -i ficcado-postgres pg_restore -U postgres -d ficcado_data --clean < /backups/ficcado_data_predeploy.dump

# 4. Revert images and restart
docker compose up -d
docker exec ficcado-gateway rm -f /etc/nginx/maintenance.conf
docker exec ficcado-gateway nginx -s reload
```
