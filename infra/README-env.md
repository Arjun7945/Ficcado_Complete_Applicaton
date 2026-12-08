# Ficcado Environment Configuration Guide

This directory holds the official environment variable templates for all services and infrastructure components of the Ficcado platform.

## Layout

```
/.env.example                      # GLOBAL template: all variables for platform bulk editor
/infra/env/
    crm.env.example                # CRM backend (Spring Boot, port 8081)
    website-data.env.example       # Website-Data backend (Spring Boot, port 8082)
    payment-gateway.env.example    # Payment-Gateway backend (Spring Boot, port 8083)
    gateway.env.example            # NGINX gateway (Port 8000)
    website-frontend.env.example   # Next.js storefront (Port 3000)
    crm-frontend.env.example       # Next.js CRM admin app (Port 3001)
    infra.env.example              # PostgreSQL, Redis (session & cache), RabbitMQ
    razorpay.env.example           # Razorpay key id / key secret / webhook secret (copy to razorpay.env)
/infra/README-env.md               # This usage guide and shared secrets reference
```

## Security Rules

1. **Never commit real `.env` files**: All real environment files (`.env`, `.env.local`, `.env.production`, `.env.production.generated`) are git-ignored. Only `*.example` files are tracked in the repository.
2. **Never expose secrets to frontends**: Variables prefixed with `NEXT_PUBLIC_*` are bundled into client JavaScript and sent to the browser. Never place API keys, private keys, or passwords in `NEXT_PUBLIC_*` variables.
3. **Strong Production Secrets**: Production environments require secrets meeting minimum cryptographic entropy:
   - Database, Redis, RabbitMQ passwords: $\ge 32$ characters
   - JWT Secret: $\ge 64$ characters (minimum 32 bytes for HS256)
   - Gateway and Internal Service Keys: $\ge 48$ characters

## Shared Secrets Reference Table

The following secrets are shared across multiple services. When configuring your environment, ensure these values match exactly across the participating services:

| Secret Name / Purpose | Participating Services | Description |
| :--- | :--- | :--- |
| `GATEWAY_SHARED_SECRET` / `FICCADO_GATEWAY_SHARED_SECRET` | Gateway (NGINX), CRM Backend, Website-Data Backend, Payment Backend | Secret validated on every microservice via `X-Gateway-Secret`. Blocks direct port bypass. |
| `INTERNAL_API_KEY` | CRM Backend, Website-Data Backend, Payment Backend | Secret validated on inter-service RPC endpoints via `X-Internal-Secret` / `X-API-Key`. |
| `JWT_SECRET` | CRM Backend, CRM Frontend | HMAC-SHA256 signing secret for CRM Admin authentication. |
| `DB_PASSWORD` / `POSTGRES_PASSWORD` | Infra (PostgreSQL), CRM Backend, Website-Data Backend, Payment Backend | Credentials for service database access. |
| `CRM_DB_PASSWORD` | Infra (PostgreSQL `ficcado_crm_user`), CRM Backend (`DB_PASSWORD`) | Password of the least-privilege CRM database role in the Docker Postgres. |
| `REDIS_SESSION_PASSWORD` | Infra (Redis Session Port 6380), CRM Backend | Password for Redis customer sliding session store. |
| `REDIS_CACHE_PASSWORD` | Infra (Redis Cache Port 6379), CRM Backend | Password for Redis catalog cache store. |
| `RABBITMQ_PASSWORD` | Infra (RabbitMQ Port 5672), Website-Data Backend, Payment Backend | Credentials for RabbitMQ event queue broker. |

## Generating Production Secrets

You can automatically generate strong, cryptographically secure random secrets for all local templates by running:

```bash
# On Linux / macOS:
./scripts/generate-env.sh

# On Windows (PowerShell):
.\scripts\generate-env.ps1
```

This generates:
- `./.env.production.generated` (Global file)
- `infra/env/generated/*.env` (Per-service files)

Third-party credentials (Razorpay live keys, Cloudflare R2 tokens, SMTP passwords, domain names) are left as `<<FILL_ME>>` for the owner to securely populate.
