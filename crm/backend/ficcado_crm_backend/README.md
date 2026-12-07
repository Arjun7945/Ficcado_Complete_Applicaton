# Ficcado CRM Backend (Ficcado-Data)

## Purpose & Overview
`ficcado_crm_backend` is the primary Spring Boot service providing product catalog management, inventory tracking, customer administration, and sales order fulfillment.

- **Port**: `8081` (Default)
- **Database**: PostgreSQL `ficcado_data` in the Docker `ficcado-postgres` container (host port 5433, role `ficcado_crm_user`)
- **Sessions**: Redis session store (Port 6380, sliding TTL 1800s)
- **Catalog Cache**: Redis cache store (Port 6379, allkeys-lru)
- **Environment Template**: `infra/env/crm.env.example`

## How to Run
```bash
# With Maven wrapper:
./mvnw spring-boot:run
```

## How to Test
```bash
# Execute unit and Testcontainers integration tests:
./mvnw test
```

## Key Endpoints
- Public Products: `GET /api/public/products`, `GET /api/public/products/{id}`
- Public Categories: `GET /api/public/categories`
- Customer Authentication: `POST /api/customer/auth/login`, `POST /api/customer/auth/register`, `POST /api/customer/auth/logout`
- Customer Profile: `GET /api/customer/profile`
- Admin Authentication: `POST /api/auth/login`
- Admin Catalog & Inventory: `GET /api/admin/items`, `PUT /api/admin/inventory/adjust`
- Health: `GET /actuator/health`

## Central Documentation
For detailed architecture and API reference, see [docs/02-architecture.md](../../../docs/02-architecture.md) and [docs/05-api-reference.md](../../../docs/05-api-reference.md).
