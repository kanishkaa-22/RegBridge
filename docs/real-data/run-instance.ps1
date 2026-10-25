<#
.SYNOPSIS
  Runs one RegBridge environment: synthetic (regbridge_dev) or real (regbridge). The same app, twice, never one app
  switching databases.

.DESCRIPTION
    1. Refuses a busy port (8080 synthetic, 8081 real).
    2. Builds the current UI into the backend (npm run build:backend) and the jar, in a build copy outside the repo
       (%LOCALAPPDATA%\RegBridge\build), so core\target of a development backend is never touched; then copies the jar
       to %LOCALAPPDATA%\RegBridge\instances\<environment>\, so rebuilding one environment never swaps the other's jar.
       -SkipBuild runs the jar built last time.
    3. Starts it in this window (Ctrl+C stops it) in UTC, with the environment's settings:

         environment  browser address                 database       session cookie          Flyway
         synthetic    http://synthetic.localhost:8080  regbridge_dev  REGBRIDGE_SESSION       in the app (as today)
         real         http://real.localhost:8081       regbridge      REGBRIDGE_SESSION_REAL  off: migrate first (Migrate)

       Each instance links to the other ("Switch environment"); you log in to each separately. The instance refuses
       to start if its database holds the other kind of data (EnvironmentGuard), if the schema isn't fully migrated
       (SchemaGuard), and the real one in any time zone but UTC.

  Passwords: environment variables if set, otherwise hidden prompts; never in a file or on a command line.
    DB_PASSWORD      regbridge_app's password (the app's runtime role; both environments)
    FLYWAY_PASSWORD  regbridge_owner's password: synthetic only. The real instance never gets it (it is removed from
                     the real instance's environment), so the running real app can't change the schema.

  Needs: Node 24 (the UI build), JDK 25, PostgreSQL running; for real, a migrated regbridge (docs/real-data/setup.md).

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File docs\real-data\run-instance.ps1 -Environment real
.EXAMPLE
  powershell -ExecutionPolicy Bypass -File docs\real-data\run-instance.ps1 -Environment synthetic -SkipBuild
#>
[CmdletBinding()]
param(
  [Parameter(Mandatory = $true)][ValidateSet("synthetic", "real")][string]$Environment,
  [switch]$SkipBuild,
  [string]$PgHost = "localhost",
  [int]$PgPort = 5432,
  [int]$Port = 0
)

$ErrorActionPreference = "Stop"
. (Join-Path $PSScriptRoot "common.ps1")

$settings = @{
  synthetic = @{ Port = 8080; Host = "synthetic.localhost"; Database = "regbridge_dev"; Cookie = "REGBRIDGE_SESSION";
                 Other = "http://real.localhost:8081"; Flyway = "true" }
  real      = @{ Port = 8081; Host = "real.localhost"; Database = "regbridge"; Cookie = "REGBRIDGE_SESSION_REAL";
                 Other = "http://synthetic.localhost:8080"; Flyway = "false" }
}[$Environment]
if ($Port -eq 0) { $Port = $settings.Port }

$appHome = Join-Path $env:LOCALAPPDATA "RegBridge"
$buildCore = Join-Path $appHome "build\core"
$instanceDir = Join-Path $appHome "instances\$Environment"
$jar = Join-Path $instanceDir "regbridge-core.jar"

Step "Port $Port"
if (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) {
  throw "Port $Port is in use. Stop whatever runs there first (this script stops nothing it didn't start)."
}
Write-Host "free"

if (-not $SkipBuild) {
  Step "Building the UI into the backend (npm run build:backend)"
  Push-Location (Join-Path $RepoRoot "ui")
  try {
    & cmd.exe /d /c "npm run build:backend"
    if ($LASTEXITCODE -ne 0) { throw "npm run build:backend failed." }
  } finally { Pop-Location }

  Step "Building the jar in $buildCore"
  New-Item -ItemType Directory -Force $buildCore | Out-Null
  & robocopy.exe (Join-Path $RepoRoot "core") $buildCore /MIR /XD target /NFL /NDL /NJH /NJS /NP | Out-Null
  if ($LASTEXITCODE -ge 8) { throw "Copying core\ to $buildCore failed (robocopy exit $LASTEXITCODE)." }
  Push-Location $buildCore
  try {
    # clean: never a jar from stale or half-compiled classes (tests run separately: mvnw clean test in core\)
    & (Join-Path $buildCore "mvnw.cmd") -q clean package -DskipTests
    if ($LASTEXITCODE -ne 0) { throw "The build failed." }
  } finally { Pop-Location }
  $built = Get-ChildItem (Join-Path $buildCore "target") -Filter "*.jar" |
    Where-Object { $_.Name -notlike "*.original" } | Select-Object -First 1
  if (-not $built) { throw "No jar in $buildCore\target." }
  New-Item -ItemType Directory -Force $instanceDir | Out-Null
  Copy-Item $built.FullName $jar -Force
  Write-Host "jar: $jar"
} elseif (-not (Test-Path $jar)) {
  throw "No jar for $Environment yet ($jar): run once without -SkipBuild."
}

Step "Passwords"
$appPassword = Secret "DB_PASSWORD" "Password of regbridge_app (the app's runtime role)"
$ownerPassword = $null
if ($Environment -eq "synthetic") {
  $ownerPassword = Secret "FLYWAY_PASSWORD" "Password of regbridge_owner (Flyway, synthetic only)"
}
Write-Host "read (not shown)"

$env:DB_URL = "jdbc:postgresql://${PgHost}:$PgPort/$($settings.Database)"
$env:DB_USER = "regbridge_app"
$env:DB_PASSWORD = $appPassword
$env:SERVER_PORT = "$Port"
$env:REGBRIDGE_EXPECTED_DATA_KIND = $Environment
$env:REGBRIDGE_OTHER_ENVIRONMENT_URL = $settings.Other
$env:REGBRIDGE_SESSION_COOKIE = $settings.Cookie
$env:REGBRIDGE_FLYWAY_ENABLED = $settings.Flyway
if ($Environment -eq "real") {
  # the real instance never holds the schema owner's password
  Remove-Item Env:FLYWAY_PASSWORD -ErrorAction SilentlyContinue
  Remove-Item Env:FLYWAY_USER -ErrorAction SilentlyContinue
} else {
  $env:FLYWAY_USER = "regbridge_owner"
  $env:FLYWAY_PASSWORD = $ownerPassword
}

$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME "bin\java.exe" } else { "java.exe" }
Step "Starting the $Environment environment: http://$($settings.Host):$Port (Ctrl+C stops it)"
Write-Host "database $($settings.Database); the other environment: $($settings.Other)"
& $java "-Duser.timezone=UTC" -jar $jar
