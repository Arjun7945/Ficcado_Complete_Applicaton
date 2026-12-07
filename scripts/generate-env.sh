#!/usr/bin/env bash
# =============================================================================
# Ficcado Production Secret Generator (POSIX / Linux / macOS)
# Generates strong, cryptographically secure production environment files
# Per Finalcleanup.md §B4
# =============================================================================

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(dirname "$SCRIPT_DIR")"
GLOBAL_TARGET="$ROOT_DIR/.env.production.generated"
GEN_DIR="$ROOT_DIR/infra/env/generated"

FORCE=false
for arg in "$@"; do
  if [ "$arg" == "--force" ] || [ "$arg" == "-f" ]; then
    FORCE=true
  fi
done

if [ -f "$GLOBAL_TARGET" ] && [ "$FORCE" = false ]; then
  echo "ERROR: Output file '$GLOBAL_TARGET' already exists. Use --force to overwrite." >&2
  exit 1
fi

# Cryptographic random generators (from openssl rand)
gen_hex() {
  openssl rand -hex "$1"
}

gen_b64url() {
  openssl rand -base64 "$1" | tr '+/' '-_' | tr -d '='
}

DB_PASSWORD=$(gen_hex 24)
CRM_DB_PASSWORD=$(gen_hex 24)
REDIS_SESSION_PASS=$(gen_hex 24)
REDIS_CACHE_PASS=$(gen_hex 24)
RABBITMQ_PASS=$(gen_hex 24)
POSTGRES_ROOT_PASS=$(gen_hex 24)
GRAFANA_PASS=$(gen_hex 20)
JWT_SECRET=$(gen_b64url 48)
GATEWAY_SECRET=$(gen_hex 32)
INTERNAL_API_KEY=$(gen_hex 32)
ADMIN_BOOTSTRAP_PASS=$(gen_hex 20)

echo "===================================================="
echo " Ficcado Production Secret Generator"
echo "===================================================="
echo "✓ Generated cryptographic entropy for DB, Redis, RabbitMQ, JWT, and Gateway."

mkdir -p "$GEN_DIR"

process_template() {
  local src="$1"
  local dst="$2"

  sed \
    -e "s/CHANGE_ME_CRM_DB_PASSWORD/$CRM_DB_PASSWORD/g" \
    -e "s/CHANGE_ME_DB_PASSWORD/$DB_PASSWORD/g" \
    -e "s/CHANGE_ME_POSTGRES_ROOT_PASSWORD/$POSTGRES_ROOT_PASS/g" \
    -e "s/CHANGE_ME_REDIS_SESSION_PASSWORD/$REDIS_SESSION_PASS/g" \
    -e "s/CHANGE_ME_REDIS_CACHE_PASSWORD/$REDIS_CACHE_PASS/g" \
    -e "s/CHANGE_ME_RABBITMQ_PASSWORD/$RABBITMQ_PASS/g" \
    -e "s/CHANGE_ME_JWT_SECRET_MIN_32_BYTES/$JWT_SECRET/g" \
    -e "s/CHANGE_ME_GATEWAY_SHARED_SECRET/$GATEWAY_SECRET/g" \
    -e "s/CHANGE_ME_INTERNAL_API_KEY/$INTERNAL_API_KEY/g" \
    -e "s/CHANGE_ME_ADMIN_BOOTSTRAP_PASSWORD/$ADMIN_BOOTSTRAP_PASS/g" \
    -e "s/CHANGE_ME_GRAFANA_PASSWORD/$GRAFANA_PASS/g" \
    -e "s/CHANGE_ME_RAZORPAY_KEY_ID/<<FILL_ME_RAZORPAY_KEY_ID>>/g" \
    -e "s/CHANGE_ME_RAZORPAY_KEY_SECRET/<<FILL_ME_RAZORPAY_KEY_SECRET>>/g" \
    -e "s/CHANGE_ME_RAZORPAY_WEBHOOK_SECRET/<<FILL_ME_RAZORPAY_WEBHOOK_SECRET>>/g" \
    -e "s/CHANGE_ME_R2_ACCOUNT_ID/<<FILL_ME_R2_ACCOUNT_ID>>/g" \
    -e "s/CHANGE_ME_R2_ACCESS_KEY_ID/<<FILL_ME_R2_ACCESS_KEY_ID>>/g" \
    -e "s/CHANGE_ME_R2_SECRET_ACCESS_KEY/<<FILL_ME_R2_SECRET_ACCESS_KEY>>/g" \
    -e "s/CHANGE_ME_SMTP_PASSWORD/<<FILL_ME_SMTP_PASSWORD>>/g" \
    "$src" > "$dst"
}

# 1. Global
process_template "$ROOT_DIR/.env.example" "$GLOBAL_TARGET"
echo "✓ Global production environment written to: $GLOBAL_TARGET"

# 2. Per-service
templates=(
  "crm.env.example:crm.env"
  "website-data.env.example:website-data.env"
  "payment-gateway.env.example:payment-gateway.env"
  "gateway.env.example:gateway.env"
  "website-frontend.env.example:website-frontend.env"
  "crm-frontend.env.example:crm-frontend.env"
  "infra.env.example:infra.env"
)

for item in "${templates[@]}"; do
  src_file="${item%%:*}"
  dst_file="${item##*:}"
  process_template "$ROOT_DIR/infra/env/$src_file" "$GEN_DIR/$dst_file"
  echo "  - Generated $GEN_DIR/$dst_file"
done

echo "===================================================="
echo "SUCCESS: Generated production files."
echo "REMINDER: Store these files in your secret vault or password manager."
echo "Fill the <<FILL_ME>> third-party credentials before starting services."
echo "===================================================="
