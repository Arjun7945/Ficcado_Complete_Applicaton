<#
.SYNOPSIS
  Generates strong, cryptographically secure production environment files for Ficcado.
.DESCRIPTION
  Per Finalcleanup.md §B4:
  - Generates strong random secrets (DB/Redis/RabbitMQ >= 32 chars, JWT >= 64 chars, internal keys >= 48 chars)
  - Populates ./.env.production.generated and infra/env/generated/*.env
  - Never prints secrets to console
  - Leaves third-party credentials (Razorpay, R2, SMTP, domains) as <<FILL_ME>>
  - Refuses to overwrite existing files unless -Force is specified.
#>

param(
  [switch]$Force
)

$ErrorActionPreference = "Stop"

$rootDir = Split-Path -Parent $PSScriptRoot
$globalTarget = Join-Path $rootDir ".env.production.generated"
$genDir = Join-Path $rootDir "infra\env\generated"

if ((Test-Path $globalTarget) -and -not $Force) {
  Write-Host "ERROR: Output file '$globalTarget' already exists. Use -Force to overwrite." -ForegroundColor Red
  exit 1
}

# Cryptographic random string generators
function Get-SecureHex([int]$bytes) {
  $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
  $buf = New-Object byte[] $bytes
  $rng.GetBytes($buf)
  $rng.Dispose()
  return ($buf | ForEach-Object { $_.ToString("x2") }) -join ""
}

function Get-SecureBase64Url([int]$bytes) {
  $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
  $buf = New-Object byte[] $bytes
  $rng.GetBytes($buf)
  $rng.Dispose()
  $b64 = [Convert]::ToBase64String($buf)
  return $b64.Replace("+", "-").Replace("/", "_").Replace("=", "")
}

# Generated secrets for this rotation
$dbPassword = Get-SecureHex 24            # 48 chars hex
$crmDbPassword = Get-SecureHex 24         # 48 chars hex
$redisSessionPass = Get-SecureHex 24      # 48 chars hex
$redisCachePass = Get-SecureHex 24        # 48 chars hex
$rabbitmqPass = Get-SecureHex 24          # 48 chars hex
$postgresRootPass = Get-SecureHex 24      # 48 chars hex
$grafanaPass = Get-SecureHex 20           # 40 chars hex
$jwtSecret = Get-SecureBase64Url 48       # 64 chars base64url
$gatewaySecret = Get-SecureHex 32         # 64 chars hex
$internalApiKey = Get-SecureHex 32        # 64 chars hex
$adminBootstrapPass = Get-SecureHex 20    # 40 chars hex

Write-Host "====================================================" -ForegroundColor Cyan
Write-Host " Ficcado Production Secret Generator (Windows)" -ForegroundColor Cyan
Write-Host "====================================================" -ForegroundColor Cyan
Write-Host "✓ Generated cryptographic entropy for DB, Redis, RabbitMQ, JWT, and Gateway." -ForegroundColor Green

if (-not (Test-Path $genDir)) {
  New-Item -ItemType Directory -Path $genDir -Force | Out-Null
}

function Process-Template($templatePath, $outputPath) {
  $content = Get-Content $templatePath -Raw
  $content = $content -replace "CHANGE_ME_CRM_DB_PASSWORD", $crmDbPassword
  $content = $content -replace "CHANGE_ME_DB_PASSWORD", $dbPassword
  $content = $content -replace "CHANGE_ME_POSTGRES_ROOT_PASSWORD", $postgresRootPass
  $content = $content -replace "CHANGE_ME_REDIS_SESSION_PASSWORD", $redisSessionPass
  $content = $content -replace "CHANGE_ME_REDIS_CACHE_PASSWORD", $redisCachePass
  $content = $content -replace "CHANGE_ME_RABBITMQ_PASSWORD", $rabbitmqPass
  $content = $content -replace "CHANGE_ME_JWT_SECRET_MIN_32_BYTES", $jwtSecret
  $content = $content -replace "CHANGE_ME_GATEWAY_SHARED_SECRET", $gatewaySecret
  $content = $content -replace "CHANGE_ME_INTERNAL_API_KEY", $internalApiKey
  $content = $content -replace "CHANGE_ME_ADMIN_BOOTSTRAP_PASSWORD", $adminBootstrapPass
  $content = $content -replace "CHANGE_ME_GRAFANA_PASSWORD", $grafanaPass

  # Third-party placeholders -> <<FILL_ME>>
  $content = $content -replace "CHANGE_ME_RAZORPAY_KEY_ID", "<<FILL_ME_RAZORPAY_KEY_ID>>"
  $content = $content -replace "CHANGE_ME_RAZORPAY_KEY_SECRET", "<<FILL_ME_RAZORPAY_KEY_SECRET>>"
  $content = $content -replace "CHANGE_ME_RAZORPAY_WEBHOOK_SECRET", "<<FILL_ME_RAZORPAY_WEBHOOK_SECRET>>"
  $content = $content -replace "CHANGE_ME_R2_ACCOUNT_ID", "<<FILL_ME_R2_ACCOUNT_ID>>"
  $content = $content -replace "CHANGE_ME_R2_ACCESS_KEY_ID", "<<FILL_ME_R2_ACCESS_KEY_ID>>"
  $content = $content -replace "CHANGE_ME_R2_SECRET_ACCESS_KEY", "<<FILL_ME_R2_SECRET_ACCESS_KEY>>"
  $content = $content -replace "CHANGE_ME_SMTP_PASSWORD", "<<FILL_ME_SMTP_PASSWORD>>"

  Set-Content -Path $outputPath -Value $content -NoNewline
}

# 1. Generate Global File
Process-Template (Join-Path $rootDir ".env.example") $globalTarget
Write-Host "✓ Global production environment written to: $globalTarget" -ForegroundColor Green

# 2. Generate Per-service files
$serviceMap = @{
  "crm.env.example" = "crm.env";
  "website-data.env.example" = "website-data.env";
  "payment-gateway.env.example" = "payment-gateway.env";
  "gateway.env.example" = "gateway.env";
  "website-frontend.env.example" = "website-frontend.env";
  "crm-frontend.env.example" = "crm-frontend.env";
  "infra.env.example" = "infra.env";
}

foreach ($tmpl in $serviceMap.Keys) {
  $src = Join-Path $rootDir "infra\env\$tmpl"
  $dst = Join-Path $genDir $serviceMap[$tmpl]
  Process-Template $src $dst
  Write-Host "  - Generated $dst" -ForegroundColor Gray
}

Write-Host "====================================================" -ForegroundColor Cyan
Write-Host "SUCCESS: Generated production files." -ForegroundColor Green
Write-Host "REMINDER: Store these files in your secret vault or password manager." -ForegroundColor Yellow
Write-Host "Fill the <<FILL_ME>> third-party credentials before starting services." -ForegroundColor Yellow
Write-Host "====================================================" -ForegroundColor Cyan
