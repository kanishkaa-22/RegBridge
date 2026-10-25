<#
.SYNOPSIS
  Tests restore-check.ps1 against dumps it must refuse. Never touches the real database or backup-real.ps1.

.DESCRIPTION
  Builds a tiny database in its own throwaway postgres:18 container (a table with a few rows and a minimal
  flyway_schema_history), dumps it the way backup-real.ps1 does (pg_dump --format=custom --create as the owner, plus
  .sha256 and .counts written the same way), and runs restore-check.ps1 on:

    control           an untouched dump with regbridge.data_kind set      expected PASS (the setup itself works)
    no-data-kind      a dump of the same database without the setting     expected FAIL: no regbridge.data_kind
    counts-changed    the control dump, one row count changed in .counts  expected FAIL: row counts differ
    sha256-mismatch   the control dump, a .sha256 that doesn't match      expected FAIL: SHA-256 mismatch

  Prints each check's full output and a summary; exits 1 if any case doesn't end as expected. Removes its container,
  its temporary folder (%TEMP%\regbridge-restore-check-tests-*), and any restore-check container it caused, in every
  case. Needs Docker Desktop and the PostgreSQL 18 client tools.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File docs\real-data\restore-check-tests.ps1
#>
[CmdletBinding()]
param()

$ErrorActionPreference = "Stop"
. (Join-Path $PSScriptRoot "common.ps1")

$check = Join-Path $PSScriptRoot "restore-check.ps1"
$work = Join-Path $env:TEMP ("regbridge-restore-check-tests-" + [guid]::NewGuid().ToString("N").Substring(0, 8))
$container = "regbridge-restore-check-tests-" + [guid]::NewGuid().ToString("N").Substring(0, 8)
$superPassword = [guid]::NewGuid().ToString("N")
$ownerPassword = [guid]::NewGuid().ToString("N")
$listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback, 0)
$listener.Start(); $port = $listener.LocalEndpoint.Port; $listener.Stop()

function Get-CheckContainers {
  $previous = $ErrorActionPreference; $ErrorActionPreference = "Continue"
  try { return @(& docker.exe ps -a --filter "name=regbridge-restore-check-" --format "{{.Names}}" 2>$null) }
  finally { $ErrorActionPreference = $previous }
}

# A dump made exactly as backup-real.ps1 makes it: custom format with --create, then .sha256 and .counts.
function New-TestDump([string]$name) {
  $file = Join-Path $work "$name.dump"
  Invoke-PgTool "pg_dump.exe" $ownerPassword @("-h", "localhost", "-p", "$port", "-U", "regbridge_owner",
    "--format=custom", "--create", "--file=$file", "regbridge") | Out-Null
  $hash = (Get-FileHash -Algorithm SHA256 $file).Hash.ToLowerInvariant()
  Set-Content -Encoding ascii -Path "$file.sha256" -Value "$hash  $(Split-Path $file -Leaf)"
  $counts = Invoke-Psql "localhost" $port "regbridge_owner" $ownerPassword "regbridge" $CountsSql
  Set-Content -Encoding ascii -Path "$file.counts" -Value $counts
  return $file
}

# A copy of a dump with its .sha256 and .counts, renamed (the .sha256 names the new file).
function Copy-TestDump([string]$source, [string]$name) {
  $file = Join-Path $work "$name.dump"
  Copy-Item $source $file
  Copy-Item "$source.counts" "$file.counts"
  $hash = (Get-FileHash -Algorithm SHA256 $file).Hash.ToLowerInvariant()
  Set-Content -Encoding ascii -Path "$file.sha256" -Value "$hash  $(Split-Path $file -Leaf)"
  return $file
}

$before = Get-CheckContainers
$results = New-Object System.Collections.Generic.List[object]
try {
  Step "Test database: $container on port $port"
  New-Item -ItemType Directory -Force $work | Out-Null
  $previous = $ErrorActionPreference; $ErrorActionPreference = "Continue"
  & docker.exe run -d --name $container -e "POSTGRES_PASSWORD=$superPassword" -p "127.0.0.1:${port}:5432" postgres:18 2>&1 |
    Out-Null
  $started = $LASTEXITCODE
  $ErrorActionPreference = $previous
  if ($started -ne 0) { throw "Docker could not start postgres:18 (is Docker Desktop running?)." }
  $ready = $false
  for ($i = 0; $i -lt 60; $i++) {
    try { Invoke-Psql "localhost" $port "postgres" $superPassword "postgres" "SELECT 1;" | Out-Null; $ready = $true; break }
    catch { Start-Sleep -Seconds 1 }
  }
  if (-not $ready) { throw "The test database did not start." }
  Invoke-Psql "localhost" $port "postgres" $superPassword "postgres" (
    "CREATE ROLE regbridge_owner LOGIN PASSWORD '$ownerPassword'; CREATE ROLE regbridge_app; " +
    "CREATE DATABASE regbridge OWNER regbridge_owner;") | Out-Null
  Invoke-Psql "localhost" $port "regbridge_owner" $ownerPassword "regbridge" @"
CREATE TABLE sample (id int PRIMARY KEY, label text);
INSERT INTO sample VALUES (1, 'one'), (2, 'two'), (3, 'three');
CREATE TABLE flyway_schema_history (version varchar(50), success boolean NOT NULL);
INSERT INTO flyway_schema_history VALUES ('1', true);
"@ | Out-Null
  Write-Host "tiny database: sample (3 rows), flyway_schema_history (version 1)"

  Step "Test dumps in $work"
  Invoke-Psql "localhost" $port "postgres" $superPassword "postgres" `
    "ALTER DATABASE regbridge SET regbridge.data_kind = 'real';" | Out-Null
  $control = New-TestDump "control"
  Invoke-Psql "localhost" $port "postgres" $superPassword "postgres" "ALTER DATABASE regbridge RESET regbridge.data_kind;" |
    Out-Null
  $noKind = New-TestDump "no-data-kind"
  $countsChanged = Copy-TestDump $control "counts-changed"
  (Get-Content "$countsChanged.counts") | ForEach-Object {
    if ($_.StartsWith("sample`t")) { "sample`t4" } else { $_ }
  } | Set-Content -Encoding ascii "$countsChanged.counts"
  $shaMismatch = Copy-TestDump $control "sha256-mismatch"
  Set-Content -Encoding ascii -Path "$shaMismatch.sha256" -Value ("0" * 64 + "  sha256-mismatch.dump")
  Write-Host "control, no-data-kind (setting reset before the dump), counts-changed (sample 3 -> 4), sha256-mismatch"

  $cases = @(
    @{ Name = "control"; Dump = $control; Pass = $true; Reason = "PASS:" },
    @{ Name = "no-data-kind"; Dump = $noKind; Pass = $false; Reason = "the dump carries no regbridge.data_kind setting" },
    @{ Name = "counts-changed"; Dump = $countsChanged; Pass = $false; Reason = "row counts differ from the backup's .counts file" },
    @{ Name = "sha256-mismatch"; Dump = $shaMismatch; Pass = $false; Reason = "SHA-256 is" }
  )
  foreach ($case in $cases) {
    Step "Case $($case.Name): expected $(if ($case.Pass) { 'PASS' } else { 'FAIL' })"
    $previous = $ErrorActionPreference; $ErrorActionPreference = "Continue"
    $output = @(& powershell.exe -NoProfile -ExecutionPolicy Bypass -File $check -Dump $case.Dump 2>&1 |
      ForEach-Object { "$_" })
    $exit = $LASTEXITCODE
    $ErrorActionPreference = $previous
    $output | ForEach-Object { Write-Host "  | $_" }
    $text = $output -join "`n"
    $ok = if ($case.Pass) { $exit -eq 0 -and $text.Contains($case.Reason) }
          else { $exit -ne 0 -and $text.Contains("FAIL") -and $text.Contains($case.Reason) }
    $results.Add([pscustomobject]@{ Case = $case.Name; Exit = $exit; Expected = $(if ($case.Pass) { "PASS" } else { "FAIL" });
      Reason = $case.Reason; Ok = $ok })
  }
} finally {
  $ErrorActionPreference = "Continue"
  & docker.exe rm -f $container 2>&1 | Out-Null
  # restore-check removes its own containers; anything with its prefix that wasn't there before was left by this run
  Get-CheckContainers | Where-Object { $before -notcontains $_ } | ForEach-Object {
    & docker.exe rm -f $_ 2>&1 | Out-Null; Write-Host "removed leftover $_"
  }
  if (Test-Path $work) { Remove-Item -Recurse -Force $work }
  Write-Host ""
  Write-Host "removed $container and $work"
}

Step "Summary"
$results | ForEach-Object {
  Write-Host ("{0,-16} expected {1}, exit {2}: {3}" -f $_.Case, $_.Expected, $_.Exit,
    $(if ($_.Ok) { "as expected ('$($_.Reason)')" } else { "NOT as expected" })) `
    -ForegroundColor $(if ($_.Ok) { "Green" } else { "Red" })
}
$left = Get-CheckContainers | Where-Object { $before -notcontains $_ }
if ($left) { Write-Host "containers left over: $($left -join ', ')" -ForegroundColor Red }
if (($results | Where-Object { -not $_.Ok }) -or $results.Count -ne 4 -or $left) { exit 1 }
Write-Host "All restore-check tests behaved as expected; nothing left behind." -ForegroundColor Green
