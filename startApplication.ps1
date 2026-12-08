<#
.SYNOPSIS
  Starts the whole Ficcado stack: Docker infra -> 3 backends -> 2 frontends.

.DESCRIPTION
  1. Pre-flight checks (Docker, Java, Node, env files).
  2. docker compose up -d (infra/) and waits until every container is healthy.
  3. Opens each backend in its own terminal tab (Windows Terminal, or a separate
     PowerShell window if Windows Terminal is not installed) and waits for its health check.
  4. Opens each frontend in its own terminal tab and waits until it answers.
  5. Prints a status table and an overall SUCCESS / FAILED result.

  Anything already listening on its port is reported as ALREADY RUNNING and not started twice.
  Every service also writes its output to logs\<service>.log.

.EXAMPLE
  .\startApplication.ps1
  .\startApplication.ps1 -SkipFrontends
  .\startApplication.ps1 -TimeoutSeconds 300

  If scripts are blocked on your machine:
  powershell -ExecutionPolicy Bypass -File .\startApplication.ps1
#>
[CmdletBinding()]
param(
    [switch]$SkipFrontends,
    [int]$TimeoutSeconds = 240,
    # Internal: used by the spawned terminal tabs. Do not call directly.
    [string]$RunService
)

$ErrorActionPreference = 'Stop'
$Root    = Split-Path -Parent $MyInvocation.MyCommand.Path
$LogDir  = Join-Path $Root 'logs'
$InfraEnv = Join-Path $Root 'infra\.env'
$GenDir  = Join-Path $Root 'infra\env\generated'
$RazorpayEnv = Join-Path $Root 'infra\env\razorpay.env'

# ---------------------------------------------------------------------------
# Service catalogue
# ---------------------------------------------------------------------------
$Backends = @(
    @{ Key='crm';     Name='CRM backend';          Port=8081; Dir='crm\backend\ficcado_crm_backend';               EnvFile='crm.env';             DbPassKey='CRM_DB_PASSWORD';     Health='http://localhost:8000/health/ficcado-data' },
    @{ Key='website'; Name='Website-Data backend'; Port=8082; Dir='website\backend\ficcado_website_data';          EnvFile='website-data.env';    DbPassKey='WEBSITE_DB_PASSWORD'; Health='http://localhost:8000/health/website-data' },
    @{ Key='payment'; Name='Payment backend';      Port=8083; Dir='payment\backend\ficcado_payment_gateway_data';  EnvFile='payment-gateway.env'; DbPassKey='PAYMENT_DB_PASSWORD'; Health='http://localhost:8000/health/payment-gateway' }
)
$Frontends = @(
    @{ Key='storefront'; Name='Storefront frontend'; Port=3000; Dir='website\frontend';    Health='http://localhost:3000' },
    @{ Key='crm-ui';     Name='CRM admin frontend';  Port=3001; Dir='crm\ficcado_crm_app'; Health='http://localhost:3001' }
)
$FailurePattern = 'APPLICATION FAILED TO START|Application run failed|BUILD FAILURE|EADDRINUSE|Failed to start server|npm ERR!'

# ---------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------
function Get-EnvFileValue([string]$Path, [string]$Key) {
    $line = Get-Content $Path | Where-Object { $_ -match "^$Key=" } | Select-Object -First 1
    if ($null -eq $line) { return $null }
    return ($line -split '=', 2)[1]
}

function Import-EnvFile([string]$Path) {
    Get-Content $Path |
        Where-Object { $_ -match '^[A-Za-z_][A-Za-z0-9_]*=' -and $_ -notmatch '<<FILL_ME' } |
        ForEach-Object { $k, $v = $_ -split '=', 2; Set-Item -Path "env:$k" -Value $v }
}

function Test-PortListening([int]$Port) {
    $c = Get-NetTCPConnection -State Listen -LocalPort $Port -ErrorAction SilentlyContinue
    return [bool]$c
}

function Test-HttpUp([string]$Url) {
    try {
        $r = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 60
        return ($r.StatusCode -ge 200 -and $r.StatusCode -lt 400)
    } catch {
        return $false
    }
}

function Write-Step([string]$Text) { Write-Host ""; Write-Host "==> $Text" -ForegroundColor Cyan }

# ---------------------------------------------------------------------------
# Child mode: runs inside a spawned terminal tab and starts ONE service
# ---------------------------------------------------------------------------
if ($RunService) {
    # Native tools write progress to stderr; never treat that as a terminating error here
    $ErrorActionPreference = 'Continue'
    $log = Join-Path $LogDir "$RunService.log"
    $be = $Backends  | Where-Object { $_.Key -eq $RunService }
    $fe = $Frontends | Where-Object { $_.Key -eq $RunService }

    if ($be) {
        $Host.UI.RawUI.WindowTitle = "Ficcado - $($be.Name) :$($be.Port)"
        Import-EnvFile (Join-Path $GenDir $be.EnvFile)
        # Shared secrets always come from infra/.env so they match the running containers
        $env:GATEWAY_SHARED_SECRET  = Get-EnvFileValue $InfraEnv 'GATEWAY_SHARED_SECRET'
        $env:RABBITMQ_USER          = Get-EnvFileValue $InfraEnv 'RABBITMQ_USER'
        $env:RABBITMQ_PASSWORD      = Get-EnvFileValue $InfraEnv 'RABBITMQ_PASSWORD'
        $env:REDIS_SESSION_PASSWORD = Get-EnvFileValue $InfraEnv 'REDIS_SESSION_PASSWORD'
        $env:REDIS_CACHE_PASSWORD   = Get-EnvFileValue $InfraEnv 'REDIS_CACHE_PASSWORD'
        $env:DB_PASSWORD            = Get-EnvFileValue $InfraEnv $be.DbPassKey
        if ($be.Key -eq 'payment') {
            # Razorpay keys live in one file only: infra\env\razorpay.env
            Import-EnvFile $RazorpayEnv
        }
        # Local development overrides
        $env:SPRING_PROFILES_ACTIVE = 'dev'
        $env:SESSION_COOKIE_SECURE  = 'false'
        $env:CORS_ALLOWED_ORIGINS   = 'http://localhost:3000,http://localhost:3001'
        $env:PUBLIC_SITE_ORIGIN     = 'http://localhost:3000'
        $env:MAIL_ENABLED           = 'false'
        Remove-Item env:BOOTSTRAP_ADMIN_EMAIL, env:BOOTSTRAP_ADMIN_PASSWORD -ErrorAction SilentlyContinue

        $svcDir = Join-Path $Root $be.Dir
        Set-Location $svcDir
        [Environment]::CurrentDirectory = $svcDir
        # Full path: Windows may skip the current folder when resolving commands
        $mvnw = Join-Path $svcDir 'mvnw.cmd'
        Write-Host "Starting $($be.Name) on port $($be.Port)  (log: $log)" -ForegroundColor Cyan
        & $mvnw spring-boot:run 2>&1 | ForEach-Object { "$_" } | Tee-Object -FilePath $log
    }
    elseif ($fe) {
        $Host.UI.RawUI.WindowTitle = "Ficcado - $($fe.Name) :$($fe.Port)"
        $svcDir = Join-Path $Root $fe.Dir
        Set-Location $svcDir
        [Environment]::CurrentDirectory = $svcDir
        if ($fe.Key -eq 'crm-ui') {
            # Must sign admin sessions with the same secret as the CRM backend
            $env:JWT_SECRET = Get-EnvFileValue (Join-Path $GenDir 'crm.env') 'JWT_SECRET'
        }
        # next dev reads PORT (avoids PowerShell swallowing "npm run dev -- -p N")
        $env:PORT = "$($fe.Port)"
        if (-not (Test-Path 'node_modules')) {
            Write-Host "node_modules missing - running npm install first..." -ForegroundColor Yellow
            & npm.cmd install 2>&1 | ForEach-Object { "$_" } | Tee-Object -FilePath $log
        }
        Write-Host "Starting $($fe.Name) on port $($fe.Port)  (log: $log)" -ForegroundColor Cyan
        & npm.cmd run dev 2>&1 | ForEach-Object { "$_" } | Tee-Object -FilePath $log -Append
    }
    else {
        Write-Host "Unknown service '$RunService'" -ForegroundColor Red
    }
    Write-Host ""
    Write-Host "$RunService has stopped. Close this tab when done." -ForegroundColor Yellow
    return
}

# ---------------------------------------------------------------------------
# Orchestrator mode
# ---------------------------------------------------------------------------
$Results = New-Object System.Collections.ArrayList
function Add-Result([string]$Name, [string]$Port, [string]$Status, [string]$Detail) {
    [void]$Results.Add([pscustomobject]@{ Component = $Name; Port = $Port; Status = $Status; Detail = $Detail })
}

$UseWt = [bool](Get-Command wt.exe -ErrorAction SilentlyContinue)
function Start-ServiceTab([string]$Key, [string]$Title) {
    $script = $PSCommandPath
    if (-not $script) { $script = Join-Path $Root 'startApplication.ps1' }
    if ($UseWt) {
        $wtArgs = "-w ficcado new-tab --title `"$Title`" --startingDirectory `"$Root`" powershell.exe -NoExit -ExecutionPolicy Bypass -File `"$script`" -RunService $Key"
        Start-Process -FilePath 'wt.exe' -ArgumentList $wtArgs | Out-Null
    } else {
        Start-Process -FilePath 'powershell.exe' -WorkingDirectory $Root `
            -ArgumentList @('-NoExit', '-ExecutionPolicy', 'Bypass', '-File', "`"$script`"", '-RunService', $Key) | Out-Null
    }
}

function Wait-ForService($Svc, [string]$Kind) {
    $log = Join-Path $LogDir "$($Svc.Key).log"
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        if ((Test-PortListening $Svc.Port) -and (Test-HttpUp $Svc.Health)) {
            return @{ Ok = $true; Detail = $Svc.Health }
        }
        if ((Test-Path $log) -and (Select-String -Path $log -Pattern $FailurePattern -Quiet)) {
            $hint = Select-String -Path $log -Pattern 'Caused by: .{0,140}|Description:|password authentication failed.{0,60}|EADDRINUSE.{0,60}|npm ERR!.{0,100}' |
                    Select-Object -Last 1
            $msg = "startup error - see logs\$($Svc.Key).log"
            if ($hint) { $msg = "$($hint.Matches[0].Value.Trim()) (logs\$($Svc.Key).log)" }
            return @{ Ok = $false; Detail = $msg }
        }
        Start-Sleep -Seconds 3
    }
    return @{ Ok = $false; Detail = "no healthy response within $TimeoutSeconds s - see logs\$($Svc.Key).log" }
}

Write-Host "============================================================" -ForegroundColor Cyan
Write-Host "  Ficcado - start full application stack"                    -ForegroundColor Cyan
Write-Host "============================================================" -ForegroundColor Cyan

# --- 1. Pre-flight ---------------------------------------------------------
Write-Step "Pre-flight checks"
$preflightOk = $true
foreach ($tool in @('docker', 'java', 'node', 'npm')) {
    if (Get-Command $tool -ErrorAction SilentlyContinue) { Write-Host "  [ok]   $tool found" }
    else { Write-Host "  [FAIL] $tool is not installed / not on PATH" -ForegroundColor Red; $preflightOk = $false }
}
cmd /c "docker info >nul 2>&1"
if ($LASTEXITCODE -ne 0) { Write-Host "  [FAIL] Docker engine is not running - start Docker Desktop" -ForegroundColor Red; $preflightOk = $false }
else { Write-Host "  [ok]   Docker engine running" }
$requiredFiles = @($InfraEnv) + ($Backends | ForEach-Object { Join-Path $GenDir $_.EnvFile })
foreach ($f in $requiredFiles) {
    if (Test-Path $f) { Write-Host "  [ok]   $($f.Substring($Root.Length + 1))" }
    else { Write-Host "  [FAIL] missing $($f.Substring($Root.Length + 1)) - see guide.md section 3" -ForegroundColor Red; $preflightOk = $false }
}
if (-not (Test-Path $RazorpayEnv)) {
    Write-Host "  [FAIL] missing infra\env\razorpay.env - copy infra\env\razorpay.env.example and fill in your Razorpay keys" -ForegroundColor Red
    $preflightOk = $false
} else {
    $rzpMissing = @('RAZORPAY_KEY_ID', 'RAZORPAY_KEY_SECRET', 'RAZORPAY_WEBHOOK_SECRET') | Where-Object {
        $v = Get-EnvFileValue $RazorpayEnv $_
        (-not $v) -or ($v -match 'CHANGE_ME|XXXX|FILL_ME')
    }
    if ($rzpMissing) {
        Write-Host "  [FAIL] infra\env\razorpay.env has no real value for: $($rzpMissing -join ', ')" -ForegroundColor Red
        $preflightOk = $false
    } else {
        $rzpMode = if ((Get-EnvFileValue $RazorpayEnv 'RAZORPAY_KEY_ID') -like 'rzp_live_*') { 'LIVE' } else { 'TEST' }
        Write-Host "  [ok]   infra\env\razorpay.env (Razorpay $rzpMode mode)"
    }
}
if (-not $preflightOk) {
    Write-Host ""
    Write-Host "FAILED: pre-flight checks did not pass. Nothing was started." -ForegroundColor Red
    exit 1
}
New-Item -ItemType Directory -Force -Path $LogDir | Out-Null

# --- 2. Docker infrastructure ----------------------------------------------
Write-Step "Starting Docker infrastructure (infra/docker-compose.yml)"
Push-Location (Join-Path $Root 'infra')
cmd /c "docker compose up -d 2>&1" | ForEach-Object { Write-Host "  $_" }
$composeExit = $LASTEXITCODE
Pop-Location

$containers = @('ficcado-postgres', 'ficcado-redis-session', 'ficcado-redis-cache', 'ficcado-rabbitmq', 'ficcado-gateway')
$deadline = (Get-Date).AddSeconds(120)
do {
    $states = @{}
    foreach ($c in $containers) {
        $s = (cmd /c "docker inspect -f {{.State.Health.Status}} $c 2>nul")
        if (-not $s) { $s = 'missing' }
        $states[$c] = "$s".Trim()
    }
    $pending = @($states.Values | Where-Object { $_ -ne 'healthy' })
    if ($pending.Count -eq 0) { break }
    Start-Sleep -Seconds 3
} while ((Get-Date) -lt $deadline)

$infraOk = $true
foreach ($c in $containers) {
    if ($states[$c] -eq 'healthy') { Add-Result $c 'docker' 'RUNNING' 'healthy' }
    else { Add-Result $c 'docker' 'FAILED' "status: $($states[$c])"; $infraOk = $false }
}
if (-not $infraOk -or $composeExit -ne 0) {
    Write-Host "  Infrastructure is not healthy - backends will not be started." -ForegroundColor Red
}
else {
    Write-Host "  All containers healthy." -ForegroundColor Green

    # --- 3. Backends -------------------------------------------------------
    Write-Step "Starting backends (each in its own terminal tab)"
    $toWait = @()
    foreach ($be in $Backends) {
        if (Test-PortListening $be.Port) {
            Write-Host "  $($be.Name): port $($be.Port) already in use - not starting a second copy" -ForegroundColor Yellow
            if (Test-HttpUp $be.Health) { Add-Result $be.Name $be.Port 'ALREADY RUNNING' $be.Health }
            else { Add-Result $be.Name $be.Port 'FAILED' "port $($be.Port) is busy but the health check fails" }
            continue
        }
        Remove-Item (Join-Path $LogDir "$($be.Key).log") -ErrorAction SilentlyContinue
        Start-ServiceTab $be.Key "$($be.Name) :$($be.Port)"
        Write-Host "  launched $($be.Name)"
        $toWait += $be
        Start-Sleep -Seconds 2
    }
    foreach ($be in $toWait) {
        Write-Host "  waiting for $($be.Name) ..." -NoNewline
        $r = Wait-ForService $be 'backend'
        if ($r.Ok) { Write-Host " up" -ForegroundColor Green; Add-Result $be.Name $be.Port 'RUNNING' $r.Detail }
        else { Write-Host " FAILED" -ForegroundColor Red; Add-Result $be.Name $be.Port 'FAILED' $r.Detail }
    }

    # --- 4. Frontends ------------------------------------------------------
    if (-not $SkipFrontends) {
        Write-Step "Starting frontends (each in its own terminal tab)"
        $toWait = @()
        foreach ($fe in $Frontends) {
            if (Test-PortListening $fe.Port) {
                Write-Host "  $($fe.Name): port $($fe.Port) already in use - not starting a second copy" -ForegroundColor Yellow
                if (Test-HttpUp $fe.Health) { Add-Result $fe.Name $fe.Port 'ALREADY RUNNING' $fe.Health }
                else { Add-Result $fe.Name $fe.Port 'FAILED' "port $($fe.Port) is busy but the page does not load" }
                continue
            }
            Remove-Item (Join-Path $LogDir "$($fe.Key).log") -ErrorAction SilentlyContinue
            Start-ServiceTab $fe.Key "$($fe.Name) :$($fe.Port)"
            Write-Host "  launched $($fe.Name)"
            $toWait += $fe
            Start-Sleep -Seconds 2
        }
        foreach ($fe in $toWait) {
            Write-Host "  waiting for $($fe.Name) ..." -NoNewline
            $r = Wait-ForService $fe 'frontend'
            if ($r.Ok) { Write-Host " up" -ForegroundColor Green; Add-Result $fe.Name $fe.Port 'RUNNING' $r.Detail }
            else { Write-Host " FAILED" -ForegroundColor Red; Add-Result $fe.Name $fe.Port 'FAILED' $r.Detail }
        }
    }
}

# --- 5. Summary ------------------------------------------------------------
Write-Step "Status"
$expected = $containers.Count + $Backends.Count
if (-not $SkipFrontends) { $expected += $Frontends.Count }
$nameWidth = 24
Write-Host ("  {0,-$nameWidth} {1,-7} {2,-16} {3}" -f 'COMPONENT', 'PORT', 'STATUS', 'DETAIL')
foreach ($r in $Results) {
    $color = 'Green'
    if ($r.Status -eq 'FAILED') { $color = 'Red' } elseif ($r.Status -eq 'ALREADY RUNNING') { $color = 'Yellow' }
    Write-Host ("  {0,-$nameWidth} {1,-7} {2,-16} {3}" -f $r.Component, $r.Port, $r.Status, $r.Detail) -ForegroundColor $color
}
$failed  = @($Results | Where-Object { $_.Status -eq 'FAILED' })
$missing = $expected - $Results.Count
Write-Host ""
if ($failed.Count -eq 0 -and $missing -eq 0) {
    Write-Host "============================================================" -ForegroundColor Green
    Write-Host "  SUCCESS: all $expected components are running."              -ForegroundColor Green
    Write-Host "    Storefront     http://localhost:3000"                      -ForegroundColor Green
    Write-Host "    CRM dashboard  http://localhost:3001"                      -ForegroundColor Green
    Write-Host "    API gateway    http://localhost:8000"                      -ForegroundColor Green
    Write-Host "    RabbitMQ UI    http://localhost:15672"                     -ForegroundColor Green
    Write-Host "============================================================" -ForegroundColor Green
    exit 0
}
else {
    Write-Host "============================================================" -ForegroundColor Red
    Write-Host "  FAILED: $($failed.Count) component(s) failed, $missing not started." -ForegroundColor Red
    foreach ($f in $failed) { Write-Host "    - $($f.Component): $($f.Detail)" -ForegroundColor Red }
    Write-Host "  Logs: $LogDir"                                                -ForegroundColor Red
    Write-Host "============================================================" -ForegroundColor Red
    exit 1
}
