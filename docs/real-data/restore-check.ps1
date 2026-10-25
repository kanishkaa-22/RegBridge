<#
.SYNOPSIS
  Proves a backup of the real database can be restored: into a throwaway PostgreSQL 18 in Docker, never into a
  database you use.

.DESCRIPTION
    1. Checks the dump's SHA-256 against its .sha256 file.
    2. Reads the database's own settings from the dump, without connecting (pg_restore --create --schema-only to
       text): its ALTER DATABASE ... SET lines (regbridge.data_kind) and the locale it was created with.
    3. Starts a throwaway postgres:18 container (a random superuser password, a free local port), creates the two
       roles the dump refers to (regbridge_owner, regbridge_app; no login) and the database itself (owner
       regbridge_owner, UTF8, template0, a locale the container has: a dump taken on Windows names a Windows locale
       such as English_India.1252, which Linux doesn't know; the output says which locale replaced which), restores
       into it without --create, and applies the dump's ALTER DATABASE ... SET lines (not restored without --create).
    4. Compares: every table's row count with the .counts file; regbridge.data_kind in the restored database equals
       the value in the dump (never a fixed value); the schema version is not newer than this checkout's migrations.
    5. Removes the container in every case, and prints PASS or FAIL.
  Nothing outside the container changes. Needs Docker Desktop and the PostgreSQL 18 client tools (pg_restore, psql).

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File docs\real-data\restore-check.ps1 -Dump "$env:USERPROFILE\RegBridge-backups\regbridge-2026-10-25_120000.dump"
#>
[CmdletBinding()]
param(
  [Parameter(Mandatory = $true)][string]$Dump
)

$ErrorActionPreference = "Stop"
. (Join-Path $PSScriptRoot "common.ps1")

$Database = "regbridge"
$Dump = (Resolve-Path $Dump).Path
$failures = New-Object System.Collections.Generic.List[string]

Step "Checksum"
$expected = ((Get-Content "$Dump.sha256" -Raw).Trim() -split "\s+")[0]
$actual = (Get-FileHash -Algorithm SHA256 $Dump).Hash.ToLowerInvariant()
if ($actual -ne $expected) { throw "FAIL: the dump's SHA-256 is $actual, its .sha256 file says $expected." }
Write-Host "matches ($actual)"

Step "Database settings in the dump"
# the dump's CREATE DATABASE and ALTER DATABASE statements, as text: pg_restore writes them without connecting
$header = Invoke-PgTool "pg_restore.exe" "" @("--create", "--schema-only", "-f", "-", $Dump)
$settings = @($header | Where-Object { $_.StartsWith("ALTER DATABASE ") -and $_.Contains(" SET ") })
$dumpedKind = $null
foreach ($line in $settings) {
  if ($line -match "SET\s+`"?regbridge\.data_kind`"?\s+(TO|=)\s+'([^']*)'") { $dumpedKind = $Matches[2] }
}
$sourceLocale = "(not stated)"
$create = $header | Where-Object { $_.StartsWith("CREATE DATABASE ") } | Select-Object -First 1
if ($create -match "LOCALE = '([^']*)'") { $sourceLocale = $Matches[1] }
elseif ($create -match "LC_COLLATE = '([^']*)'") { $sourceLocale = $Matches[1] }
Write-Host "$($settings.Count) setting(s): $($settings -join ' | ')"
Write-Host "regbridge.data_kind in the dump: $(if ($dumpedKind) { $dumpedKind } else { '(none)' }); source locale: $sourceLocale"
if (-not $dumpedKind) { $failures.Add("the dump carries no regbridge.data_kind setting") }

$container = "regbridge-restore-check-" + [guid]::NewGuid().ToString("N").Substring(0, 8)
$password = [guid]::NewGuid().ToString("N")
$listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
$listener.Start(); $port = $listener.LocalEndpoint.Port; $listener.Stop()

try {
  Step "Throwaway database: $container on port $port"
  $previousPreference = $ErrorActionPreference
  $ErrorActionPreference = "Continue"
  & docker.exe run -d --name $container -e "POSTGRES_PASSWORD=$password" -p "127.0.0.1:${port}:5432" postgres:18 2>&1 |
    Out-Null
  $started = $LASTEXITCODE
  $ErrorActionPreference = $previousPreference
  if ($started -ne 0) { throw "Docker could not start postgres:18 (is Docker Desktop running?)." }
  $ready = $false
  for ($i = 0; $i -lt 60; $i++) {
    try { Invoke-Psql "localhost" $port "postgres" $password "postgres" "SELECT 1;" | Out-Null; $ready = $true; break }
    catch { Start-Sleep -Seconds 1 }
  }
  if (-not $ready) { throw "The throwaway database did not start." }
  Invoke-Psql "localhost" $port "postgres" $password "postgres" "CREATE ROLE regbridge_owner; CREATE ROLE regbridge_app;" |
    Out-Null
  Write-Host "up"

  Step "Creating $Database in the container"
  $ErrorActionPreference = "Continue"
  $available = @(& docker.exe exec $container locale -a 2>$null | ForEach-Object { "$_".Trim() })
  $ErrorActionPreference = $previousPreference
  $locale = @("en_US.utf8", "C.utf8", "C.UTF-8") | Where-Object { $available -contains $_ } | Select-Object -First 1
  if (-not $locale) { throw "No UTF-8 locale in the container (locale -a: $($available -join ', '))." }
  Invoke-Psql "localhost" $port "postgres" $password "postgres" `
    "CREATE DATABASE $Database OWNER regbridge_owner ENCODING 'UTF8' TEMPLATE template0 LOCALE '$locale';" | Out-Null
  Write-Host "created (owner regbridge_owner, UTF8, locale $locale)"
  if ($sourceLocale -ne $locale) {
    Write-Host "NOTE: the restore uses a different locale than the source: $sourceLocale -> $locale (sorting and case" `
      "rules may differ; the data itself is restored byte for byte)" -ForegroundColor Yellow
  }

  Step "Restoring"
  Invoke-PgTool "pg_restore.exe" $password @("-h", "localhost", "-p", "$port", "-U", "postgres",
    "--exit-on-error", "-d", $Database, $Dump) | Out-Null
  foreach ($line in $settings) {
    Invoke-Psql "localhost" $port "postgres" $password "postgres" $line | Out-Null
  }
  Write-Host "restored; applied the dump's $($settings.Count) database setting(s)"

  Step "Comparing"
  $restored = Invoke-Psql "localhost" $port "postgres" $password $Database $CountsSql
  $recorded = (Get-Content "$Dump.counts" -Raw).Trim() -replace "`r", ""
  if ($restored -ne $recorded) {
    $failures.Add("row counts differ from the backup's .counts file (was anyone working during the backup?)")
    Compare-Object ($recorded -split "`n") ($restored -split "`n") | ForEach-Object {
      Write-Host ("  " + $(if ($_.SideIndicator -eq "<=") { "backup:   " } else { "restored: " }) + $_.InputObject)
    }
  } else {
    Write-Host "row counts: equal in all $(($restored -split "`n").Count) tables"
  }
  $kind = Invoke-Psql "localhost" $port "postgres" $password $Database "SELECT current_setting('regbridge.data_kind', true);"
  if ($dumpedKind -and $kind -ne $dumpedKind) {
    $failures.Add("regbridge.data_kind is '$kind' after the restore, but '$dumpedKind' in the dump")
  } elseif ($dumpedKind) {
    Write-Host "data kind: $kind (as in the dump)"
  }
  $version = Invoke-Psql "localhost" $port "postgres" $password $Database `
    "SELECT max(version::int) FROM flyway_schema_history WHERE success;"
  $newest = Get-NewestMigration
  if ([int]$version -gt $newest) {
    $failures.Add("schema version V$version is newer than this checkout's newest migration V$newest")
  } elseif ([int]$version -lt $newest) {
    Write-Host "schema version: V$version (older than this checkout's V${newest}: migrate after restoring it)"
  } else {
    Write-Host "schema version: V$version (the newest migration)"
  }
} finally {
  $ErrorActionPreference = "Continue"
  & docker.exe rm -f $container 2>&1 | Out-Null
  Write-Host "removed $container"
}

if ($failures.Count -gt 0) {
  Write-Host ""
  Write-Host "FAIL: $($failures -join '; ')" -ForegroundColor Red
  exit 1
}
Write-Host ""
Write-Host "PASS: $(Split-Path $Dump -Leaf) restores completely." -ForegroundColor Green
