# 11 — Operations & Incident Runbook

**Purpose**: Standard operating procedures, monitoring guides, structured logging standards, backup/restore drills, scaling policies, and emergency incident response protocols for the Ficcado production platform.  
**Audience**: DevOps engineers, Site Reliability Engineers (SREs), system administrators, and on-call engineers.  
**Last-Reviewed**: 2026-11-22  

---

## 1. System Health & Probes

All Ficcado backend microservices expose standardized Spring Boot Actuator endpoints accessible on internal management ports:

| Service | Listen Port | Liveness Probe | Readiness Probe | Metrics Endpoint |
| :--- | :---: | :--- | :--- | :--- |
| **Website-Data** | `8081` | `/actuator/health/liveness` | `/actuator/health/readiness` | `/actuator/prometheus` |
| **CRM Backend** | `8082` | `/actuator/health/liveness` | `/actuator/health/readiness` | `/actuator/prometheus` |
| **Payment Gateway**| `8083` | `/actuator/health/liveness` | `/actuator/health/readiness` | `/actuator/prometheus` |
| **Edge Gateway** | `8000` | `/health` (Returns `200 OK`) | `/health` | `/nginx_status` |

### Health Check Verification Command
```bash
# Verify health status of all running services
curl -s http://localhost:8000/health
curl -s http://localhost:8081/actuator/health | jq .
curl -s http://localhost:8082/actuator/health | jq .
curl -s http://localhost:8083/actuator/health | jq .
```

---

## 2. Structured Logging & Distributed Tracing

All microservices output structured JSON logs to standard output (`stdout`), formatted for log ingestion systems (Grafana Loki, Datadog, or Elastic ELK).

### 2.1 Log Schema
```json
{
  "timestamp": "2026-11-22T23:15:30.102Z",
  "level": "INFO",
  "service": "ficcado-payment-gateway",
  "traceId": "4bf92f3577b34da6a3ce929d0e0e4736",
  "spanId": "00f067aa0ba902b7",
  "thread": "http-nio-8083-exec-4",
  "logger": "com.aps.ficcado_payment_gateway_data.service.PaymentService",
  "message": "Payment signature verified successfully for order order_EKf345lKjsd98A",
  "merchantOrderId": "FIC-ORD-20261122-8921",
  "amountPaise": 999800
}
```

### 2.2 Correlating Requests Across Boundaries
1. The NGINX edge gateway assigns a unique `$request_id` to every incoming HTTP request.
2. The gateway injects the `X-Request-Id` header into all downstream microservice calls.
3. Spring Boot filters automatically capture `X-Request-Id` and bind it to the Logback MDC (Mapped Diagnostic Context), ensuring every log entry emitted across Website-Data, CRM, and Payment Gateway shares the exact same correlation identifier.

---

## 3. Monitoring & Alerting Thresholds

| Metric | Target / Threshold | Alert Severity | Action Required |
| :--- | :--- | :---: | :--- |
| **HTTP 5xx Error Rate** | $> 1.0\%$ over 5 minutes | **P1 (Critical)** | Check error logs; inspect database connection pool and payment API timeouts. |
| **HTTP P95 Latency** | $> 800\text{ ms}$ over 5 minutes | **P2 (Major)** | Check Redis cache hit ratio and slow query logs in PostgreSQL. |
| **JVM Heap Utilization** | $> 85\%$ sustained for 10 min | **P2 (Major)** | Investigate memory leaks; take heap dump; prepare container scale-up. |
| **Postgres Connections**| $> 80\%$ of `max_connections` | **P1 (Critical)** | Investigate unclosed transactions or connection pool starvation. |
| **RabbitMQ Unacked Msgs**| $> 100$ unacknowledged messages | **P2 (Major)** | Inspect consumer worker health in CRM or Website-Data backends. |
| **Redis Memory Used** | $> 80\%$ maxmemory | **P2 (Major)** | Inspect catalog cache key TTLs or Redis session eviction rates. |

---

## 4. Database Backup & Disaster Recovery Drill

### 4.0 Provisioning Databases on an Existing Volume
PostgreSQL only runs `/docker-entrypoint-initdb.d` scripts when the data volume is empty. After adding a service database (e.g. `ficcado_data` for the CRM, ADR-007) to an already-initialized volume, re-run the idempotent init script:
```bash
cd infra
docker compose up -d postgres   # recreate the container so new CRM_DB_* env vars are visible
docker compose exec -T postgres bash /docker-entrypoint-initdb.d/01-create-databases.sh
```
The script creates missing roles/databases and re-applies role passwords from the current env; existing data is preserved.

### 4.1 Automated Daily Backup Script
```bash
#!/usr/bin/env bash
set -euo pipefail

BACKUP_DIR="/var/backups/ficcado"
TIMESTAMP=$(date +"%Y%m%d_%H%M%S")
FILENAME="ficcado_cluster_${TIMESTAMP}.dump"

mkdir -p "${BACKUP_DIR}"

# Dump all schemas with custom format (compressed)
docker exec -i ficcado-postgres pg_dump -U postgres -F c ficcado_data > "${BACKUP_DIR}/${FILENAME}"

# Retain last 14 daily backups
find "${BACKUP_DIR}" -name "ficcado_cluster_*.dump" -mtime +14 -delete
echo "Backup completed successfully: ${FILENAME}"
```

### 4.2 Disaster Recovery & Restoration Drill
To test restoration integrity without disrupting production:
1. Spin up a temporary disposable container:
   ```bash
   docker run --name ficcado-drill-db -e POSTGRES_PASSWORD=drillpass -d postgres:18-alpine
   ```
2. Restore the database dump:
   ```bash
   docker exec -i ficcado-drill-db pg_restore -U postgres -d postgres < /var/backups/ficcado/latest.dump
   ```
3. Run verification queries to confirm table counts and row integrity:
   ```sql
   SELECT count(*) FROM ficcado_data.items;
   SELECT count(*) FROM ficcado_data.sales;
   ```
4. Teardown temporary container:
   ```bash
   docker rm -f ficcado-drill-db
   ```

---

## 5. Common Incident Playbooks

### Playbook A: Database Connection Pool Exhaustion (HikariCP Timeout)
- **Symptoms**: Logs show `HikariPool-1 - Connection is not available, request timed out after 30000ms`. Gateway returns `504 Gateway Timeout`.
- **Diagnosis**:
  1. Check active database connections:
     ```sql
     SELECT count(*), state FROM pg_stat_activity GROUP BY state;
     ```
  2. Identify long-running transactions:
     ```sql
     SELECT pid, now() - xact_start AS duration, query 
     FROM pg_stat_activity 
     WHERE state != 'idle' ORDER BY duration DESC LIMIT 5;
     ```
- **Remediation**:
  1. Terminate blocking rogue queries: `SELECT pg_terminate_backend(<pid>);`.
  2. Temporarily scale up `maximum-pool-size` in Spring datasource configuration.
  3. Ensure all internal RPC calls (e.g. `create-paid-sale`) complete within their 15s timeout ceiling.

### Playbook B: Redis Session Store Unavailable
- **Symptoms**: All authenticated storefront requests return `401 Unauthorized` or `502 Bad Gateway`.
- **Diagnosis**:
  1. Check Redis session container status: `docker compose ps redis-session`.
  2. Inspect Redis logs: `docker compose logs --tail 50 redis-session`.
  3. Probe Redis ping: `docker exec ficcado-redis-session redis-cli ping`.
- **Remediation**:
  1. If container exited due to OOM, restart container with expanded memory limit.
  2. Verify that Redis session instance has `maxmemory-policy noeviction` configured so active sessions are never dropped prematurely.
