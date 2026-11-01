<#
.SYNOPSIS
  Rebuilds the synthetic demo database regbridge_dev from scratch: schema, runtime role, seed, one AI run.

.DESCRIPTION
  For demos and manual run-throughs only. Safe to run again and again: every run starts from a new, empty database.

    1. Safety checks: the target is always regbridge_dev (never the real-data database regbridge, and never a database
       whose regbridge.data_kind is 'real'); nothing else may be connected to regbridge_dev (the script lists the
       connections and stops; it never ends anyone else's session); the backend port must be free.
    2. Drops and recreates regbridge_dev (owner regbridge_owner), sets regbridge.data_kind = 'synthetic'.
    3. Creates the roles regbridge_owner and regbridge_app only if they are missing (asks for their passwords).
    4. docs/db/runtime-role.sql before the migration (the app's role must exist and may connect).
    5. Migrates: starts its OWN backend (core/, mvnw spring-boot:run, port 8090 by default), which runs Flyway as
       regbridge_owner and connects as regbridge_app.
    6. docs/db/runtime-role.sql again (grants on the tables Flyway just created).
    7. Loads the synthetic seed (docs/synthetic-data/seed-data.sql) as regbridge_owner.
    8. Runs the AI service once (regbridge-ai suggest) against that backend with the documented synthetic demo API
       key, so the review queue's audit sample has items. It uses a fresh, temporary model directory, so the run is
       always the untrained cold-start model (version 0): the same demo every time, and ai-service/models is never
       touched.
    9. Stops the backend it started (only that process tree), and prints the demo logins.

  Passwords: taken from environment variables if set, otherwise asked for (hidden input). They are never written to
  a file or put on a command line (psql reads them from PGPASSWORD, a new role's password goes to psql through
  stdin, the backend gets them as environment variables).
    PGPASSWORD_SUPERUSER  the PostgreSQL superuser's password (default user: postgres)
    FLYWAY_PASSWORD       regbridge_owner's password (the schema owner, also used for the seed)
    DB_PASSWORD           regbridge_app's password (the app's runtime role)

  Needs: PostgreSQL 18 client (psql) on PATH, JDK 25 (the backend), and for step 8 the AI service's virtual
  environment (ai-service/.venv, see README.md); without it step 8 is skipped with a note. Docker is not needed.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File docs\demo\reset-demo.ps1
.EXAMPLE
  powershell -ExecutionPolicy Bypass -File docs\demo\reset-demo.ps1 -PgPort 55432 -SkipAi
#>
[CmdletBinding()]
param(
  [string]$PgHost = "localhost",
  [int]$PgPort = 5432,
  [string]$SuperUser = "postgres",
  [int]$BackendPort = 8090,
  [switch]$SkipAi
)

$ErrorActionPreference = "Stop"
# The database this script rebuilds. Not a parameter on purpose: it must never point at the real-data database.
$Database = "regbridge_dev"
$RealDatabase = "regbridge"
$Owner = "regbridge_owner"
$AppRole = "regbridge_app"
# The synthetic AI service's demo API key: fictitious, documented in CLAUDE.md, refused by any real-data database.
$DemoApiKey = "rbk_demoaisvc001_SYNTHETIC-demo-key-not-secret-0123456789abc"
$DemoPassword = "RegBridge-Demo-2026"

$Root = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
$Core = Join-Path $Root "core"
$AiService = Join-Path $Root "ai-service"
$RoleScript = Join-Path $Root "docs\db\runtime-role.sql"
$Seed = Join-Path $Root "docs\synthetic-data\seed-data.sql"

if ($Database -eq $RealDatabase) {
  throw "Refusing: this script never touches the real-data database '$RealDatabase'."
}

function Step([string]$text) { Write-Host ""; Write-Host "== $text" -ForegroundColor Cyan }

function Secret([string]$envName, [string]$prompt) {
  $value = [Environment]::GetEnvironmentVariable($envName)
  if ($value) { return $value }
  $secure = Read-Host -AsSecureString $prompt
  $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
  try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
  finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}

# Runs psql as $user on $db; the password goes through PGPASSWORD (never the command line), $sql through stdin.
function Invoke-Psql([string]$user, [string]$password, [string]$db, [string]$sql, [string[]]$extra = @()) {
  $previous = $env:PGPASSWORD
  $env:PGPASSWORD = $password
  # Windows PowerShell 5.1 turns every stderr line of a native program (even a NOTICE) into an error under "Stop":
  # psql is judged by its exit code instead
  $previousPreference = $ErrorActionPreference
  $ErrorActionPreference = "Continue"
  try {
    $arguments = @("-h", $PgHost, "-p", "$PgPort", "-U", $user, "-d", $db, "-v", "ON_ERROR_STOP=1", "-q", "-t", "-A",
      "-X") + $extra
    if ($sql) {
      $output = $sql | & psql.exe @arguments 2>&1
    } else {
      $output = & psql.exe @arguments 2>&1
    }
    $lines = @($output | ForEach-Object { "$_" })
    if ($LASTEXITCODE -ne 0) { throw "psql failed ($user on $db): $($lines -join ' ')" }
    return (($lines | Where-Object { -not $_.StartsWith("NOTICE:") -and -not $_.StartsWith("psql:") }) -join "`n").Trim()
  } finally {
    $ErrorActionPreference = $previousPreference
    $env:PGPASSWORD = $previous
  }
}

function Quote([string]$text) { return "'" + $text.Replace("'", "''") + "'" }

if (-not (Get-Command psql.exe -ErrorAction SilentlyContinue)) {
  throw "psql not found: add PostgreSQL's bin folder to PATH (e.g. C:\Program Files\PostgreSQL\18\bin)."
}

Step "Passwords (from the environment, or asked for now)"
$superPassword = Secret "PGPASSWORD_SUPERUSER" "Password of the PostgreSQL superuser '$SuperUser'"
$ownerPassword = Secret "FLYWAY_PASSWORD" "Password of $Owner (the schema owner; FLYWAY_PASSWORD)"
$appPassword = Secret "DB_PASSWORD" "Password of $AppRole (the app's role; DB_PASSWORD)"

Step "Safety checks"
$exists = Invoke-Psql $SuperUser $superPassword "postgres" "SELECT count(*) FROM pg_database WHERE datname = $(Quote $Database);"
if ($exists -eq "1") {
  $kind = Invoke-Psql $SuperUser $superPassword $Database "SELECT coalesce(current_setting('regbridge.data_kind', true), '');"
  if ($kind -eq "real") {
    throw "Refusing: $Database says regbridge.data_kind = 'real'. This script only rebuilds the synthetic demo database."
  }
  $connections = Invoke-Psql $SuperUser $superPassword "postgres" @"
SELECT pid || '  ' || usename || '  ' || coalesce(application_name, '') || '  ' || coalesce(client_addr::text, 'local')
FROM pg_stat_activity WHERE datname = $(Quote $Database) AND pid <> pg_backend_pid();
"@
  if ($connections) {
    Write-Host "Something is connected to ${Database}:" -ForegroundColor Yellow
    Write-Host $connections
    throw ("Refusing to drop $Database while it is in use. Stop what is connected (e.g. a backend started with " +
      "mvnw spring-boot:run, a psql session, an IDE's database view), then run this script again. It never ends " +
      "other people's connections itself.")
  }
}
if (Test-NetConnection -ComputerName localhost -Port $BackendPort -InformationLevel Quiet -WarningAction SilentlyContinue) {
  throw "Port $BackendPort is in use. Free it, or choose another with -BackendPort."
}
Write-Host "OK: target $Database on ${PgHost}:$PgPort, nothing connected, port $BackendPort free."

Step "Roles (created only if missing)"
foreach ($role in @(@{ Name = $Owner; Password = $ownerPassword; Options = "LOGIN" },
                    @{ Name = $AppRole; Password = $appPassword;
                       Options = "LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS" })) {
  $has = Invoke-Psql $SuperUser $superPassword "postgres" "SELECT count(*) FROM pg_roles WHERE rolname = $(Quote $role.Name);"
  if ($has -eq "1") {
    Write-Host "$($role.Name): exists (its password is left as it is)"
  } else {
    # through stdin, so the password is not on any command line
    Invoke-Psql $SuperUser $superPassword "postgres" "CREATE ROLE $($role.Name) $($role.Options) PASSWORD $(Quote $role.Password);" | Out-Null
    Write-Host "$($role.Name): created"
  }
}

Step "Rebuilding $Database"
Invoke-Psql $SuperUser $superPassword "postgres" "DROP DATABASE IF EXISTS $Database;" | Out-Null
Invoke-Psql $SuperUser $superPassword "postgres" "CREATE DATABASE $Database OWNER $Owner ENCODING 'UTF8';" | Out-Null
Invoke-Psql $SuperUser $superPassword "postgres" "ALTER DATABASE $Database SET regbridge.data_kind = 'synthetic';" | Out-Null
Write-Host "created, owner $Owner, regbridge.data_kind = 'synthetic'"

Step "Runtime role, before the migration (docs/db/runtime-role.sql)"
Invoke-Psql $SuperUser $superPassword $Database "" @("-v", "owner=$Owner", "-f", $RoleScript) | Out-Null
Write-Host "done"

Step "Migrating: starting a backend of our own on port $BackendPort (Flyway runs as $Owner)"
$log = Join-Path $env:TEMP "regbridge-reset-backend.log"
$backend = $null
$saved = @{}
foreach ($name in @("DB_URL", "DB_USER", "DB_PASSWORD", "FLYWAY_USER", "FLYWAY_PASSWORD", "SERVER_PORT")) {
  $saved[$name] = [Environment]::GetEnvironmentVariable($name)
}
try {
  $env:DB_URL = "jdbc:postgresql://${PgHost}:$PgPort/$Database"
  $env:DB_USER = $AppRole
  $env:DB_PASSWORD = $appPassword
  $env:FLYWAY_USER = $Owner
  $env:FLYWAY_PASSWORD = $ownerPassword
  $env:SERVER_PORT = "$BackendPort"
  # UTC: PostgreSQL servers on Linux refuse the old Windows zone name Asia/Calcutta (see CLAUDE.md, Open items)
  $backend = Start-Process -FilePath "cmd.exe" -PassThru -WindowStyle Hidden -WorkingDirectory $Core `
    -RedirectStandardOutput $log -RedirectStandardError "$log.err" `
    -ArgumentList "/d", "/s", "/c", ("`"`"$(Join-Path $Core 'mvnw.cmd')`" -q spring-boot:run " +
      "`"-Dspring-boot.run.jvmArguments=-Duser.timezone=UTC`"`"")
  $ready = $false
  for ($i = 0; $i -lt 300; $i++) {
    if ($backend.HasExited) { break }
    try {
      $response = Invoke-WebRequest -UseBasicParsing -TimeoutSec 2 "http://localhost:$BackendPort/api/auth/csrf"
      if ($response.StatusCode -eq 200) { $ready = $true; break }
    } catch { }
    Start-Sleep -Seconds 1
  }
  if (-not $ready) {
    Write-Host (Get-Content $log -Tail 30 -ErrorAction SilentlyContinue | Out-String)
    throw "The backend did not start (log: $log)."
  }
  Write-Host "backend up; migrations applied"

  Step "Runtime role, after the migration"
  Invoke-Psql $SuperUser $superPassword $Database "" @("-v", "owner=$Owner", "-f", $RoleScript) | Out-Null
  Write-Host "done"

  Step "Loading the synthetic seed (docs/synthetic-data/seed-data.sql) as $Owner"
  Invoke-Psql $Owner $ownerPassword $Database "" @("-f", $Seed) | Out-Null
  $counts = Invoke-Psql $Owner $ownerPassword $Database @"
SELECT (SELECT count(*) FROM requirement) || ' requirements, ' || (SELECT count(*) FROM artifact) || ' artifacts, '
    || (SELECT count(*) FROM mapping) || ' mappings, ' || (SELECT count(*) FROM app_user) || ' users';
"@
  Write-Host "loaded: $counts"

  Step "One AI run (so the audit sample has items)"
  $cli = Join-Path $AiService ".venv\Scripts\regbridge-ai.exe"
  if ($SkipAi) {
    Write-Host "skipped (-SkipAi)"
  } elseif (-not (Test-Path $cli)) {
    Write-Host ("skipped: the AI service isn't installed ($cli missing; see README.md). The queue then shows only " +
      "the seed's suggestions, and the audit sample is empty.") -ForegroundColor Yellow
  } else {
    $models = Join-Path $env:TEMP ("regbridge-reset-models-" + [Guid]::NewGuid().ToString("N"))
    $aiSaved = @{}
    foreach ($name in @("REGBRIDGE_AI_BACKEND_URL", "REGBRIDGE_AI_API_KEY", "REGBRIDGE_AI_MODEL_DIR")) {
      $aiSaved[$name] = [Environment]::GetEnvironmentVariable($name)
    }
    Push-Location $AiService
    try {
      $env:REGBRIDGE_AI_BACKEND_URL = "http://localhost:$BackendPort"
      $env:REGBRIDGE_AI_API_KEY = $DemoApiKey
      $env:REGBRIDGE_AI_MODEL_DIR = $models
      if (-not (Test-Path (Join-Path $AiService ".cache"))) {
        Write-Host "downloading the embedding model once (BAAI/bge-small-en-v1.5, into ai-service/.cache)"
        & $cli download-model
        if ($LASTEXITCODE -ne 0) { throw "regbridge-ai download-model failed" }
      }
      & $cli suggest
      if ($LASTEXITCODE -ne 0) { throw "regbridge-ai suggest failed" }
    } finally {
      Pop-Location
      foreach ($name in $aiSaved.Keys) { [Environment]::SetEnvironmentVariable($name, $aiSaved[$name]) }
      Remove-Item -Recurse -Force $models -ErrorAction SilentlyContinue
    }
    $audit = Invoke-Psql $Owner $ownerPassword $Database @"
SELECT count(*) FROM mapping m
WHERE m.status = 'pending' AND EXISTS (SELECT 1 FROM unnest(m.flags) AS f WHERE f LIKE 'audit%');
"@
    Write-Host "audit sample: $audit pending suggestion(s) to decide first"
  }
} finally {
  if ($backend -and -not $backend.HasExited) {
    # only the process tree this script started
    & taskkill /PID $backend.Id /T /F | Out-Null
    Write-Host "stopped the backend this script started (port $BackendPort)"
  }
  foreach ($name in $saved.Keys) { [Environment]::SetEnvironmentVariable($name, $saved[$name]) }
}

Step "Ready: $Database holds the synthetic demo"
Write-Host "Start the app:   powershell -ExecutionPolicy Bypass -File docs\real-data\run-instance.ps1 -Environment synthetic"
Write-Host "                 ->  http://synthetic.localhost:8080 (it builds the UI and the jar from the current code)"
Write-Host ""
Write-Host "Demo logins (synthetic data only; password for every person: $DemoPassword)"
Write-Host "  admin       seed-bot@regbridge.local      Synthetic data seeder: users, service accounts, API keys"
Write-Host "  reviewer    reviewer.a@regbridge.local    Synthetic Reviewer A"
Write-Host "  reviewer    reviewer.b@regbridge.local    Synthetic Reviewer B (the second reviewer: maker-checker)"
Write-Host "  viewer      viewer@regbridge.local        Synthetic Viewer: reads everything, decides nothing"
Write-Host "  (inactive)  reviewer.c@regbridge.local    Synthetic Reviewer C: can't log in"
Write-Host "  AI service  API key $DemoApiKey"
Write-Host ""
Write-Host "Demo: docs/demo/demo-script.md; full run-through: docs/demo/checklist.md"
